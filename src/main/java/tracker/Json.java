package tracker;

import java.math.BigDecimal;
import java.util.*;

/** Parser JSON mínimo (suficiente para ler JSON-LD). Retorna Map, List, String, BigDecimal, Boolean ou null. */
public final class Json {
    private final String s;
    private int i;

    private Json(String s) { this.s = s; }

    public static Object parse(String text) {
        Json p = new Json(text);
        p.ws();
        Object v = p.value(0);
        p.ws();
        if (p.i != p.s.length()) throw new IllegalArgumentException("Conteúdo extra após o JSON");
        return v;
    }

    private Object value(int depth) {
        if (depth > 200) throw new IllegalArgumentException("JSON muito profundo");
        if (i >= s.length()) throw new IllegalArgumentException("JSON incompleto");
        char c = s.charAt(i);
        switch (c) {
            case '{': return object(depth);
            case '[': return array(depth);
            case '"': return string();
            case 't': expect("true"); return Boolean.TRUE;
            case 'f': expect("false"); return Boolean.FALSE;
            case 'n': expect("null"); return null;
            default: return number();
        }
    }

    private Map<String, Object> object(int depth) {
        Map<String, Object> m = new LinkedHashMap<>();
        i++; ws();
        if (peek('}')) { i++; return m; }
        while (true) {
            ws();
            if (!peek('"')) throw new IllegalArgumentException("Chave esperada");
            String k = string();
            ws(); eat(':'); ws();
            m.put(k, value(depth + 1));
            ws();
            if (peek(',')) { i++; continue; }
            eat('}');
            return m;
        }
    }

    private List<Object> array(int depth) {
        List<Object> l = new ArrayList<>();
        i++; ws();
        if (peek(']')) { i++; return l; }
        while (true) {
            ws();
            l.add(value(depth + 1));
            ws();
            if (peek(',')) { i++; continue; }
            eat(']');
            return l;
        }
    }

    private String string() {
        StringBuilder sb = new StringBuilder();
        i++; // abre aspas
        while (i < s.length()) {
            char c = s.charAt(i++);
            if (c == '"') return sb.toString();
            if (c == '\\') {
                if (i >= s.length()) break;
                char n = s.charAt(i++);
                switch (n) {
                    case 'n': sb.append('\n'); break;
                    case 't': sb.append('\t'); break;
                    case 'r': sb.append('\r'); break;
                    case 'b': sb.append('\b'); break;
                    case 'f': sb.append('\f'); break;
                    case 'u':
                        if (i + 4 > s.length()) throw new IllegalArgumentException("Escape unicode inválido");
                        sb.append((char) Integer.parseInt(s.substring(i, i + 4), 16));
                        i += 4;
                        break;
                    default: sb.append(n); // \" \\ \/
                }
            } else sb.append(c);
        }
        throw new IllegalArgumentException("String não terminada");
    }

    private BigDecimal number() {
        int start = i;
        while (i < s.length() && "+-0123456789.eE".indexOf(s.charAt(i)) >= 0) i++;
        if (start == i) throw new IllegalArgumentException("Valor inesperado em " + i);
        return new BigDecimal(s.substring(start, i));
    }

    private void expect(String lit) {
        if (!s.startsWith(lit, i)) throw new IllegalArgumentException("Valor inesperado em " + i);
        i += lit.length();
    }

    private boolean peek(char c) { return i < s.length() && s.charAt(i) == c; }

    private void eat(char c) {
        if (!peek(c)) throw new IllegalArgumentException("Esperado '" + c + "' em " + i);
        i++;
    }

    private void ws() {
        while (i < s.length() && Character.isWhitespace(s.charAt(i))) i++;
    }
}
