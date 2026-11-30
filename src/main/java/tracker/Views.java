package tracker;

import tracker.Models.*;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.*;

import static tracker.Fmt.esc;

/** Front-end em Java: renderiza as páginas HTML (e o gráfico SVG) no servidor, sem JavaScript. */
public final class Views {
    private Views() {}

    /** Produto + dados calculados para a tela (status, régua, menor preço). */
    public static final class Row {
        public final Product p;
        public BigDecimal latest, lowest;
        public String status;                 // paused | pending | hit | waiting
        public boolean hasError;
        public int curPct, tgtPct, segLeft, segWidth, gapPct;
        public BigDecimal gap;

        Row(Product p) { this.p = p; }
    }

    public record Counts(int total, int hit, int error, int paused) {}

    public static Row decorate(Product p, BigDecimal latest, BigDecimal lowest) {
        Row r = new Row(p);
        r.latest = latest;
        r.lowest = lowest;
        BigDecimal target = p.targetPrice;
        if (!p.active) r.status = "paused";
        else if (latest == null) r.status = "pending";
        else if (latest.compareTo(target) <= 0) r.status = "hit";
        else r.status = "waiting";
        r.hasError = !p.lastError.isEmpty();

        if (latest != null) {
            // a régua é ampliada em volta dos dois valores para que a distância fique visível
            BigDecimal lo = latest.min(target).multiply(new BigDecimal("0.8"));
            BigDecimal hi = latest.max(target).multiply(new BigDecimal("1.05"));
            BigDecimal span = hi.subtract(lo);
            r.curPct = latest.subtract(lo).multiply(BigDecimal.valueOf(100)).divide(span, 0, RoundingMode.DOWN).intValue();
            r.tgtPct = target.subtract(lo).multiply(BigDecimal.valueOf(100)).divide(span, 0, RoundingMode.DOWN).intValue();
            r.segLeft = Math.min(r.curPct, r.tgtPct);
            r.segWidth = Math.abs(r.curPct - r.tgtPct);
            r.gap = latest.subtract(target).abs();
            r.gapPct = r.gap.multiply(BigDecimal.valueOf(100)).divide(target, 0, RoundingMode.HALF_EVEN).intValue();
        }
        return r;
    }

    public static boolean matches(Row r, String filter) {
        return switch (filter) {
            case "hit" -> r.status.equals("hit");
            case "error" -> r.hasError;
            case "paused" -> r.status.equals("paused");
            default -> true;
        };
    }

    // ------------------------------------------------------------------ layout
    private static String page(String title, String body) {
        return "<!DOCTYPE html>\n<html lang=\"pt-br\">\n<head>\n<meta charset=\"UTF-8\">\n"
                + "<meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">\n"
                + "<meta name=\"color-scheme\" content=\"light dark\">\n"
                + "<title>" + esc(title) + "</title>\n"
                + "<link rel=\"stylesheet\" href=\"/static/app.css\">\n</head>\n<body>\n" + body + "\n</body>\n</html>\n";
    }

    private static String brand() {
        return "<svg class=\"brand-mark\" viewBox=\"0 0 32 32\" aria-hidden=\"true\">"
                + "<path d=\"M10 3h19v26H10L2 16z\" fill=\"#ffd84d\"/>"
                + "<circle cx=\"10\" cy=\"16\" r=\"2.6\" fill=\"#142033\"/>"
                + "<path d=\"M16 11h9M16 16h9M16 21h5\" stroke=\"#142033\" stroke-width=\"2\" stroke-linecap=\"round\"/></svg>"
                + "<span>Rastreador de Preços</span>";
    }

    private static String csrf(String token) {
        return "<input type=\"hidden\" name=\"csrf\" value=\"" + esc(token) + "\">";
    }

    private static String flashes(List<String[]> flash) {
        if (flash.isEmpty()) return "";
        StringBuilder sb = new StringBuilder("<ul class=\"notes\" role=\"status\">");
        for (String[] m : flash) sb.append("<li class=\"note ").append(esc(m[0])).append("\"><span>")
                .append(esc(m[1])).append("</span></li>");
        return sb.append("</ul>").toString();
    }

    private static String plural(int n, String s) { return n == 1 ? "" : s; }

    // ------------------------------------------------------------------ login
    public static String login(String csrfToken, String next, String username, boolean failed, boolean blocked) {
        String err = blocked
                ? "<p class=\"auth-error\" role=\"alert\">Muitas tentativas. Aguarde alguns minutos e tente de novo.</p>"
                : failed ? "<p class=\"auth-error\" role=\"alert\">Usuário ou senha incorretos. Confira os dados e tente de novo.</p>" : "";
        return page("Entrar · Rastreador de Preços",
                "<div class=\"auth\">\n<section class=\"auth-hero\">\n"
                        + "<a class=\"brand\" href=\"/\">" + brand() + "</a>\n<div>\n"
                        + "<span class=\"tag tag-xl\" aria-hidden=\"true\"><small>R$</small>1.299,90</span>\n"
                        + "<h1>Compre quando o preço chegar no seu valor.</h1>\n"
                        + "<p>Cole o link do produto, defina o preço desejado e receba um e-mail quando ele chegar lá.</p>\n"
                        + "</div>\n<span></span>\n</section>\n"
                        + "<main class=\"auth-panel\">\n<form method=\"post\" action=\"/login\" class=\"auth-form\">\n"
                        + csrf(csrfToken) + "<h2>Entrar</h2>\n" + err
                        + "<div class=\"field\"><label for=\"id_username\">Usuário</label>"
                        + "<input id=\"id_username\" type=\"text\" name=\"username\" value=\"" + esc(username) + "\" "
                        + "autocomplete=\"username\" autocapitalize=\"none\" autofocus required></div>\n"
                        + "<div class=\"field\"><label for=\"id_password\">Senha</label>"
                        + "<input id=\"id_password\" type=\"password\" name=\"password\" autocomplete=\"current-password\" required></div>\n"
                        + "<input type=\"hidden\" name=\"next\" value=\"" + esc(next) + "\">\n"
                        + "<button class=\"btn\" type=\"submit\">Entrar</button>\n"
                        + "<p class=\"auth-help\">Ainda não tem acesso? Peça a um administrador para criar sua conta "
                        + "(<code>create-user</code>).</p>\n</form>\n</main>\n</div>");
    }

    // ------------------------------------------------------------------ lista
    public static String productList(String username, String csrfToken, List<String[]> flash, List<Row> rows,
                                     String filter, long openHistoryId, List<PriceHistory> openHistory, Instant now) {
        Counts c = new Counts(rows.size(),
                (int) rows.stream().filter(r -> r.status.equals("hit")).count(),
                (int) rows.stream().filter(r -> r.hasError).count(),
                (int) rows.stream().filter(r -> r.status.equals("paused")).count());

        StringBuilder b = new StringBuilder();
        b.append("<div class=\"shell\">\n<header class=\"topbar\">\n<a class=\"brand\" href=\"/\">").append(brand()).append("</a>\n")
                .append("<div class=\"user\"><span>").append(esc(username)).append("</span>")
                .append("<form method=\"post\" action=\"/logout\">").append(csrf(csrfToken))
                .append("<button class=\"btn btn-quiet\" type=\"submit\">Sair</button></form></div>\n</header>\n<main>\n");

        b.append("<section class=\"intro\"><h1>Seus produtos</h1><p class=\"lead\">");
        if (c.total() > 0) {
            b.append("Você acompanha ").append(c.total()).append(" produto").append(plural(c.total(), "s")).append(". ");
            if (c.hit() > 0) b.append(c.hit()).append(" já ").append(c.hit() == 1 ? "está" : "estão").append(" no preço desejado.");
            else b.append("Nenhum chegou ao preço desejado ainda.");
        } else {
            b.append("Cole o link de um produto e o preço que você quer pagar. Avisamos por e-mail quando ele chegar lá.");
        }
        b.append("</p></section>\n").append(flashes(flash));

        b.append("<form method=\"post\" action=\"/\" class=\"adder\">").append(csrf(csrfToken))
                .append("<div class=\"field\"><label for=\"url\">Link do produto</label>")
                .append("<input id=\"url\" type=\"url\" name=\"url\" placeholder=\"https://loja.com.br/produto\" required autocomplete=\"off\"></div>")
                .append("<div class=\"field\"><label for=\"target_price\">Preço desejado (R$)</label>")
                .append("<input id=\"target_price\" type=\"text\" name=\"target_price\" inputmode=\"decimal\" placeholder=\"199,90\" required autocomplete=\"off\"></div>")
                .append("<button class=\"btn\" type=\"submit\">Adicionar produto</button></form>\n");

        if (rows.isEmpty()) {
            b.append("<div class=\"ledger empty\" style=\"margin-top: 2rem;\"><span class=\"tag tag-empty\"><small>R$</small>0,00</span>")
                    .append("<h3>Nenhum produto por aqui ainda</h3>")
                    .append("<p>Copie o endereço da página de um produto, cole no campo acima e informe quanto você quer pagar.</p></div>");
        } else {
            b.append("<div class=\"list-head\"><h2>Acompanhamento</h2><nav class=\"filters\" aria-label=\"Filtrar produtos\">")
                    .append(filterLink("all", "Todos (" + c.total() + ")", filter))
                    .append(filterLink("hit", "No preço (" + c.hit() + ")", filter))
                    .append(filterLink("error", "Com problema (" + c.error() + ")", filter))
                    .append(filterLink("paused", "Pausados (" + c.paused() + ")", filter))
                    .append("</nav></div>\n")
                    .append("<p class=\"legend\" aria-hidden=\"true\"><span><i class=\"dot\"></i> preço atual</span>")
                    .append("<span><i class=\"tick\"></i> preço desejado</span></p>\n<ul class=\"ledger\">\n");
            int shown = 0;
            for (Row r : rows) {
                if (!matches(r, filter)) continue;
                shown++;
                item(b, r, csrfToken, filter, openHistoryId, openHistory, now);
            }
            b.append("</ul>\n");
            if (shown == 0) b.append("<p class=\"no-match\">Nenhum produto nesta categoria.</p>\n");
        }
        b.append("</main>\n</div>");
        return page("Seus produtos · Rastreador de Preços", b.toString());
    }

    private static String filterLink(String key, String label, String current) {
        return "<a class=\"filter\" href=\"" + (key.equals("all") ? "/" : "/?filtro=" + key)
                + "\" aria-pressed=\"" + key.equals(current) + "\">" + esc(label) + "</a>";
    }

    private static void item(StringBuilder b, Row r, String csrfToken, String filter, long openId,
                             List<PriceHistory> openHistory, Instant now) {
        Product p = r.p;
        String initial = esc(p.displayName().substring(0, 1).toUpperCase(Locale.ROOT));
        boolean open = p.id == openId;
        String filterQs = filter.equals("all") ? "" : "&filtro=" + filter;

        b.append("<li class=\"item\" id=\"produto-").append(p.id).append("\">\n<div class=\"item-thumb\"><span aria-hidden=\"true\">")
                .append(initial).append("</span>");
        if (isHttp(p.imageUrl)) {
            b.append("<img src=\"").append(esc(p.imageUrl)).append("\" alt=\"\" loading=\"lazy\" referrerpolicy=\"no-referrer\">");
        }
        b.append("</div>\n<div class=\"item-main\"><h3 class=\"item-name\"><a href=\"").append(esc(p.url))
                .append("\" target=\"_blank\" rel=\"noopener noreferrer\">").append(esc(Fmt.truncate(p.displayName(), 90))).append("</a>");
        if (!p.active) b.append("<span class=\"pill\">Pausado</span>");
        b.append("</h3><p class=\"item-meta\">").append(esc(p.domain())).append(", ")
                .append(p.lastChecked != null ? "verificado há " + Fmt.timeSince(p.lastChecked, now) : "ainda não verificado")
                .append("</p>");
        if (r.hasError) b.append("<p class=\"item-error\">A última verificação falhou: ").append(esc(p.lastError)).append("</p>");

        b.append("<div class=\"item-actions\">");
        if (open) b.append("<a class=\"btn btn-quiet\" aria-expanded=\"true\" href=\"/?x=1").append(filterQs.replace("&", "&amp;"))
                .append("#produto-").append(p.id).append("\">Histórico</a>");
        else b.append("<a class=\"btn btn-quiet\" aria-expanded=\"false\" href=\"/?historico=").append(p.id)
                .append(filterQs.replace("&", "&amp;")).append("#produto-").append(p.id).append("\">Histórico</a>");
        b.append(postButton("/product/" + p.id + "/scrape", csrfToken, "Verificar agora", ""))
                .append(postButton("/product/" + p.id + "/toggle", csrfToken, p.active ? "Pausar" : "Retomar", ""))
                .append("<a class=\"btn btn-quiet btn-danger\" href=\"/product/").append(p.id).append("/delete\">Remover</a>")
                .append("</div></div>\n");

        b.append("<div class=\"item-price\">");
        if (r.latest != null) {
            boolean hit = r.status.equals("hit");
            b.append("<span class=\"tag").append(hit ? " tag-hit" : "").append("\"><small>R$</small>").append(Fmt.money(r.latest)).append("</span>")
                    .append("<div class=\"gauge\" role=\"img\" aria-label=\"Preço atual R$ ").append(Fmt.money(r.latest))
                    .append(", preço desejado R$ ").append(Fmt.money(p.targetPrice)).append("\">")
                    .append("<span class=\"gauge-seg").append(hit ? " gauge-seg-hit" : "").append("\" style=\"left: ").append(r.segLeft)
                    .append("%; width: ").append(r.segWidth).append("%;\"></span>")
                    .append("<span class=\"gauge-target\" style=\"left: ").append(r.tgtPct).append("%;\"></span>")
                    .append("<span class=\"gauge-now\" style=\"left: ").append(r.curPct).append("%;\"></span></div>")
                    .append("<p class=\"gauge-note\">Desejado: <strong>R$ ").append(Fmt.money(p.targetPrice)).append("</strong>. ");
            if (hit) b.append("<span class=\"good\">Está R$ ").append(Fmt.money(r.gap)).append(" abaixo da meta.</span> ");
            else b.append("Faltam R$ ").append(Fmt.money(r.gap)).append(" (").append(r.gapPct).append("%). ");
            if (r.lowest != null && r.lowest.compareTo(r.latest) != 0) {
                b.append("Menor preço visto: R$ ").append(Fmt.money(r.lowest)).append(".");
            }
            b.append("</p>");
        } else {
            b.append("<span class=\"tag tag-empty\"><small>R$</small>—</span><p class=\"gauge-note\">Desejado: <strong>R$ ")
                    .append(Fmt.money(p.targetPrice)).append("</strong>. ")
                    .append(p.active ? "Aguardando a primeira leitura do preço." : "Acompanhamento pausado.").append("</p>");
        }
        b.append("</div>\n");

        if (open) {
            b.append("<div class=\"item-chart\" id=\"grafico-").append(p.id).append("\">")
                    .append(chart(openHistory, p.targetPrice)).append("</div>\n");
        }
        b.append("</li>\n");
    }

    private static boolean isHttp(String u) {
        return u != null && (u.startsWith("http://") || u.startsWith("https://"));
    }

    private static String postButton(String action, String csrfToken, String label, String extra) {
        return "<form method=\"post\" action=\"" + action + "\">" + csrf(csrfToken)
                + "<button class=\"btn btn-quiet\" type=\"submit\"" + extra + ">" + esc(label) + "</button></form>";
    }

    // ------------------------------------------------------------------ confirmação de remoção
    public static String confirmDelete(String csrfToken, Product p) {
        return page("Remover produto · Rastreador de Preços",
                "<div class=\"shell\"><header class=\"topbar\"><a class=\"brand\" href=\"/\">" + brand() + "</a></header><main>"
                        + "<section class=\"intro\"><h1>Remover produto?</h1><p class=\"lead\">"
                        + "Remover <strong>" + esc(Fmt.truncate(p.displayName(), 90)) + "</strong> e todo o histórico de preços dele? "
                        + "Esta ação não pode ser desfeita.</p></section>"
                        + "<form method=\"post\" action=\"/product/" + p.id + "/delete\" class=\"item-actions\">" + csrf(csrfToken)
                        + "<button class=\"btn\" type=\"submit\">Sim, remover</button>"
                        + "<a class=\"btn btn-quiet\" href=\"/\">Cancelar</a></form></main></div>");
    }

    public static String notFound() {
        return page("Não encontrado · Rastreador de Preços",
                "<div class=\"shell\"><header class=\"topbar\"><a class=\"brand\" href=\"/\">" + brand() + "</a></header><main>"
                        + "<section class=\"intro\"><h1>Não encontrado</h1><p class=\"lead\">A página ou o produto não existe.</p>"
                        + "<p><a class=\"btn btn-quiet\" href=\"/\">Voltar</a></p></section></main></div>");
    }

    // ------------------------------------------------------------------ gráfico SVG (lado servidor)
    /** Gera duas versões do SVG (larga e estreita); o CSS escolhe uma conforme a largura da tela. */
    static String chart(List<PriceHistory> rows, BigDecimal targetBd) {
        String wide = svg(rows, targetBd, 720);
        if (rows.size() < 2) return wide;               // mensagem de texto: não duplica
        return "<div class=\"chart-wide\">" + wide + "</div><div class=\"chart-narrow\">" + svg(rows, targetBd, 380) + "</div>";
    }

    private static String svg(List<PriceHistory> rows, BigDecimal targetBd, int width) {
        if (rows.isEmpty()) return "Ainda não há leituras. Use “Verificar agora” para registrar o primeiro preço.";
        if (rows.size() == 1) {
            PriceHistory h = rows.get(0);
            return "Só há uma leitura: " + esc(Fmt.brl(h.price)) + " em " + Fmt.longDate(h.capturedAt)
                    + ". O gráfico aparece a partir da segunda.";
        }
        final int W = width, H = 230;
        final int mt = 14, mr = 14, mb = 26, ml = width < 480 ? 80 : 86;
        double target = targetBd.doubleValue();
        double[] prices = rows.stream().mapToDouble(h -> h.price.doubleValue()).toArray();
        double lo = Math.min(Arrays.stream(prices).min().getAsDouble(), target);
        double hi = Math.max(Arrays.stream(prices).max().getAsDouble(), target);
        double pad = (hi - lo) * 0.12;
        if (pad == 0) pad = hi * 0.05;
        lo = Math.max(0, lo - pad);
        hi += pad;
        final double flo = lo, fhi = hi;

        long t0 = rows.get(0).capturedAt.toEpochMilli(), t1 = rows.get(rows.size() - 1).capturedAt.toEpochMilli();
        java.util.function.LongToDoubleFunction x = t -> ml + (double) (t - t0) / Math.max(t1 - t0, 1) * (W - ml - mr);
        java.util.function.DoubleUnaryOperator y = p -> mt + (1 - (p - flo) / (fhi - flo)) * (H - mt - mb);

        double first = prices[0], last = prices[prices.length - 1];
        StringBuilder s = new StringBuilder();
        s.append("<svg viewBox=\"0 0 ").append(W).append(' ').append(H).append("\" role=\"img\" aria-label=\"Histórico de preços: de ")
                .append(esc(Fmt.brl(first))).append(" para ").append(esc(Fmt.brl(last))).append(", mínimo ")
                .append(esc(Fmt.brl(Arrays.stream(prices).min().getAsDouble()))).append(", máximo ")
                .append(esc(Fmt.brl(Arrays.stream(prices).max().getAsDouble()))).append("\">");
        for (int i = 0; i < 4; i++) {
            double v = lo + (hi - lo) * i / 3;
            String yy = f1(y.applyAsDouble(v));
            s.append("<line class=\"chart-grid\" x1=\"").append(ml).append("\" x2=\"").append(W - mr).append("\" y1=\"").append(yy)
                    .append("\" y2=\"").append(yy).append("\"/><text class=\"chart-axis\" x=\"").append(ml - 8).append("\" y=\"")
                    .append(f1(Double.parseDouble(yy) + 4)).append("\" text-anchor=\"end\">").append(esc(Fmt.brl(v))).append("</text>");
        }
        s.append("<text class=\"chart-axis\" x=\"").append(ml).append("\" y=\"").append(H - 6).append("\">")
                .append(Fmt.shortDate(rows.get(0).capturedAt)).append("</text><text class=\"chart-axis\" x=\"").append(W - mr)
                .append("\" y=\"").append(H - 6).append("\" text-anchor=\"end\">")
                .append(Fmt.shortDate(rows.get(rows.size() - 1).capturedAt)).append("</text>");

        StringJoiner pts = new StringJoiner(" ");
        for (PriceHistory h : rows) pts.add(f1(x.applyAsDouble(h.capturedAt.toEpochMilli())) + "," + f1(y.applyAsDouble(h.price.doubleValue())));
        String base = f1(y.applyAsDouble(lo));
        s.append("<polygon class=\"chart-area\" points=\"").append(f1(x.applyAsDouble(t0))).append(',').append(base).append(' ')
                .append(pts).append(' ').append(f1(x.applyAsDouble(t1))).append(',').append(base).append("\"/>")
                .append("<polyline class=\"chart-line\" points=\"").append(pts).append("\"/>");

        String ty = f1(y.applyAsDouble(target));
        s.append("<line class=\"chart-target\" x1=\"").append(ml).append("\" x2=\"").append(W - mr).append("\" y1=\"").append(ty)
                .append("\" y2=\"").append(ty).append("\"/><text class=\"chart-target-label\" x=\"").append(ml + 6).append("\" y=\"")
                .append(f1(Double.parseDouble(ty) - 6)).append("\">Desejado ").append(esc(Fmt.brl(target))).append("</text>");

        // pontos com dica nativa do navegador (<title>) no lugar do tooltip em JavaScript
        for (PriceHistory h : rows) {
            s.append("<circle class=\"chart-hit\" r=\"7\" cx=\"").append(f1(x.applyAsDouble(h.capturedAt.toEpochMilli())))
                    .append("\" cy=\"").append(f1(y.applyAsDouble(h.price.doubleValue()))).append("\"><title>")
                    .append(esc(Fmt.brl(h.price))).append(" em ").append(Fmt.longDate(h.capturedAt)).append("</title></circle>");
        }
        s.append("<circle class=\"chart-dot\" r=\"5\" cx=\"").append(f1(x.applyAsDouble(t1))).append("\" cy=\"")
                .append(f1(y.applyAsDouble(last))).append("\"/></svg>");
        return s.toString();
    }

    private static String f1(double v) { return String.format(Locale.ROOT, "%.1f", v); }

    // ------------------------------------------------------------------ JSON do histórico (API)
    public static String historyJson(Product p, List<PriceHistory> rows) {
        StringBuilder sb = new StringBuilder("{\"product\":").append(jsonStr(p.displayName()))
                .append(",\"target\":").append(p.targetPrice.toPlainString()).append(",\"history\":[");
        for (int i = 0; i < rows.size(); i++) {
            if (i > 0) sb.append(',');
            PriceHistory h = rows.get(i);
            sb.append("{\"date\":").append(jsonStr(h.capturedAt.atZone(Monitor.ZONE).toOffsetDateTime().toString()))
                    .append(",\"price\":").append(h.price.toPlainString()).append('}');
        }
        return sb.append("]}").toString();
    }

    private static String jsonStr(String s) {
        StringBuilder sb = new StringBuilder("\"");
        for (char c : s.toCharArray()) {
            switch (c) {
                case '"': sb.append("\\\""); break;
                case '\\': sb.append("\\\\"); break;
                case '\n': sb.append("\\n"); break;
                case '\r': sb.append("\\r"); break;
                case '\t': sb.append("\\t"); break;
                default: if (c < 0x20) sb.append(String.format("\\u%04x", (int) c)); else sb.append(c);
            }
        }
        return sb.append('"').toString();
    }
}
