package tracker;

import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;
import java.io.*;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.Base64;

/** Envio de e-mail. Modo "console" (padrão) imprime no terminal; modo "smtp" usa um cliente SMTP próprio. */
public interface Mailer {
    void send(String to, String subject, String body) throws IOException;

    static Mailer from(Config c) {
        String backend = c.get("EMAIL_BACKEND", "console").toLowerCase();
        String from = c.get("DEFAULT_FROM_EMAIL", "alertas@seudominio.com");
        if (backend.equals("smtp")) {
            return new Smtp(c.get("EMAIL_HOST", "localhost"), c.getInt("EMAIL_PORT", 587),
                    c.get("EMAIL_HOST_USER", ""), c.get("EMAIL_HOST_PASSWORD", ""),
                    c.getBool("EMAIL_USE_TLS", true), from);
        }
        return (to, subject, body) -> System.out.printf(
                "%n----- E-MAIL (console) -----%nDe: %s%nPara: %s%nAssunto: %s%n%n%s----------------------------%n",
                from, to, subject, body);
    }

    final class Smtp implements Mailer {
        private final String host, user, password, from;
        private final int port;
        private final boolean tls;

        Smtp(String host, int port, String user, String password, boolean tls, String from) {
            this.host = host; this.port = port; this.user = user; this.password = password;
            this.tls = tls; this.from = from;
        }

        @Override
        public void send(String to, String subject, String body) throws IOException {
            if (to.contains("\r") || to.contains("\n") || from.contains("\r") || from.contains("\n")) {
                throw new IOException("Endereço de e-mail inválido.");
            }
            Socket socket = new Socket();
            socket.connect(new InetSocketAddress(host, port), 20_000);
            socket.setSoTimeout(20_000);
            try {
                if (port == 465) socket = ((SSLSocketFactory) SSLSocketFactory.getDefault())
                        .createSocket(socket, host, port, true);
                Session s = new Session(socket);
                s.expect(220);
                s.cmd("EHLO localhost", 250);
                if (tls && port != 465) {
                    s.cmd("STARTTLS", 220);
                    SSLSocket ssl = (SSLSocket) ((SSLSocketFactory) SSLSocketFactory.getDefault())
                            .createSocket(socket, host, port, true);
                    ssl.startHandshake();
                    socket = ssl;
                    s = new Session(socket);
                    s.cmd("EHLO localhost", 250);
                }
                if (!user.isEmpty()) {
                    s.cmd("AUTH LOGIN", 334);
                    s.cmd(b64(user), 334);
                    s.cmd(b64(password), 235);
                }
                s.cmd("MAIL FROM:<" + from + ">", 250);
                s.cmd("RCPT TO:<" + to + ">", 250, 251);
                s.cmd("DATA", 354);
                String msg = "From: " + from + "\r\nTo: " + to + "\r\n"
                        + "Subject: =?UTF-8?B?" + b64(subject.replaceAll("[\\r\\n]", " ")) + "?=\r\n"
                        + "MIME-Version: 1.0\r\nContent-Type: text/plain; charset=UTF-8\r\n"
                        + "Content-Transfer-Encoding: base64\r\n\r\n"
                        + Base64.getMimeEncoder(76, "\r\n".getBytes(StandardCharsets.US_ASCII))
                        .encodeToString(body.getBytes(StandardCharsets.UTF_8))
                        + "\r\n.";
                s.cmd(msg, 250);
                s.cmd("QUIT", 221);
            } finally {
                socket.close();
            }
        }

        private static String b64(String v) {
            return Base64.getEncoder().encodeToString(v.getBytes(StandardCharsets.UTF_8));
        }

        private static final class Session {
            private final BufferedReader in;
            private final Writer out;

            Session(Socket s) throws IOException {
                in = new BufferedReader(new InputStreamReader(s.getInputStream(), StandardCharsets.UTF_8));
                out = new OutputStreamWriter(s.getOutputStream(), StandardCharsets.UTF_8);
            }

            void cmd(String line, int... ok) throws IOException {
                out.write(line + "\r\n");
                out.flush();
                expect(ok);
            }

            void expect(int... ok) throws IOException {
                String line;
                int code;
                do {
                    line = in.readLine();
                    if (line == null || line.length() < 3) throw new IOException("Conexão SMTP encerrada.");
                    code = Integer.parseInt(line.substring(0, 3));
                } while (line.length() > 3 && line.charAt(3) == '-');
                for (int o : ok) if (o == code) return;
                throw new IOException("SMTP respondeu " + line);
            }
        }
    }
}
