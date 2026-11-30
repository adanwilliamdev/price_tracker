package tracker;

import java.math.BigDecimal;
import java.net.URI;
import java.time.Instant;

/** Modelos de dados (equivalentes a Product, PriceHistory, Alert, User do Django). */
public final class Models {
    private Models() {}

    public static final class User {
        public long id;
        public String username;
        public String email;
        public String passwordHash; // pbkdf2$iteracoes$salt$hash
    }

    public static final class Product {
        public long id;
        public long userId;
        public String url;
        public String name = "";
        public String imageUrl = "";
        public BigDecimal targetPrice;
        public boolean active = true;
        public Instant createdAt = Instant.now();
        public Instant lastChecked;
        public String lastError = "";

        public String domain() {
            try {
                String host = URI.create(url).getHost();
                if (host == null) return "";
                return host.startsWith("www.") ? host.substring(4) : host;
            } catch (Exception e) {
                return "";
            }
        }

        public String displayName() {
            if (!name.isBlank()) return name;
            String d = domain();
            return d.isBlank() ? url : d;
        }
    }

    public static final class PriceHistory {
        public long id;
        public long productId;
        public BigDecimal price;
        public Instant capturedAt = Instant.now();
    }

    public static final class Alert {
        public long id;
        public long productId;
        public BigDecimal triggeredPrice;
        public Instant createdAt = Instant.now();
        public boolean sent;
        public Instant sentAt;
    }
}
