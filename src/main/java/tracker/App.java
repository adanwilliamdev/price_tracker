package tracker;

import com.sun.net.httpserver.*;
import tracker.Models.*;

import java.io.*;
import java.math.BigDecimal;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.Executors;
import java.util.logging.Level;
import java.util.logging.Logger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Servidor HTTP (JDK com.sun.net.httpserver) com rotas, sessões, CSRF e cabeçalhos de segurança. */
public final class App {
    private static final Logger LOG = Logger.getLogger(App.class.getName());
    private static final Pattern PRODUCT_ROUTE = Pattern.compile("^/product/(\\d{1,18})/(delete|toggle|scrape|history)/?$");
    private static final String DUMMY_HASH = Auth.hashPassword("senha-ficticia");
    private static final int MAX_FORM = 64 * 1024;

    private final Config config;
    private final Store store;
    private final Monitor monitor;
    private final Auth.Sessions sessions = new Auth.Sessions();
    private final Auth.LoginLimiter limiter = new Auth.LoginLimiter();
    private HttpServer server;
    private byte[] css;

    public App(Config config, Store store, Monitor monitor) {
        this.config = config;
        this.store = store;
        this.monitor = monitor;
    }

    public void start() throws IOException {
        try (InputStream in = App.class.getResourceAsStream("/static/app.css")) {
            css = in == null ? new byte[0] : in.readAllBytes();
        }
        server = HttpServer.create(new InetSocketAddress(config.host(), config.port()), 0);
        server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        server.createContext("/", this::handle);
        server.start();
    }

    public int port() { return server.getAddress().getPort(); }

    public void stop() { if (server != null) server.stop(1); }

    // ------------------------------------------------------------------ roteamento
    private void handle(HttpExchange ex) throws IOException {
        try {
            String path = ex.getRequestURI().getPath();
            String method = ex.getRequestMethod();

            if (path.equals("/static/app.css") && method.equals("GET")) {
                ex.getResponseHeaders().set("Cache-Control", "public, max-age=3600");
                send(ex, 200, "text/css; charset=utf-8", css);
                return;
            }
            if (path.equals("/login")) { login(ex, method); return; }

            Auth.Session session = currentSession(ex);
            if (path.equals("/logout") && method.equals("POST")) { logout(ex, session); return; }

            User user = session == null || session.userId == 0 ? null : store.findUser(session.userId).orElse(null);
            if (user == null) {
                String q = ex.getRequestURI().getRawQuery();
                String next = path + (q == null ? "" : "?" + q);
                redirect(ex, "/login?next=" + URLEncoder.encode(next, StandardCharsets.UTF_8));
                return;
            }

            if (path.equals("/")) {
                if (method.equals("GET")) productList(ex, session, user);
                else if (method.equals("POST")) addProduct(ex, session, user);
                else methodNotAllowed(ex);
                return;
            }
            Matcher m = PRODUCT_ROUTE.matcher(path);
            if (m.matches()) { productAction(ex, session, user, Long.parseLong(m.group(1)), m.group(2), method); return; }

            html(ex, 404, Views.notFound());
        } catch (Throwable t) {
            LOG.log(Level.SEVERE, "Erro ao tratar " + ex.getRequestURI(), t);
            try {
                send(ex, 500, "text/plain; charset=utf-8", "Erro interno do servidor.".getBytes(StandardCharsets.UTF_8));
            } catch (IOException ignored) { /* resposta já iniciada */ }
        } finally {
            ex.close();
        }
    }

    // ------------------------------------------------------------------ autenticação
    private void login(HttpExchange ex, String method) throws IOException {
        Auth.Session session = currentSession(ex);
        if (session == null) session = newSession(ex);
        String ip = ex.getRemoteAddress().getAddress().getHostAddress();

        if (method.equals("GET")) {
            Map<String, String> q = parseQuery(ex.getRequestURI().getRawQuery());
            if (session.userId != 0 && store.findUser(session.userId).isPresent()) { redirect(ex, "/"); return; }
            html(ex, 200, Views.login(session.csrf, safeNext(q.get("next")), "", false, false));
            return;
        }
        if (!method.equals("POST")) { methodNotAllowed(ex); return; }

        Map<String, String> f = readForm(ex);
        if (!csrfOk(session, f)) { forbidden(ex); return; }
        String username = f.getOrDefault("username", "").strip();
        String next = safeNext(f.get("next"));

        if (limiter.blocked(ip)) { html(ex, 429, Views.login(session.csrf, next, username, false, true)); return; }

        User u = store.findUserByName(username).orElse(null);
        boolean ok = Auth.verifyPassword(f.getOrDefault("password", ""), u == null ? DUMMY_HASH : u.passwordHash) && u != null;
        if (!ok) {
            limiter.failure(ip);
            html(ex, 200, Views.login(session.csrf, next, username, true, false));
            return;
        }
        limiter.reset(ip);
        sessions.destroy(session.id);               // novo id após o login (evita session fixation)
        Auth.Session fresh = newSession(ex);
        fresh.userId = u.id;
        redirect(ex, next);
    }

    private void logout(HttpExchange ex, Auth.Session session) throws IOException {
        if (session == null || !csrfOk(session, readForm(ex))) { forbidden(ex); return; }
        sessions.destroy(session.id);
        ex.getResponseHeaders().add("Set-Cookie", cookie("", 0));
        redirect(ex, "/login");
    }

    /** Aceita apenas caminhos relativos do próprio site. */
    private static String safeNext(String next) {
        if (next == null || !next.startsWith("/") || next.startsWith("//") || next.startsWith("/\\")
                || next.startsWith("/login")) return "/";
        return next;
    }

    // ------------------------------------------------------------------ produtos
    private void productList(HttpExchange ex, Auth.Session session, User user) throws IOException {
        Map<String, String> q = parseQuery(ex.getRequestURI().getRawQuery());
        String wanted = q.getOrDefault("filtro", "all");
        String filter = Set.of("hit", "error", "paused").contains(wanted) ? wanted : "all";
        long open = parseId(q.get("historico"));

        List<Views.Row> rows = new ArrayList<>();
        for (Product p : store.productsOf(user.id)) {
            rows.add(Views.decorate(p, store.latestPrice(p.id).orElse(null), store.lowestPrice(p.id).orElse(null)));
        }
        List<PriceHistory> history = List.of();
        if (open > 0) {
            Optional<Product> p = store.findProduct(open, user.id);
            if (p.isPresent()) history = store.historyOf(open, 500); else open = 0;
        }
        html(ex, 200, Views.productList(user.username, session.csrf, session.drainFlash(), rows, filter, open, history, Instant.now()));
    }

    private void addProduct(HttpExchange ex, Auth.Session session, User user) throws IOException {
        Map<String, String> f = readForm(ex);
        if (!csrfOk(session, f)) { forbidden(ex); return; }
        String url = f.getOrDefault("url", "").strip();
        String targetRaw = f.getOrDefault("target_price", "").strip();
        BigDecimal target = Scraper.parsePrice(targetRaw);
        String urlError;

        if (url.isEmpty() || targetRaw.isEmpty()) session.flash("error", "Informe a URL e o preço desejado.");
        else if (target == null) session.flash("error", "Preço inválido. Use um formato como 199,90.");
        else if (url.length() > 1000) session.flash("error", "URL muito longa.");
        else if ((urlError = Scraper.validatePublicUrl(url)) != null) session.flash("error", urlError);
        else if (store.productExists(user.id, url)) session.flash("error", "Você já está acompanhando esta URL.");
        else {
            Product p = store.addProduct(user.id, url, target);
            if (monitor.enqueueScrape(p.id)) session.flash("success", "Produto adicionado. A primeira verificação foi iniciada.");
            else session.flash("warning", "Produto adicionado, mas a fila de verificação está indisponível. Ele será verificado no próximo ciclo.");
        }
        redirect(ex, "/");
    }

    private void productAction(HttpExchange ex, Auth.Session session, User user, long id, String action, String method)
            throws IOException {
        Product p = store.findProduct(id, user.id).orElse(null);   // 404 também para produtos de outros usuários
        if (p == null) { html(ex, 404, Views.notFound()); return; }

        if (action.equals("history")) {
            if (!method.equals("GET")) { methodNotAllowed(ex); return; }
            send(ex, 200, "application/json; charset=utf-8",
                    Views.historyJson(p, store.historyOf(id, 500)).getBytes(StandardCharsets.UTF_8));
            return;
        }
        if (action.equals("delete") && method.equals("GET")) { html(ex, 200, Views.confirmDelete(session.csrf, p)); return; }
        if (!method.equals("POST")) { methodNotAllowed(ex); return; }
        if (!csrfOk(session, readForm(ex))) { forbidden(ex); return; }

        switch (action) {
            case "delete" -> {
                store.deleteProduct(id);
                session.flash("success", "Produto removido.");
            }
            case "toggle" -> {
                p.active = !p.active;
                store.updateProduct(p);
                session.flash("success", p.active ? "Acompanhamento retomado." : "Acompanhamento pausado.");
            }
            case "scrape" -> {
                if (monitor.enqueueScrape(id)) session.flash("success", "Verificação iniciada. Atualize a página em instantes.");
                else session.flash("error", "A fila de verificação está indisponível. Tente novamente mais tarde.");
            }
            default -> { }
        }
        redirect(ex, "/");
    }

    // ------------------------------------------------------------------ utilidades HTTP
    private Auth.Session currentSession(HttpExchange ex) {
        for (String header : ex.getRequestHeaders().getOrDefault("Cookie", List.of())) {
            for (String part : header.split(";")) {
                String[] kv = part.trim().split("=", 2);
                if (kv.length == 2 && kv[0].equals("sid")) {
                    Auth.Session s = sessions.get(kv[1]);
                    if (s != null) return s;
                }
            }
        }
        return null;
    }

    private Auth.Session newSession(HttpExchange ex) {
        Auth.Session s = sessions.create();
        ex.getResponseHeaders().add("Set-Cookie", cookie(s.id, Auth.SESSION_SECONDS));
        return s;
    }

    private String cookie(String value, long maxAge) {
        return "sid=" + value + "; Path=/; HttpOnly; SameSite=Lax; Max-Age=" + maxAge
                + (config.cookieSecure() ? "; Secure" : "");
    }

    private static boolean csrfOk(Auth.Session s, Map<String, String> form) {
        String t = form.get("csrf");
        return t != null && MessageDigest.isEqual(t.getBytes(StandardCharsets.UTF_8), s.csrf.getBytes(StandardCharsets.UTF_8));
    }

    private static Map<String, String> readForm(HttpExchange ex) throws IOException {
        byte[] body = ex.getRequestBody().readNBytes(MAX_FORM + 1);
        if (body.length > MAX_FORM) return Map.of();
        return parseQuery(new String(body, StandardCharsets.UTF_8));
    }

    static Map<String, String> parseQuery(String raw) {
        Map<String, String> out = new HashMap<>();
        if (raw == null || raw.isEmpty()) return out;
        for (String pair : raw.split("&")) {
            int eq = pair.indexOf('=');
            try {
                String k = URLDecoder.decode(eq < 0 ? pair : pair.substring(0, eq), StandardCharsets.UTF_8);
                String v = eq < 0 ? "" : URLDecoder.decode(pair.substring(eq + 1), StandardCharsets.UTF_8);
                out.putIfAbsent(k, v);
            } catch (IllegalArgumentException ignored) { /* par malformado é ignorado */ }
        }
        return out;
    }

    private static long parseId(String s) {
        try {
            return s == null ? 0 : Long.parseLong(s);
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    private void html(HttpExchange ex, int status, String body) throws IOException {
        send(ex, status, "text/html; charset=utf-8", body.getBytes(StandardCharsets.UTF_8));
    }

    private void forbidden(HttpExchange ex) throws IOException {
        send(ex, 403, "text/html; charset=utf-8",
                "<p>Sessão expirada ou requisição inválida. <a href=\"/\">Voltar</a> e tentar de novo.</p>".getBytes(StandardCharsets.UTF_8));
    }

    private void methodNotAllowed(HttpExchange ex) throws IOException {
        send(ex, 405, "text/plain; charset=utf-8", "Método não permitido.".getBytes(StandardCharsets.UTF_8));
    }

    private void redirect(HttpExchange ex, String location) throws IOException {
        ex.getResponseHeaders().set("Location", location);
        securityHeaders(ex);
        ex.sendResponseHeaders(303, -1);
    }

    private void send(HttpExchange ex, int status, String type, byte[] body) throws IOException {
        Headers h = ex.getResponseHeaders();
        h.set("Content-Type", type);
        if (!h.containsKey("Cache-Control")) h.set("Cache-Control", "no-store");
        securityHeaders(ex);
        ex.sendResponseHeaders(status, body.length == 0 ? -1 : body.length);
        if (body.length > 0) try (OutputStream os = ex.getResponseBody()) { os.write(body); }
    }

    private static void securityHeaders(HttpExchange ex) {
        Headers h = ex.getResponseHeaders();
        h.set("X-Content-Type-Options", "nosniff");
        h.set("X-Frame-Options", "DENY");
        h.set("Referrer-Policy", "same-origin");
        h.set("Content-Security-Policy", "default-src 'self'; img-src * data:; style-src 'self' 'unsafe-inline'; "
                + "script-src 'none'; frame-ancestors 'none'; form-action 'self'; base-uri 'none'");
    }
}
