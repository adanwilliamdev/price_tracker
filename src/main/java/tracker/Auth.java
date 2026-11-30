package tracker;

import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/** Senhas (PBKDF2) e sessões em memória com token CSRF e mensagens "flash". */
public final class Auth {
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final int ITERATIONS = 210_000;
    static final long SESSION_SECONDS = 14L * 24 * 3600;

    private Auth() {}

    // ------------------------------------------------------------------ senhas
    public static String hashPassword(String password) {
        byte[] salt = new byte[16];
        RANDOM.nextBytes(salt);
        return "pbkdf2$" + ITERATIONS + "$" + Base64.getEncoder().encodeToString(salt) + "$"
                + Base64.getEncoder().encodeToString(pbkdf2(password, salt, ITERATIONS));
    }

    public static boolean verifyPassword(String password, String stored) {
        try {
            String[] p = stored.split("\\$");
            if (p.length != 4 || !p[0].equals("pbkdf2")) return false;
            byte[] expected = Base64.getDecoder().decode(p[3]);
            byte[] actual = pbkdf2(password, Base64.getDecoder().decode(p[2]), Integer.parseInt(p[1]));
            return MessageDigest.isEqual(expected, actual);
        } catch (RuntimeException e) {
            return false;
        }
    }

    private static byte[] pbkdf2(String password, byte[] salt, int iterations) {
        try {
            PBEKeySpec spec = new PBEKeySpec(password.toCharArray(), salt, iterations, 256);
            return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).getEncoded();
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    public static String randomToken() {
        byte[] b = new byte[32];
        RANDOM.nextBytes(b);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(b);
    }

    // ------------------------------------------------------------------ sessões
    public static final class Session {
        public final String id = randomToken();
        public final String csrf = randomToken();
        public volatile long userId;          // 0 = anônimo
        public volatile Instant expires = Instant.now().plusSeconds(SESSION_SECONDS);
        private final List<String[]> flash = Collections.synchronizedList(new ArrayList<>());

        public void flash(String level, String text) { flash.add(new String[]{level, text}); }

        public List<String[]> drainFlash() {
            synchronized (flash) {
                List<String[]> copy = new ArrayList<>(flash);
                flash.clear();
                return copy;
            }
        }
    }

    public static final class Sessions {
        private final Map<String, Session> map = new ConcurrentHashMap<>();

        public Session create() {
            sweep();
            Session s = new Session();
            map.put(s.id, s);
            return s;
        }

        public Session get(String id) {
            if (id == null) return null;
            Session s = map.get(id);
            if (s == null) return null;
            if (s.expires.isBefore(Instant.now())) { map.remove(id); return null; }
            return s;
        }

        public void destroy(String id) { if (id != null) map.remove(id); }

        private void sweep() {
            if (map.size() < 1000) return;
            Instant now = Instant.now();
            map.values().removeIf(s -> s.expires.isBefore(now));
        }
    }

    /** Limitador simples de tentativas de login por chave (IP). */
    public static final class LoginLimiter {
        private static final int MAX = 10;
        private static final long WINDOW_MS = 5 * 60_000L;
        private final Map<String, Deque<Long>> attempts = new ConcurrentHashMap<>();

        public boolean blocked(String key) {
            Deque<Long> d = attempts.get(key);
            if (d == null) return false;
            synchronized (d) {
                long limit = System.currentTimeMillis() - WINDOW_MS;
                while (!d.isEmpty() && d.peekFirst() < limit) d.pollFirst();
                return d.size() >= MAX;
            }
        }

        public void failure(String key) {
            Deque<Long> d = attempts.computeIfAbsent(key, k -> new ArrayDeque<>());
            synchronized (d) { d.addLast(System.currentTimeMillis()); }
        }

        public void reset(String key) { attempts.remove(key); }
    }
}
