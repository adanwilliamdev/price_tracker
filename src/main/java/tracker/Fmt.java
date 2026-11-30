package tracker;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.*;
import java.time.format.DateTimeFormatter;

/** Formatação em pt-BR sem depender de dados de locale do JDK. */
public final class Fmt {
    private Fmt() {}

    /** 1299.9 -> "1.299,90" */
    public static String money(BigDecimal v) {
        String s = v.setScale(2, RoundingMode.HALF_EVEN).toPlainString();
        boolean neg = s.startsWith("-");
        if (neg) s = s.substring(1);
        String[] parts = s.split("\\.");
        StringBuilder sb = new StringBuilder();
        String ip = parts[0];
        for (int i = 0; i < ip.length(); i++) {
            if (i > 0 && (ip.length() - i) % 3 == 0) sb.append('.');
            sb.append(ip.charAt(i));
        }
        return (neg ? "-" : "") + sb + "," + parts[1];
    }

    public static String money(double v) { return money(BigDecimal.valueOf(v)); }

    public static String brl(double v) { return "R$\u00a0" + money(v); }

    public static String brl(BigDecimal v) { return "R$\u00a0" + money(v); }

    public static String shortDate(Instant t) {
        return DateTimeFormatter.ofPattern("dd/MM").format(t.atZone(Monitor.ZONE));
    }

    public static String longDate(Instant t) {
        return DateTimeFormatter.ofPattern("dd/MM HH:mm").format(t.atZone(Monitor.ZONE));
    }

    private static String unit(long n, String one, String many) { return n + " " + (n == 1 ? one : many); }

    /** Equivalente ao filtro "timesince" do Django (até duas unidades). */
    public static String timeSince(Instant then, Instant now) {
        long secs = Math.max(0, Duration.between(then, now).getSeconds());
        long[] size = {365L * 86400, 30L * 86400, 7L * 86400, 86400, 3600, 60};
        String[][] names = {{"ano", "anos"}, {"mês", "meses"}, {"semana", "semanas"},
                {"dia", "dias"}, {"hora", "horas"}, {"minuto", "minutos"}};
        for (int i = 0; i < size.length; i++) {
            long n = secs / size[i];
            if (n > 0) {
                String out = unit(n, names[i][0], names[i][1]);
                if (i + 1 < size.length) {
                    long m = (secs - n * size[i]) / size[i + 1];
                    if (m > 0) out += ", " + unit(m, names[i + 1][0], names[i + 1][1]);
                }
                return out;
            }
        }
        return "0 minutos";
    }

    public static String truncate(String s, int max) {
        return s.length() <= max ? s : s.substring(0, max - 1) + "…";
    }

    public static String esc(String s) {
        if (s == null) return "";
        StringBuilder sb = new StringBuilder(s.length() + 16);
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '&': sb.append("&amp;"); break;
                case '<': sb.append("&lt;"); break;
                case '>': sb.append("&gt;"); break;
                case '"': sb.append("&quot;"); break;
                case '\'': sb.append("&#x27;"); break;
                default: sb.append(c);
            }
        }
        return sb.toString();
    }
}
