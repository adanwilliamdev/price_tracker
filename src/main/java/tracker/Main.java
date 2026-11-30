package tracker;

import tracker.Models.Product;

import java.io.Console;
import java.nio.file.Paths;
import java.util.*;
import java.util.logging.Logger;

/** Ponto de entrada: serve | create-user | scrape-now | help. */
public final class Main {
    public static void main(String[] args) throws Exception {
        String cmd = args.length == 0 ? "serve" : args[0];
        Config config = new Config(Paths.get(".env"));
        switch (cmd) {
            case "serve" -> serve(config);
            case "create-user" -> createUser(config, args);
            case "scrape-now" -> scrapeNow(config, args);
            default -> usage();
        }
    }

    private static void usage() {
        System.out.println("""
                Uso: java -jar price-tracker.jar <comando>

                  serve                                  inicia o servidor web e o agendador (padrão)
                  create-user <usuario> <email> [--password SENHA]
                                                         cria um usuário (a senha é pedida se omitida)
                  scrape-now [--product ID]              verifica os preços agora, sem o servidor
                """);
    }

    private static void serve(Config config) throws Exception {
        Store store = new Store(config.dataDir());
        Monitor monitor = new Monitor(store, new Scraper(), Mailer.from(config));
        monitor.startSchedule(config.scrapeIntervalHours());
        App app = new App(config, store, monitor);
        app.start();
        Runtime.getRuntime().addShutdownHook(new Thread(() -> { app.stop(); monitor.close(); }));
        System.out.println("Rastreador de Preços em http://" + config.host() + ":" + app.port()
                + "  (dados em " + config.dataDir().toAbsolutePath() + ")");
        Thread.currentThread().join();
    }

    private static void createUser(Config config, String[] args) {
        if (args.length < 3) { usage(); System.exit(2); }
        String username = args[1], email = args[2], password = null;
        for (int i = 3; i < args.length - 1; i++) if (args[i].equals("--password")) password = args[i + 1];
        if (password == null) {
            Console c = System.console();
            password = c != null ? new String(c.readPassword("Senha: "))
                    : new Scanner(System.in).nextLine();
        }
        if (password.length() < 8) { System.err.println("A senha precisa ter ao menos 8 caracteres."); System.exit(1); }
        if (!email.contains("@")) { System.err.println("E-mail inválido."); System.exit(1); }
        try {
            new Store(config.dataDir()).createUser(username, email, Auth.hashPassword(password));
            System.out.println("Usuário '" + username + "' criado.");
        } catch (IllegalArgumentException e) {
            System.err.println(e.getMessage());
            System.exit(1);
        }
    }

    private static void scrapeNow(Config config, String[] args) {
        Long onlyArg = null;
        for (int i = 1; i < args.length - 1; i++) if (args[i].equals("--product")) onlyArg = Long.parseLong(args[i + 1]);
        final Long only = onlyArg;
        Store store = new Store(config.dataDir());
        Monitor monitor = new Monitor(store, new Scraper(), Mailer.from(config));
        List<Long> ids = new ArrayList<>(store.activeProductIds());
        if (only != null) ids.removeIf(id -> !id.equals(only));
        if (ids.isEmpty()) { System.out.println("Nenhum produto para verificar."); return; }
        for (long id : ids) {
            Product p = store.findProduct(id).orElseThrow();
            System.out.println("[" + id + "] " + p.displayName() + ": " + monitor.scrapeSingleProduct(id));
        }
        monitor.drain(60);
    }
}
