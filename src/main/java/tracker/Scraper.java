package tracker;

import tracker.Html.Node;

import java.io.*;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.net.*;
import java.net.http.*;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.GZIPInputStream;

/**
 * Extração de preço de páginas de produto. Ordem de tentativa:
 *   1. JSON-LD (schema.org/Product)  -> preço, nome e imagem
 *   2. meta / itemprop (og:price:amount, product:price:amount, itemprop="price")
 *   3. Elementos HTML com "price" na classe/id (heurística)
 */
public final class Scraper implements PriceFetcher {
    public record ScrapeResult(BigDecimal price, String title, String imageUrl, String error) {
        public static ScrapeResult failure(String error) { return new ScrapeResult(null, "", "", error); }
        public boolean ok() { return price != null; }
    }

    private static final String UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
            + "(KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36";
    private static final BigDecimal MAX_PRICE = new BigDecimal("99999999.99");
    private static final int MAX_BODY = 8 * 1024 * 1024;
    private static final int MAX_REDIRECTS = 5;
    private static final Pattern EXCLUDE_CLASS = Pattern.compile(
            "old|original|was|before|from|install|parcel|unit|ship|frete|discount|desconto|strike|riscad|list-price",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern PRICE_WORD = Pattern.compile("price|preco|preço", Pattern.CASE_INSENSITIVE);
    private static final Pattern REAIS = Pattern.compile("R\\$\\s*([\\d.,]+)");

    private final HttpClient client = HttpClient.newBuilder()
            .followRedirects(HttpClient.Redirect.NEVER) // redirecionamentos são seguidos manualmente e revalidados
            .connectTimeout(Duration.ofSeconds(15))
            .build();

    // ------------------------------------------------------------------ preço
    /** Converte texto/número em preço. Aceita '1.299,90', '1,299.90', '199.90', 'R$ 199'. */
    public static BigDecimal parsePrice(Object raw) {
        if (raw == null || raw instanceof Boolean) return null;
        String text;
        if (raw instanceof Number) {
            try {
                return finish(new BigDecimal(raw.toString()));
            } catch (NumberFormatException e) {
                return null;
            }
        }
        text = raw.toString().replaceAll("[^\\d,.]", "");
        text = text.replaceAll("^[.,]+|[.,]+$", "");
        if (text.isEmpty()) return null;

        int comma = text.lastIndexOf(','), dot = text.lastIndexOf('.');
        if (comma >= 0 && dot >= 0) {
            if (comma > dot) text = text.replace(".", "").replace(',', '.');   // 1.299,90
            else text = text.replace(",", "");                                  // 1,299.90
        } else if (comma >= 0) {
            String head = text.substring(0, comma), tail = text.substring(comma + 1);
            if (tail.length() == 3 && !head.isEmpty()) text = text.replace(",", "");   // 1,299 (milhar)
            else text = head.replace(",", "") + "." + tail;                              // 199,90
        } else if (dot >= 0) {
            String head = text.substring(0, dot), tail = text.substring(dot + 1);
            if (tail.length() == 3 && !head.isEmpty()) text = text.replace(".", "");   // 1.299 (milhar pt-BR)
            else text = head.replace(".", "") + "." + tail;                              // 199.90
        }
        try {
            return finish(new BigDecimal(text));
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static BigDecimal finish(BigDecimal v) {
        BigDecimal q = v.setScale(2, RoundingMode.HALF_EVEN);
        return q.signum() > 0 && q.compareTo(MAX_PRICE) <= 0 ? q : null;
    }

    private static BigDecimal priceFromText(String text) {
        if (text == null) return null;
        Matcher m = REAIS.matcher(text);
        if (m.find()) return parsePrice(m.group(1));
        if (text.matches("[\\s\\d.,]+")) return parsePrice(text);
        return null;
    }

    // ------------------------------------------------------------------ parsing do HTML
    private static void walk(Object node, List<Map<String, Object>> out) {
        if (node instanceof List<?> l) {
            for (Object o : l) walk(o, out);
        } else if (node instanceof Map<?, ?> m) {
            @SuppressWarnings("unchecked") Map<String, Object> mm = (Map<String, Object>) m;
            out.add(mm);
            for (Object v : mm.values()) if (v instanceof Map || v instanceof List) walk(v, out);
        }
    }

    private static boolean isProduct(Map<String, Object> n) {
        Object kind = n.get("@type");
        return kind instanceof List<?> l ? l.contains("Product") : "Product".equals(kind);
    }

    private static String firstStr(Object v) {
        if (v instanceof List<?> l) v = l.isEmpty() ? "" : l.get(0);
        if (v instanceof Map<?, ?> m) v = m.get("url");
        return v instanceof String s ? s : "";
    }

    private static List<BigDecimal> offerPrices(Object offers) {
        List<BigDecimal> prices = new ArrayList<>();
        List<Map<String, Object>> nodes = new ArrayList<>();
        walk(offers, nodes);
        for (Map<String, Object> offer : nodes) {
            for (String key : new String[]{"lowPrice", "price"}) {
                if (offer.containsKey(key)) {
                    BigDecimal p = parsePrice(offer.get(key));
                    if (p != null) { prices.add(p); break; }
                }
            }
            if (offer.get("priceSpecification") instanceof Map<?, ?> spec) {
                BigDecimal p = parsePrice(spec.get("price"));
                if (p != null) prices.add(p);
            }
        }
        return prices;
    }

    private record Ld(BigDecimal price, String name, String image) {}

    private static Ld fromJsonLd(Html doc) {
        for (Node tag : doc.find(n -> "script".equals(n.tag)
                && "application/ld+json".equalsIgnoreCase(n.attr("type") == null ? "" : n.attr("type").trim()))) {
            Object data;
            try {
                data = Json.parse(tag.children.isEmpty() ? "" : tag.children.get(0).text.trim());
            } catch (RuntimeException e) {
                continue;
            }
            List<Map<String, Object>> nodes = new ArrayList<>();
            walk(data, nodes);
            for (Map<String, Object> node : nodes) {
                if (isProduct(node)) {
                    List<BigDecimal> prices = offerPrices(node.get("offers"));
                    if (!prices.isEmpty()) {
                        return new Ld(Collections.min(prices), firstStr(node.get("name")), firstStr(node.get("image")));
                    }
                }
            }
        }
        return new Ld(null, "", "");
    }

    private static BigDecimal fromMeta(Html doc) {
        Set<String> wanted = Set.of("product:price:amount", "og:price:amount", "product:sale_price:amount");
        for (Node meta : doc.findByTag("meta")) {
            String key = firstNonNull(meta.attr("property"), meta.attr("name"), meta.attr("itemprop")).toLowerCase(Locale.ROOT);
            if (wanted.contains(key) || key.equals("price")) {
                BigDecimal p = parsePrice(meta.attr("content"));
                if (p != null) return p;
            }
        }
        for (Node el : doc.find(n -> n.tag != null && "price".equals(n.attr("itemprop")))) {
            BigDecimal p = parsePrice(el.attr("content"));
            if (p == null) p = priceFromText(el.text());
            if (p != null) return p;
        }
        return null;
    }

    private static BigDecimal fromDom(Html doc) {
        int checked = 0;
        for (Node el : doc.findByTag("span", "div", "p", "strong", "ins")) {
            List<String> classes = el.classes();
            if (classes.stream().noneMatch(c -> PRICE_WORD.matcher(c).find())) continue;
            if (EXCLUDE_CLASS.matcher(String.join(" ", classes)).find()) continue;
            BigDecimal p = priceFromText(el.text());
            if (p != null) return p;
            if (++checked >= 40) break;
        }
        for (Node el : doc.findByTag("span", "div", "p")) {
            String id = el.attr("id");
            if (id != null && PRICE_WORD.matcher(id).find()) {
                BigDecimal p = priceFromText(el.text());
                if (p != null) return p;
            }
        }
        return null;
    }

    private static String metaContent(Html doc, String... keys) {
        for (String key : keys) {
            Node tag = doc.first(n -> "meta".equals(n.tag) && key.equals(n.attr("property")));
            if (tag == null) tag = doc.first(n -> "meta".equals(n.tag) && key.equals(n.attr("name")));
            if (tag != null && tag.attr("content") != null && !tag.attr("content").isBlank()) {
                return tag.attr("content").trim();
            }
        }
        return "";
    }

    private static String firstNonNull(String... v) {
        for (String s : v) if (s != null) return s;
        return "";
    }

    /** Extrai preço/título/imagem de um HTML já baixado. */
    public static ScrapeResult parseHtml(String html) {
        Html doc = Html.parse(html);
        Ld ld = fromJsonLd(doc);
        BigDecimal price = ld.price();
        if (price == null) price = fromMeta(doc);
        if (price == null) price = fromDom(doc);

        String title = metaContent(doc, "og:title", "twitter:title");
        if (title.isEmpty()) title = ld.name();
        if (title.isEmpty()) {
            Node t = doc.first(n -> "title".equals(n.tag));
            if (t != null) title = t.text();
        }
        String image = metaContent(doc, "og:image", "twitter:image");
        if (image.isEmpty()) image = ld.image();

        title = String.join(" ", title.trim().split("\\s+"));
        title = title.length() > 255 ? title.substring(0, 255) : title;
        image = image.length() > 1000 ? image.substring(0, 1000) : image;
        return new ScrapeResult(price, title, image, price == null ? "Preço não encontrado na página." : "");
    }

    // ------------------------------------------------------------------ rede
    /** Retorna null se a URL é http(s) pública; senão, a mensagem de erro. Evita SSRF. */
    public static String validatePublicUrl(String url) {
        URI uri;
        try {
            uri = new URI(url.trim());
        } catch (URISyntaxException | NullPointerException e) {
            return "URL inválida.";
        }
        String scheme = uri.getScheme();
        String host = uri.getHost();
        if (scheme == null || !(scheme.equalsIgnoreCase("http") || scheme.equalsIgnoreCase("https")) || host == null) {
            return "Informe uma URL http(s) válida.";
        }
        InetAddress[] addrs;
        try {
            addrs = InetAddress.getAllByName(host);
        } catch (UnknownHostException e) {
            return "Não foi possível resolver o domínio da URL.";
        }
        for (InetAddress a : addrs) {
            if (!isGlobal(a)) return "A URL aponta para um endereço de rede interno.";
        }
        return null;
    }

    static boolean isGlobal(InetAddress a) {
        if (a.isAnyLocalAddress() || a.isLoopbackAddress() || a.isLinkLocalAddress()
                || a.isSiteLocalAddress() || a.isMulticastAddress()) return false;
        byte[] b = a.getAddress();
        if (b.length == 4) {
            int b0 = b[0] & 0xff, b1 = b[1] & 0xff, b2 = b[2] & 0xff;
            if (b0 == 0) return false;                                   // 0.0.0.0/8
            if (b0 == 100 && b1 >= 64 && b1 <= 127) return false;        // CGNAT 100.64/10
            if (b0 == 192 && b1 == 0 && (b2 == 0 || b2 == 2)) return false;   // 192.0.0/24, 192.0.2/24
            if (b0 == 198 && (b1 == 18 || b1 == 19)) return false;       // benchmark 198.18/15
            if (b0 == 198 && b1 == 51 && b2 == 100) return false;        // 198.51.100/24
            if (b0 == 203 && b1 == 0 && b2 == 113) return false;         // 203.0.113/24
            return b0 < 240;                                             // reservado 240/4 e broadcast
        }
        int b0 = b[0] & 0xff, b1 = b[1] & 0xff;
        if ((b0 & 0xfe) == 0xfc) return false;                           // fc00::/7 (ULA)
        if (b0 == 0x20 && b1 == 0x01 && b[2] == 0x0d && (b[3] & 0xff) == 0xb8) return false; // 2001:db8::/32
        return true;
    }

    /** Baixa o HTML seguindo redirecionamentos com revalidação. Retorna {html, erro}. */
    String[] fetchHtml(String url) {
        String current = url;
        for (int hop = 0; hop <= MAX_REDIRECTS; hop++) {
            String bad = validatePublicUrl(current);
            if (bad != null) return new String[]{"", bad};

            HttpResponse<InputStream> resp = null;
            String netError = "";
            for (int attempt = 0; attempt < 3; attempt++) {
                if (attempt > 0) sleep(1000L << (attempt - 1));
                try {
                    HttpRequest req = HttpRequest.newBuilder(URI.create(current))
                            .timeout(Duration.ofSeconds(15)).GET()
                            .header("User-Agent", UA)
                            .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
                            .header("Accept-Language", "pt-BR,pt;q=0.9,en;q=0.5")
                            .header("Accept-Encoding", "gzip")
                            .build();
                    resp = client.send(req, HttpResponse.BodyHandlers.ofInputStream());
                    int sc = resp.statusCode();
                    if (sc == 429 || sc >= 500 && sc != 501 && sc != 505) {
                        if (attempt < 2) { closeQuietly(resp.body()); continue; }
                    }
                    netError = "";
                    break;
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return new String[]{"", "Falha de rede: InterruptedException"};
                } catch (IOException | RuntimeException e) {
                    resp = null;
                    netError = "Falha de rede: " + e.getClass().getSimpleName();
                }
            }
            if (resp == null) return new String[]{"", netError};

            int sc = resp.statusCode();
            if (sc >= 300 && sc < 400 && resp.headers().firstValue("Location").isPresent()) {
                closeQuietly(resp.body());
                try {
                    current = URI.create(current).resolve(resp.headers().firstValue("Location").get()).toString();
                } catch (RuntimeException e) {
                    return new String[]{"", "Redirecionamento inválido."};
                }
                continue;
            }
            if (sc >= 400) {
                closeQuietly(resp.body());
                String hint = (sc == 401 || sc == 403 || sc == 429) ? " (o site pode estar bloqueando robôs)" : "";
                return new String[]{"", "HTTP " + sc + hint};
            }
            try {
                return new String[]{readBody(resp), ""};
            } catch (IOException e) {
                return new String[]{"", "Falha de rede: " + e.getClass().getSimpleName()};
            }
        }
        return new String[]{"", "Redirecionamentos demais."};
    }

    private static String readBody(HttpResponse<InputStream> resp) throws IOException {
        String enc = resp.headers().firstValue("Content-Encoding").orElse("");
        byte[] data;
        try (InputStream raw = resp.body();
             InputStream in = enc.equalsIgnoreCase("gzip") ? new GZIPInputStream(raw) : raw) {
            data = in.readNBytes(MAX_BODY);
        }
        Charset cs = StandardCharsets.UTF_8;
        String ct = resp.headers().firstValue("Content-Type").orElse("");
        Matcher m = Pattern.compile("charset=([\\w-]+)", Pattern.CASE_INSENSITIVE).matcher(ct);
        if (!m.find()) {
            m = Pattern.compile("<meta[^>]+charset=[\"']?([\\w-]+)", Pattern.CASE_INSENSITIVE)
                    .matcher(new String(data, 0, Math.min(data.length, 4096), StandardCharsets.ISO_8859_1));
            if (!m.find()) return new String(data, cs);
        }
        try {
            cs = Charset.forName(m.group(1));
        } catch (RuntimeException ignored) { /* mantém UTF-8 */ }
        return new String(data, cs);
    }

    private static void closeQuietly(InputStream in) {
        try { in.close(); } catch (IOException ignored) { }
    }

    private static void sleep(long ms) {
        try { Thread.sleep(ms); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
    }

    /** Pipeline completo. Nunca lança exceção: o erro vai em {@link ScrapeResult#error()}. */
    @Override
    public ScrapeResult scrape(String url) {
        try {
            String[] r = fetchHtml(url);
            return r[0].isEmpty() ? ScrapeResult.failure(r[1].isEmpty() ? "Resposta vazia." : r[1]) : parseHtml(r[0]);
        } catch (RuntimeException e) {
            return ScrapeResult.failure("Erro inesperado: " + e.getClass().getSimpleName());
        }
    }
}
