package tracker;

import tracker.Models.*;
import tracker.Scraper.ScrapeResult;

import java.io.IOException;
import java.time.*;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.concurrent.*;
import java.util.logging.Level;
import java.util.logging.Logger;

/** Tarefas de monitoramento (substitui Celery + Beat): verificação periódica, histórico e alertas. */
public final class Monitor implements AutoCloseable {
    private static final Logger LOG = Logger.getLogger(Monitor.class.getName());
    static final Duration ALERT_COOLDOWN = Duration.ofHours(24);
    static final ZoneId ZONE = ZoneId.of("America/Sao_Paulo");

    private final Store store;
    private final PriceFetcher fetcher;
    private final Mailer mailer;
    private final ExecutorService workers = Executors.newFixedThreadPool(4, r -> {
        Thread t = new Thread(r, "scraper");
        t.setDaemon(true);
        return t;
    });
    private final ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "scheduler");
        t.setDaemon(true);
        return t;
    });

    public Monitor(Store store, PriceFetcher fetcher, Mailer mailer) {
        this.store = store;
        this.fetcher = fetcher;
        this.mailer = mailer;
    }

    /** Agenda a verificação a cada N horas, alinhada ao relógio (ex.: 2h => 00h, 02h, 04h...). */
    public void startSchedule(int everyHours) {
        ZonedDateTime now = ZonedDateTime.now(ZONE);
        ZonedDateTime next = now.truncatedTo(ChronoUnit.HOURS).plusHours(1);
        while (next.getHour() % everyHours != 0) next = next.plusHours(1);
        long delay = Duration.between(now, next).toSeconds();
        scheduler.scheduleAtFixedRate(this::scrapeAllAsync, delay, everyHours * 3600L, TimeUnit.SECONDS);
        LOG.info("Próxima verificação automática em " + next + " (a cada " + everyHours + "h).");
    }

    /** Dispara uma tarefa por produto ativo. */
    public int scrapeAllAsync() {
        List<Long> ids = store.activeProductIds();
        for (long id : ids) enqueueScrape(id);
        LOG.info("Agendada a verificação de " + ids.size() + " produto(s).");
        return ids.size();
    }

    public boolean enqueueScrape(long productId) {
        try {
            workers.execute(() -> {
                try {
                    scrapeSingleProduct(productId);
                } catch (RuntimeException e) {
                    LOG.log(Level.SEVERE, "Falha inesperada ao verificar o produto " + productId, e);
                }
            });
            return true;
        } catch (RejectedExecutionException e) {
            return false;
        }
    }

    /** Verifica um produto de forma síncrona. Retorna um resumo ("ok: 90.00" ou "erro: ..."). */
    public String scrapeSingleProduct(long productId) {
        Product product = store.findProduct(productId).orElse(null);
        if (product == null) return "produto não existe";

        ScrapeResult result = fetcher.scrape(product.url);
        Instant now = Instant.now();

        synchronized (store) {
            if (!result.ok()) {
                // Resiliência: guarda o motivo e tenta de novo no próximo ciclo.
                LOG.warning("Produto " + productId + ": falha no scraping (" + result.error() + ")");
                product.lastChecked = now;
                product.lastError = cut(result.error(), 255);
                store.updateProduct(product);
                return "erro: " + result.error();
            }
            if (!result.title().isEmpty() && product.name.isEmpty()) product.name = cut(result.title(), 255);
            if (!result.imageUrl().isEmpty() && product.imageUrl.isEmpty()) product.imageUrl = result.imageUrl();
            product.lastChecked = now;
            product.lastError = "";
            store.updateProduct(product);
            store.addHistory(product.id, result.price());

            if (result.price().compareTo(product.targetPrice) <= 0
                    && !store.alertedSince(product.id, now.minus(ALERT_COOLDOWN))) {
                Alert alert = store.addAlert(product.id, result.price());
                dispatchEmail(alert.id);
            }
        }
        return "ok: " + result.price().toPlainString();
    }

    private void dispatchEmail(long alertId) {
        try {
            workers.execute(() -> sendAlertEmail(alertId));
        } catch (RuntimeException e) {
            LOG.log(Level.SEVERE, "Não foi possível enfileirar o e-mail do alerta " + alertId, e);
        }
    }

    /** Envia o e-mail do alerta, com até 3 novas tentativas (backoff exponencial) em falhas de rede/SMTP. */
    public String sendAlertEmail(long alertId) {
        Alert alert = store.findAlert(alertId).orElse(null);
        if (alert == null) return "alerta não existe";
        Product product = store.findProduct(alert.productId).orElse(null);
        if (product == null) return "produto não existe";
        User user = store.findUser(product.userId).orElse(null);
        if (user == null || user.email == null || user.email.isBlank()) {
            LOG.warning("Usuário sem e-mail; alerta " + alertId + " não enviado.");
            return "usuário sem e-mail";
        }
        String name = product.name.isEmpty() ? product.url : product.name;
        String body = "O produto que você está rastreando atingiu o preço desejado.\n\n"
                + "Produto: " + name + "\n"
                + "Preço atual: R$ " + alert.triggeredPrice.toPlainString() + "\n"
                + "Preço desejado: R$ " + product.targetPrice.toPlainString() + "\n"
                + "Link: " + product.url + "\n";
        IOException last = null;
        for (int attempt = 0; attempt <= 3; attempt++) {
            if (attempt > 0) {
                try {
                    Thread.sleep(2000L << attempt);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
            try {
                mailer.send(user.email, "Alerta de preço: " + name, body);
                synchronized (store) {
                    alert.sent = true;
                    alert.sentAt = Instant.now();
                    store.updateAlert(alert);
                }
                return "enviado";
            } catch (IOException e) {
                last = e;
                LOG.warning("Falha ao enviar e-mail do alerta " + alertId + " (tentativa " + (attempt + 1) + "): " + e.getMessage());
            }
        }
        return "falha: " + (last == null ? "interrompido" : last.getMessage());
    }

    private static String cut(String s, int max) { return s.length() > max ? s.substring(0, max) : s; }

    /** Para de aceitar tarefas e aguarda as pendentes (ex.: e-mails) terminarem — usado pelo CLI. */
    public void drain(long seconds) {
        scheduler.shutdownNow();
        workers.shutdown();
        try {
            workers.awaitTermination(seconds, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    @Override
    public void close() {
        scheduler.shutdownNow();
        workers.shutdownNow();
    }
}
