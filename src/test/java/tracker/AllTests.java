package tracker;

import tracker.Models.*;
import tracker.Scraper.ScrapeResult;

import java.io.IOException;
import java.math.BigDecimal;
import java.net.*;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.Instant;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Testes sem dependências (sem JUnit). Execute: java -cp out tracker.AllTests */
public final class AllTests {
    private static int passed, failed;

    interface Body { void run() throws Exception; }

    static void test(String name, Body b) {
        try {
            b.run();
            passed++;
            System.out.println("  ok   " + name);
        } catch (Throwable t) {
            failed++;
            System.out.println("  FAIL " + name + " -> " + t);
            if (!(t instanceof AssertionError)) t.printStackTrace(System.out);
        }
    }

    static void eq(Object expected, Object actual) {
        if (!Objects.equals(expected, actual)) throw new AssertionError("esperado <" + expected + "> mas foi <" + actual + ">");
    }

    static void yes(boolean c, String msg) { if (!c) throw new AssertionError(msg); }

    static BigDecimal d(String s) { return new BigDecimal(s); }

    // ------------------------------------------------------------------ fakes
    static final class FakeFetcher implements PriceFetcher {
        ScrapeResult next;
        public ScrapeResult scrape(String url) { return next; }
    }

    static final class FakeMailer implements Mailer {
        final List<String[]> sent = new ArrayList<>();
        public void send(String to, String subject, String body) { sent.add(new String[]{to, subject, body}); }
    }

    static Path tmp() throws IOException { return Files.createTempDirectory("pt-test"); }

    // ------------------------------------------------------------------ main
    public static void main(String[] args) throws Exception {
        System.out.println("parsePrice");
        test("formatos", () -> {
            Map<Object, String> cases = new LinkedHashMap<>();
            cases.put("1.299,90", "1299.90"); cases.put("1,299.90", "1299.90"); cases.put("199.90", "199.90");
            cases.put("199,90", "199.90"); cases.put("R$ 2.499", "2499.00"); cases.put("1.299", "1299.00");
            cases.put("89", "89.00"); cases.put("R$\u00a0 1.299.000,50", "1299000.50"); cases.put(19.9, "19.90");
            for (var e : cases.entrySet()) eq(d(e.getValue()), Scraper.parsePrice(e.getKey()));
        });
        test("inválidos", () -> {
            for (Object raw : new Object[]{null, "", "abc", "0", "0,00", true, "999999999999"})
                eq(null, Scraper.parsePrice(raw));
        });

        System.out.println("parseHtml");
        test("JSON-LD tem prioridade", () -> {
            String html = "<html><head><title>Loja</title>"
                    + "<meta property=\"og:title\" content=\"Fone XYZ\"><meta property=\"og:image\" content=\"http://x/i.jpg\">"
                    + "<script type=\"application/ld+json\">{\"@context\":\"https://schema.org\",\"@graph\":["
                    + "{\"@type\":\"Product\",\"name\":\"Fone XYZ\",\"offers\":{\"@type\":\"Offer\",\"price\":\"249.90\",\"priceCurrency\":\"BRL\"}}]}"
                    + "</script></head><body><span class=\"price\">R$ 999,00</span></body></html>";
            ScrapeResult r = Scraper.parseHtml(html);
            eq(d("249.90"), r.price()); eq("Fone XYZ", r.title()); eq("http://x/i.jpg", r.imageUrl());
        });
        test("JSON-LD com número e lowPrice", () -> {
            String html = "<script type=\"application/ld+json\">[{\"@type\":[\"Product\"],\"name\":\"A\","
                    + "\"offers\":{\"@type\":\"AggregateOffer\",\"lowPrice\":1299.9,\"highPrice\":1500}}]</script>";
            eq(d("1299.90"), Scraper.parseHtml(html).price());
        });
        test("meta de preço", () -> {
            ScrapeResult r = Scraper.parseHtml("<meta property=\"product:price:amount\" content=\"1.599,00\"><title>T</title>");
            eq(d("1599.00"), r.price()); eq("T", r.title());
        });
        test("itemprop price", () -> eq(d("79.90"), Scraper.parseHtml("<span itemprop=\"price\">R$ 79,90</span>").price()));
        test("DOM ignora preço antigo", () -> eq(d("399.90"), Scraper.parseHtml(
                "<span class=\"price-old\">R$ 500,00</span><span class=\"product-price\">R$ 399,90</span>").price()));
        test("não encontrado", () -> {
            ScrapeResult r = Scraper.parseHtml("<html><body>nada</body></html>");
            eq(null, r.price()); yes(!r.error().isEmpty(), "deveria ter erro");
        });
        test("entidades e HTML malformado", () -> {
            ScrapeResult r = Scraper.parseHtml("<meta property=og:title content='Caf&eacute; &amp; Cia'><div><p>sem fechar"
                    + "<span class=price>R$ 10,00");
            eq(d("10.00"), r.price()); eq("Caf&eacute; & Cia", r.title());
        });

        System.out.println("validatePublicUrl");
        test("bloqueia rede interna", () -> {
            for (String u : new String[]{"http://127.0.0.1/x", "http://10.0.0.5/", "http://169.254.169.254/latest",
                    "http://[::1]/", "file:///etc/passwd", "ftp://example.com/", "http://192.168.0.1/", "http://100.64.0.1/",
                    "http://[fd00::1]/", "http://0.0.0.0/", "not a url"})
                yes(Scraper.validatePublicUrl(u) != null, "deveria bloquear " + u);
        });
        test("permite IP público", () -> eq(null, Scraper.validatePublicUrl("https://93.184.216.34/produto")));

        System.out.println("Store");
        test("persistência e remoção em cascata", () -> {
            Path dir = tmp();
            Store s = new Store(dir);
            User u = s.createUser("ana", "ana@example.com", Auth.hashPassword("segredo123"));
            Product p = s.addProduct(u.id, "https://loja.example/p\twith\ttabs", d("100.00"));
            p.name = "Nome\ncom quebra";
            s.updateProduct(p);
            s.addHistory(p.id, d("90.00"));
            s.addAlert(p.id, d("90.00"));

            Store again = new Store(dir);            // recarrega do disco
            Product q = again.findProduct(p.id).orElseThrow();
            eq("Nome\ncom quebra", q.name); eq("https://loja.example/p\twith\ttabs", q.url);
            eq(d("90.00"), again.latestPrice(p.id).orElseThrow());
            again.deleteProduct(p.id);
            eq(0L, again.historyCount()); eq(0L, again.alertCount());
            yes(again.findUserByName("ANA").isPresent(), "usuário deve existir (case-insensitive)");
            try { again.createUser("ana", "x@y", "h"); throw new AssertionError("duplicado aceito"); }
            catch (IllegalArgumentException expected) { /* ok */ }
        });
        test("senhas PBKDF2", () -> {
            String h = Auth.hashPassword("minhasenha");
            yes(Auth.verifyPassword("minhasenha", h), "senha correta"); yes(!Auth.verifyPassword("outra", h), "senha errada");
        });

        System.out.println("Monitor");
        test("alerta uma vez por dia", () -> {
            Store s = new Store(tmp());
            User u = s.createUser("ana", "ana@example.com", "x");
            Product p = s.addProduct(u.id, "https://loja.example/p/1", d("100.00"));
            FakeFetcher f = new FakeFetcher(); FakeMailer m = new FakeMailer();
            f.next = new ScrapeResult(d("90.00"), "Produto X", "", "");
            Monitor mon = new Monitor(s, f, m);
            eq("ok: 90.00", mon.scrapeSingleProduct(p.id));
            mon.scrapeSingleProduct(p.id);           // 2ª leitura não duplica o alerta
            eq("Produto X", s.findProduct(p.id).orElseThrow().name);
            eq(2, s.historyOf(p.id, 10).size()); eq(1L, s.alertCount());
            mon.drain(5);                            // aguarda o e-mail disparado automaticamente
            eq(1, m.sent.size()); eq("ana@example.com", m.sent.get(0)[0]);
            yes(m.sent.get(0)[2].contains("R$ 90.00"), "corpo do e-mail com o preço");
            yes(s.findAlert(1).orElseThrow().sent, "alerta marcado como enviado");
        });
        test("sem alerta acima da meta", () -> {
            Store s = new Store(tmp());
            Product p = s.addProduct(s.createUser("a", "a@b", "x").id, "https://l.example/1", d("100"));
            FakeFetcher f = new FakeFetcher(); f.next = new ScrapeResult(d("150.00"), "", "", "");
            new Monitor(s, f, new FakeMailer()).scrapeSingleProduct(p.id);
            eq(0L, s.alertCount());
        });
        test("falha é registrada", () -> {
            Store s = new Store(tmp());
            Product p = s.addProduct(s.createUser("a", "a@b", "x").id, "https://l.example/1", d("100"));
            FakeFetcher f = new FakeFetcher(); f.next = ScrapeResult.failure("HTTP 403");
            new Monitor(s, f, new FakeMailer()).scrapeSingleProduct(p.id);
            eq("HTTP 403", s.findProduct(p.id).orElseThrow().lastError); eq(0L, s.historyCount());
        });
        test("usuário sem e-mail", () -> {
            Store s = new Store(tmp());
            Product p = s.addProduct(s.createUser("a", "", "x").id, "https://l.example/1", d("100"));
            Alert a = s.addAlert(p.id, d("90"));
            eq("usuário sem e-mail", new Monitor(s, new FakeFetcher(), new FakeMailer()).sendAlertEmail(a.id));
        });

        System.out.println("Fmt");
        test("formatação pt-BR", () -> {
            eq("1.299,90", Fmt.money(d("1299.9"))); eq("0,50", Fmt.money(d("0.5"))); eq("1.299.000,50", Fmt.money(d("1299000.50")));
            eq("2 horas, 3 minutos", Fmt.timeSince(Instant.now().minusSeconds(2 * 3600 + 3 * 60 + 5), Instant.now()));
            eq("1 dia", Fmt.timeSince(Instant.now().minusSeconds(86400 + 10), Instant.now()));
            eq("&lt;b&gt;&amp;&quot;", Fmt.esc("<b>&\""));
        });

        System.out.println("Servidor HTTP (integração)");
        httpTests();

        System.out.println("\n" + passed + " passaram, " + failed + " falharam.");
        System.exit(failed == 0 ? 0 : 1);
    }

    // ------------------------------------------------------------------ integração
    static void httpTests() throws Exception {
        Path dir = tmp();
        Config cfg = new Config(dir.resolve("nao-existe.env"), Map.of("PORT", "0", "HOST", "127.0.0.1"));
        Store store = new Store(dir);
        store.createUser("ana", "ana@example.com", Auth.hashPassword("senha-da-ana"));
        store.createUser("bob", "bob@example.com", Auth.hashPassword("senha-do-bob"));
        FakeFetcher fetcher = new FakeFetcher();
        fetcher.next = new ScrapeResult(d("80.00"), "Fone <script>alert(1)</script>", "", "");
        Monitor monitor = new Monitor(store, fetcher, new FakeMailer());
        App app = new App(cfg, store, monitor);
        app.start();
        String base = "http://127.0.0.1:" + app.port();
        try {
            Browser ana = new Browser(base), bob = new Browser(base);

            test("exige login", () -> {
                var r = new Browser(base).get("/");
                eq(303, r.statusCode()); yes(r.headers().firstValue("Location").orElse("").startsWith("/login"), "redireciona ao login");
            });
            test("página de login", () -> {
                var r = ana.get("/login");
                eq(200, r.statusCode()); yes(r.body().contains("Compre quando o preço chegar"), "texto do login");
                yes(r.headers().firstValue("Content-Security-Policy").isPresent(), "CSP");
            });
            test("login com senha errada", () -> {
                var r = ana.login("ana", "errada");
                eq(200, r.statusCode()); yes(r.body().contains("Usuário ou senha incorretos"), "mensagem de erro");
            });
            test("login sem CSRF é recusado", () -> {
                var r = ana.post("/login", "username=ana&password=senha-da-ana");
                eq(403, r.statusCode());
            });
            test("login correto", () -> {
                eq(303, ana.login("ana", "senha-da-ana").statusCode());
                eq(303, bob.login("bob", "senha-do-bob").statusCode());
                var r = ana.get("/");
                eq(200, r.statusCode()); yes(r.body().contains("Nenhum produto por aqui ainda"), "estado vazio");
            });
            test("POST sem token CSRF é recusado", () -> eq(403, ana.post("/", "url=https://93.184.216.34/p&target_price=10").statusCode()));
            test("rejeita URL interna", () -> {
                ana.postCsrf("/", "url=http://127.0.0.1/&target_price=10");
                eq(0, store.productsOf(1).size());
                yes(ana.get("/").body().contains("endereço de rede interno"), "mensagem de SSRF");
            });
            test("adiciona produto com preço brasileiro", () -> {
                eq(303, ana.postCsrf("/", "url=" + enc("https://93.184.216.34/p/1") + "&target_price=" + enc("1.299,90")).statusCode());
                Product p = store.productsOf(1).get(0);
                eq(d("1299.90"), p.targetPrice);
                Thread.sleep(300);                                   // verificação assíncrona
                var body = ana.get("/").body();
                yes(body.contains("Produto adicionado"), "flash de sucesso");
                var again = ana.get("/").body();
                yes(!again.contains("Produto adicionado"), "flash aparece uma vez");
                yes(again.contains("tag-hit"), "preço dentro da meta");
                yes(again.contains("abaixo da meta"), "texto de meta atingida");
                yes(!again.contains("<script>alert"), "HTML do produto é escapado");
                yes(again.contains("1.219,90") || again.contains("Está R$ 1.219,90"), "diferença formatada");
            });
            test("não duplica URL", () -> {
                ana.postCsrf("/", "url=" + enc("https://93.184.216.34/p/1") + "&target_price=10");
                eq(1, store.productsOf(1).size());
            });
            test("histórico em JSON e gráfico SVG", () -> {
                long id = store.productsOf(1).get(0).id;
                store.addHistory(id, d("85.00"));
                var json = ana.get("/product/" + id + "/history/");
                eq(200, json.statusCode()); yes(json.body().contains("\"target\":1299.90"), "meta no JSON");
                yes(json.body().contains("\"price\":85.00"), "preço no JSON");
                var page = ana.get("/?historico=" + id).body();
                yes(page.contains("<svg viewBox") && page.contains("chart-line"), "gráfico renderizado no servidor");
            });
            test("filtros", () -> {
                yes(ana.get("/?filtro=paused").body().contains("Nenhum produto nesta categoria"), "filtro pausados vazio");
                yes(ana.get("/?filtro=hit").body().contains("item-name"), "filtro 'no preço' mostra o produto");
            });
            test("pausar e retomar", () -> {
                long id = store.productsOf(1).get(0).id;
                ana.postCsrf("/product/" + id + "/toggle", "");
                yes(!store.findProduct(id).orElseThrow().active, "pausado");
                ana.postCsrf("/product/" + id + "/toggle", "");
                yes(store.findProduct(id).orElseThrow().active, "retomado");
            });
            test("outro usuário não acessa o produto (404)", () -> {
                long id = store.productsOf(1).get(0).id;
                bob.get("/");
                eq(404, bob.postCsrf("/product/" + id + "/delete", "").statusCode());
                eq(404, bob.get("/product/" + id + "/history/").statusCode());
                yes(store.findProduct(id).isPresent(), "produto intacto");
            });
            test("remoção com confirmação", () -> {
                long id = store.productsOf(1).get(0).id;
                yes(ana.get("/product/" + id + "/delete").body().contains("Sim, remover"), "tela de confirmação");
                ana.postCsrf("/product/" + id + "/delete", "");
                yes(store.findProduct(id).isEmpty(), "removido");
            });
            test("logout encerra a sessão", () -> {
                ana.postCsrf("/logout", "");
                eq(303, ana.get("/").statusCode());
            });
            test("arquivo estático", () -> {
                var r = new Browser(base).get("/static/app.css");
                eq(200, r.statusCode()); yes(r.body().contains("--tag"), "CSS servido");
            });
        } finally {
            app.stop();
            monitor.close();
        }
    }

    static String enc(String s) { return URLEncoder.encode(s, StandardCharsets.UTF_8); }

    /** Cliente HTTP mínimo com cookie de sessão e extração do token CSRF. */
    static final class Browser {
        final String base;
        final HttpClient client = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER).build();
        String sid, csrf;

        Browser(String base) { this.base = base; }

        HttpResponse<String> get(String path) throws Exception {
            return remember(client.send(req(path).GET().build(), HttpResponse.BodyHandlers.ofString()));
        }

        HttpResponse<String> post(String path, String form) throws Exception {
            return remember(client.send(req(path).header("Content-Type", "application/x-www-form-urlencoded")
                    .POST(HttpRequest.BodyPublishers.ofString(form)).build(), HttpResponse.BodyHandlers.ofString()));
        }

        HttpResponse<String> postCsrf(String path, String form) throws Exception {
            if (csrf == null) get("/");
            String body = "csrf=" + enc(csrf) + (form.isEmpty() ? "" : "&" + form);
            return post(path, body);
        }

        HttpResponse<String> login(String user, String pass) throws Exception {
            get("/login");
            return post("/login", "csrf=" + enc(csrf) + "&username=" + enc(user) + "&password=" + enc(pass) + "&next=%2F");
        }

        private HttpRequest.Builder req(String path) {
            HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(base + path));
            if (sid != null) b.header("Cookie", "sid=" + sid);
            return b;
        }

        private HttpResponse<String> remember(HttpResponse<String> r) {
            for (String c : r.headers().allValues("Set-Cookie")) {
                Matcher m = Pattern.compile("^sid=([^;]*)").matcher(c);
                if (m.find()) sid = m.group(1).isEmpty() ? null : m.group(1);
            }
            Matcher m = Pattern.compile("name=\"csrf\" value=\"([^\"]+)\"").matcher(r.body());
            if (m.find()) csrf = m.group(1);
            return r;
        }
    }
}
