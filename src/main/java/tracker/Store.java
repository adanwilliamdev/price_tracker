package tracker;

import tracker.Models.*;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.stream.Collectors;

/**
 * Persistência em arquivos TSV (sem JDBC/ORM), em memória + gravação atômica.
 * Todas as operações são sincronizadas; adequado ao porte do projeto.
 */
public final class Store {
    private final Path dir;
    private final List<User> users = new ArrayList<>();
    private final List<Product> products = new ArrayList<>();
    private final List<PriceHistory> history = new ArrayList<>();
    private final List<Alert> alerts = new ArrayList<>();
    private long seqUser = 1, seqProduct = 1, seqHistory = 1, seqAlert = 1;

    public Store(Path dir) {
        this.dir = dir;
        try {
            Files.createDirectories(dir);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        load();
    }

    // ------------------------------------------------------------------ usuários
    public synchronized User createUser(String username, String email, String passwordHash) {
        if (findUserByName(username).isPresent()) throw new IllegalArgumentException("Usuário já existe.");
        User u = new User();
        u.id = seqUser++;
        u.username = username;
        u.email = email;
        u.passwordHash = passwordHash;
        users.add(u);
        save("users", users, Store::userRow);
        return u;
    }

    public synchronized Optional<User> findUserByName(String username) {
        return users.stream().filter(u -> u.username.equalsIgnoreCase(username)).findFirst();
    }

    public synchronized Optional<User> findUser(long id) {
        return users.stream().filter(u -> u.id == id).findFirst();
    }

    // ------------------------------------------------------------------ produtos
    public synchronized Product addProduct(long userId, String url, BigDecimal target) {
        Product p = new Product();
        p.id = seqProduct++;
        p.userId = userId;
        p.url = url;
        p.targetPrice = target;
        products.add(p);
        saveProducts();
        return p;
    }

    public synchronized boolean productExists(long userId, String url) {
        return products.stream().anyMatch(p -> p.userId == userId && p.url.equals(url));
    }

    public synchronized Optional<Product> findProduct(long id) {
        return products.stream().filter(p -> p.id == id).findFirst();
    }

    /** Retorna o produto somente se pertencer ao usuário (evita acesso a dados de outros). */
    public synchronized Optional<Product> findProduct(long id, long userId) {
        return findProduct(id).filter(p -> p.userId == userId);
    }

    public synchronized List<Product> productsOf(long userId) {
        return products.stream().filter(p -> p.userId == userId)
                .sorted(Comparator.comparing((Product p) -> p.createdAt).reversed())
                .collect(Collectors.toList());
    }

    public synchronized List<Long> activeProductIds() {
        return products.stream().filter(p -> p.active).map(p -> p.id).collect(Collectors.toList());
    }

    public synchronized void updateProduct(Product p) {
        saveProducts();
    }

    public synchronized void deleteProduct(long id) {
        products.removeIf(p -> p.id == id);
        history.removeIf(h -> h.productId == id);
        alerts.removeIf(a -> a.productId == id);
        saveProducts();
        save("history", history, Store::historyRow);
        save("alerts", alerts, Store::alertRow);
    }

    // ------------------------------------------------------------------ histórico
    public synchronized PriceHistory addHistory(long productId, BigDecimal price) {
        PriceHistory h = new PriceHistory();
        h.id = seqHistory++;
        h.productId = productId;
        h.price = price;
        history.add(h);
        save("history", history, Store::historyRow);
        return h;
    }

    /** Histórico em ordem cronológica (mais antigo primeiro), no máximo {@code limit} últimas leituras. */
    public synchronized List<PriceHistory> historyOf(long productId, int limit) {
        List<PriceHistory> rows = history.stream().filter(h -> h.productId == productId)
                .sorted(Comparator.comparing((PriceHistory h) -> h.capturedAt).thenComparingLong(h -> h.id))
                .collect(Collectors.toList());
        return rows.size() > limit ? new ArrayList<>(rows.subList(rows.size() - limit, rows.size())) : rows;
    }

    public synchronized Optional<BigDecimal> latestPrice(long productId) {
        return history.stream().filter(h -> h.productId == productId)
                .max(Comparator.comparing((PriceHistory h) -> h.capturedAt).thenComparingLong(h -> h.id))
                .map(h -> h.price);
    }

    public synchronized Optional<BigDecimal> lowestPrice(long productId) {
        return history.stream().filter(h -> h.productId == productId).map(h -> h.price).min(Comparator.naturalOrder());
    }

    public synchronized long historyCount() {
        return history.size();
    }

    // ------------------------------------------------------------------ alertas
    public synchronized Alert addAlert(long productId, BigDecimal price) {
        Alert a = new Alert();
        a.id = seqAlert++;
        a.productId = productId;
        a.triggeredPrice = price;
        alerts.add(a);
        save("alerts", alerts, Store::alertRow);
        return a;
    }

    public synchronized boolean alertedSince(long productId, Instant since) {
        return alerts.stream().anyMatch(a -> a.productId == productId && !a.createdAt.isBefore(since));
    }

    public synchronized Optional<Alert> findAlert(long id) {
        return alerts.stream().filter(a -> a.id == id).findFirst();
    }

    public synchronized void updateAlert(Alert a) {
        save("alerts", alerts, Store::alertRow);
    }

    public synchronized long alertCount() {
        return alerts.size();
    }

    // ------------------------------------------------------------------ TSV
    private static String esc(String s) {
        if (s == null) return "";
        return s.replace("\\", "\\\\").replace("\t", "\\t").replace("\n", "\\n").replace("\r", "\\r");
    }

    private static String unesc(String s) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '\\' && i + 1 < s.length()) {
                char n = s.charAt(++i);
                sb.append(n == 't' ? '\t' : n == 'n' ? '\n' : n == 'r' ? '\r' : n);
            } else sb.append(c);
        }
        return sb.toString();
    }

    private static String ts(Instant i) {
        return i == null ? "" : i.truncatedTo(ChronoUnit.MILLIS).toString();
    }

    private static Instant parseTs(String s) {
        return s.isEmpty() ? null : Instant.parse(s);
    }

    private static String join(Object... cols) {
        return Arrays.stream(cols).map(c -> esc(c == null ? "" : c.toString())).collect(Collectors.joining("\t"));
    }

    private static String userRow(User u) { return join(u.id, u.username, u.email, u.passwordHash); }

    private static String productRow(Product p) {
        return join(p.id, p.userId, p.url, p.name, p.imageUrl, p.targetPrice.toPlainString(), p.active,
                ts(p.createdAt), ts(p.lastChecked), p.lastError);
    }

    private static String historyRow(PriceHistory h) {
        return join(h.id, h.productId, h.price.toPlainString(), ts(h.capturedAt));
    }

    private static String alertRow(Alert a) {
        return join(a.id, a.productId, a.triggeredPrice.toPlainString(), ts(a.createdAt), a.sent, ts(a.sentAt));
    }

    private void saveProducts() { save("products", products, Store::productRow); }

    private <T> void save(String name, List<T> rows, java.util.function.Function<T, String> fmt) {
        try {
            Path tmp = dir.resolve(name + ".tsv.tmp");
            Files.write(tmp, rows.stream().map(fmt).collect(Collectors.toList()), StandardCharsets.UTF_8);
            Files.move(tmp, dir.resolve(name + ".tsv"), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private List<String[]> read(String name) {
        Path f = dir.resolve(name + ".tsv");
        if (!Files.exists(f)) return List.of();
        try {
            List<String[]> out = new ArrayList<>();
            for (String line : Files.readAllLines(f, StandardCharsets.UTF_8)) {
                if (line.isEmpty()) continue;
                String[] raw = line.split("\t", -1);
                for (int i = 0; i < raw.length; i++) raw[i] = unesc(raw[i]);
                out.add(raw);
            }
            return out;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private void load() {
        for (String[] c : read("users")) {
            User u = new User();
            u.id = Long.parseLong(c[0]); u.username = c[1]; u.email = c[2]; u.passwordHash = c[3];
            users.add(u);
            seqUser = Math.max(seqUser, u.id + 1);
        }
        for (String[] c : read("products")) {
            Product p = new Product();
            p.id = Long.parseLong(c[0]); p.userId = Long.parseLong(c[1]); p.url = c[2]; p.name = c[3];
            p.imageUrl = c[4]; p.targetPrice = new BigDecimal(c[5]); p.active = Boolean.parseBoolean(c[6]);
            p.createdAt = parseTs(c[7]); p.lastChecked = parseTs(c[8]); p.lastError = c[9];
            products.add(p);
            seqProduct = Math.max(seqProduct, p.id + 1);
        }
        for (String[] c : read("history")) {
            PriceHistory h = new PriceHistory();
            h.id = Long.parseLong(c[0]); h.productId = Long.parseLong(c[1]);
            h.price = new BigDecimal(c[2]); h.capturedAt = parseTs(c[3]);
            history.add(h);
            seqHistory = Math.max(seqHistory, h.id + 1);
        }
        for (String[] c : read("alerts")) {
            Alert a = new Alert();
            a.id = Long.parseLong(c[0]); a.productId = Long.parseLong(c[1]);
            a.triggeredPrice = new BigDecimal(c[2]); a.createdAt = parseTs(c[3]);
            a.sent = Boolean.parseBoolean(c[4]); a.sentAt = parseTs(c[5]);
            alerts.add(a);
            seqAlert = Math.max(seqAlert, a.id + 1);
        }
    }
}
