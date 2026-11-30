package tracker;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

/** Configuração por variáveis de ambiente, com leitura opcional do arquivo ".env". */
public final class Config {
    private final Map<String, String> values = new HashMap<>();

    /** Valores em {@code overrides} têm prioridade sobre ambiente e .env (útil em testes). */
    public Config(Path envFile, Map<String, String> overrides) {
        this(envFile);
        this.overrides.putAll(overrides);
    }

    private final Map<String, String> overrides = new HashMap<>();

    public Config(Path envFile) {
        if (Files.isRegularFile(envFile)) {
            try {
                for (String line : Files.readAllLines(envFile, StandardCharsets.UTF_8)) {
                    String l = line.strip();
                    if (l.isEmpty() || l.startsWith("#") || !l.contains("=")) continue;
                    int eq = l.indexOf('=');
                    String v = l.substring(eq + 1).strip();
                    if (v.length() >= 2 && (v.startsWith("\"") && v.endsWith("\"") || v.startsWith("'") && v.endsWith("'"))) {
                        v = v.substring(1, v.length() - 1);
                    }
                    values.put(l.substring(0, eq).strip(), v);
                }
            } catch (IOException e) {
                System.err.println("Aviso: não foi possível ler " + envFile + ": " + e.getMessage());
            }
        }
    }

    /** Variáveis de ambiente do processo têm prioridade sobre o .env. */
    public String get(String name, String def) {
        String v = overrides.get(name);
        if (v == null) v = System.getenv(name);
        if (v == null) v = values.get(name);
        return v == null ? def : v;
    }

    public int getInt(String name, int def) {
        try {
            return Integer.parseInt(get(name, "").strip());
        } catch (NumberFormatException e) {
            return def;
        }
    }

    public boolean getBool(String name, boolean def) {
        String v = get(name, null);
        if (v == null) return def;
        return Set.of("1", "true", "yes", "on", "sim").contains(v.strip().toLowerCase(Locale.ROOT));
    }

    // Atalhos
    public int port() { return getInt("PORT", 8000); }
    public String host() { return get("HOST", "127.0.0.1"); }
    public Path dataDir() { return Paths.get(get("DATA_DIR", "data")); }
    public int scrapeIntervalHours() { return Math.max(1, getInt("SCRAPE_INTERVAL_HOURS", 2)); }
    public boolean cookieSecure() { return getBool("COOKIE_SECURE", false); }
}
