package tracker;

import java.util.*;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Parser HTML tolerante e mínimo (substitui o BeautifulSoup): árvore de elementos + texto. */
public final class Html {
    public static final class Node {
        public final String tag;                      // null para nós de texto
        public final Map<String, String> attrs = new LinkedHashMap<>();
        public final List<Node> children = new ArrayList<>();
        public final String text;                     // só para nós de texto
        public Node parent;

        Node(String tag, String text) { this.tag = tag; this.text = text; }

        public String attr(String name) { return attrs.get(name); }

        /** Equivalente a get_text(' ', strip=True). */
        public String text() {
            List<String> parts = new ArrayList<>();
            collect(this, parts);
            return String.join(" ", parts);
        }

        private static void collect(Node n, List<String> out) {
            if (n.tag == null) {
                String t = n.text.strip();
                if (!t.isEmpty()) out.add(t);
                return;
            }
            for (Node c : n.children) collect(c, out);
        }

        public List<String> classes() {
            String c = attrs.get("class");
            return c == null || c.isBlank() ? List.of() : Arrays.asList(c.trim().split("\\s+"));
        }
    }

    private static final Set<String> VOID = Set.of("area", "base", "br", "col", "embed", "hr", "img", "input",
            "link", "meta", "param", "source", "track", "wbr");
    private static final Set<String> RAW = Set.of("script", "style");
    private static final Pattern ATTR = Pattern.compile(
            "([^\\s=/>\"']+)(?:\\s*=\\s*(?:\"([^\"]*)\"|'([^']*)'|([^\\s>]+)))?", Pattern.DOTALL);

    private final Node root = new Node("#root", null);
    private final List<Node> all = new ArrayList<>();

    private Html() {}

    public static Html parse(String html) {
        Html doc = new Html();
        doc.build(html == null ? "" : html);
        return doc;
    }

    public List<Node> find(Predicate<Node> p) {
        List<Node> r = new ArrayList<>();
        for (Node n : all) if (p.test(n)) r.add(n);
        return r;
    }

    public List<Node> findByTag(String... tags) {
        Set<String> set = Set.of(tags);
        return find(n -> set.contains(n.tag));
    }

    public Node first(Predicate<Node> p) {
        for (Node n : all) if (p.test(n)) return n;
        return null;
    }

    // ------------------------------------------------------------------ construção
    private void build(String s) {
        Node cur = root;
        int i = 0, n = s.length();
        while (i < n) {
            int lt = s.indexOf('<', i);
            if (lt < 0) { addText(cur, s.substring(i)); break; }
            if (lt > i) addText(cur, s.substring(i, lt));
            if (s.startsWith("<!--", lt)) {
                int end = s.indexOf("-->", lt + 4);
                i = end < 0 ? n : end + 3;
                continue;
            }
            if (lt + 1 < n && (s.charAt(lt + 1) == '!' || s.charAt(lt + 1) == '?')) {
                int end = s.indexOf('>', lt);
                i = end < 0 ? n : end + 1;
                continue;
            }
            if (lt + 1 < n && s.charAt(lt + 1) == '/') {
                int end = s.indexOf('>', lt);
                if (end < 0) break;
                String name = s.substring(lt + 2, end).trim().toLowerCase(Locale.ROOT);
                for (Node p = cur; p != root && p != null; p = p.parent) {
                    if (p.tag.equals(name)) { cur = p.parent; break; }
                }
                i = end + 1;
                continue;
            }
            // tag de abertura
            int end = tagEnd(s, lt + 1);
            if (end < 0) { addText(cur, s.substring(lt)); break; }
            String inner = s.substring(lt + 1, end);
            boolean selfClose = inner.endsWith("/");
            if (selfClose) inner = inner.substring(0, inner.length() - 1);
            int sp = 0;
            while (sp < inner.length() && !Character.isWhitespace(inner.charAt(sp))) sp++;
            String name = inner.substring(0, sp).toLowerCase(Locale.ROOT);
            if (name.isEmpty() || !Character.isLetter(name.charAt(0))) {
                addText(cur, s.substring(lt, end + 1));
                i = end + 1;
                continue;
            }
            Node el = new Node(name, null);
            Matcher m = ATTR.matcher(inner.substring(sp));
            while (m.find()) {
                String v = m.group(2) != null ? m.group(2) : m.group(3) != null ? m.group(3) : m.group(4);
                el.attrs.putIfAbsent(m.group(1).toLowerCase(Locale.ROOT), v == null ? "" : decode(v));
            }
            el.parent = cur;
            cur.children.add(el);
            all.add(el);
            i = end + 1;
            if (RAW.contains(name) && !selfClose) {
                int close = indexOfIgnoreCase(s, "</" + name, i);
                String body = close < 0 ? s.substring(i) : s.substring(i, close);
                if (!body.isEmpty()) {
                    Node t = new Node(null, body);
                    t.parent = el;
                    el.children.add(t);
                }
                if (close < 0) { i = n; } else {
                    int gt = s.indexOf('>', close);
                    i = gt < 0 ? n : gt + 1;
                }
            } else if (!selfClose && !VOID.contains(name)) {
                cur = el;
            }
        }
    }

    private static int tagEnd(String s, int from) {
        char quote = 0;
        for (int i = from; i < s.length(); i++) {
            char c = s.charAt(i);
            if (quote != 0) { if (c == quote) quote = 0; }
            else if (c == '"' || c == '\'') quote = c;
            else if (c == '>') return i;
        }
        return -1;
    }

    private static int indexOfIgnoreCase(String s, String needle, int from) {
        return s.toLowerCase(Locale.ROOT).indexOf(needle, from);
    }

    private void addText(Node parent, String raw) {
        if (raw.isEmpty()) return;
        Node t = new Node(null, decode(raw));
        t.parent = parent;
        parent.children.add(t);
    }

    // ------------------------------------------------------------------ entidades
    private static final Map<String, String> ENT = Map.of("amp", "&", "lt", "<", "gt", ">", "quot", "\"",
            "apos", "'", "nbsp", "\u00a0");
    private static final Pattern ENTITY = Pattern.compile("&(#x?[0-9a-fA-F]+|[a-zA-Z]+);");

    public static String decode(String s) {
        if (s.indexOf('&') < 0) return s;
        Matcher m = ENTITY.matcher(s);
        StringBuilder sb = new StringBuilder();
        while (m.find()) {
            String g = m.group(1), rep = null;
            try {
                if (g.startsWith("#x") || g.startsWith("#X")) rep = new String(Character.toChars(Integer.parseInt(g.substring(2), 16)));
                else if (g.startsWith("#")) rep = new String(Character.toChars(Integer.parseInt(g.substring(1))));
                else rep = ENT.get(g);
            } catch (RuntimeException ignored) { /* mantém o texto original */ }
            m.appendReplacement(sb, Matcher.quoteReplacement(rep != null ? rep : m.group()));
        }
        m.appendTail(sb);
        return sb.toString();
    }
}
