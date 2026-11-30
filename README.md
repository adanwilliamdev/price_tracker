# 🛒 Price Tracker — Java puro

Versão em **Java puro** (JDK 21, **zero dependências**) do Price Tracker: back-end e front-end escritos em Java.
Rastreia preços de produtos, guarda o histórico, desenha o gráfico e envia alerta por e-mail quando o preço atinge a meta.

## Como rodar

Requisito: **JDK 21+** (só isso; não há Maven, Gradle, banco de dados, Redis ou Node).

```bash
./build.sh                      # compila, roda os testes e gera build/price-tracker.jar   (Windows: build.bat)
java -jar build/price-tracker.jar create-user ana ana@email.com   # pede a senha (mín. 8 caracteres)
java -jar build/price-tracker.jar serve                           # http://127.0.0.1:8000
```

Outros comandos:

```bash
java -jar build/price-tracker.jar scrape-now               # verifica todos os produtos ativos agora
java -jar build/price-tracker.jar scrape-now --product 3   # só o produto 3
```

Configuração em variáveis de ambiente ou `.env` (veja `.env.example`): porta, pasta de dados, intervalo de verificação, SMTP.

## O que virou o quê

| Django / Python | Java puro |
|---|---|
| Django (views, URLs, auth, sessões, CSRF) | `com.sun.net.httpserver` + `App`, `Auth` (PBKDF2, sessões, CSRF, limite de tentativas) |
| Templates Django + `app.js` | `Views` gera o HTML no servidor; **sem JavaScript** (CSP `script-src 'none'`) |
| ORM + SQLite/PostgreSQL | `Store`: arquivos TSV em `data/`, gravação atômica |
| Celery + Beat + Redis | `Monitor`: pool de threads + `ScheduledExecutorService` |
| `requests` + BeautifulSoup | `java.net.http` + `Html`/`Json` (parsers próprios) em `Scraper` |
| `send_mail` | `Mailer` (console ou cliente SMTP próprio com STARTTLS/SSL) |
| `manage.py scrape_now` / `createsuperuser` | comandos `scrape-now` / `create-user` |

Mantidos: ordem de extração (JSON-LD → meta/itemprop → heurística de DOM), `parse_price` pt-BR/en-US, proteção SSRF,
alerta no máximo 1× a cada 24 h, registro de falhas, tema claro/escuro, régua e gráfico de histórico, filtros.

## Diferenças em relação à versão Python

- **Interface sem JavaScript.** Filtros e "Histórico" são links (`/?filtro=hit`, `/?historico=ID`); o gráfico SVG é gerado no servidor
  (dica ao passar o mouse nos pontos via `<title>` nativo); "Remover" abre uma tela de confirmação.
- **Playwright removido** (fallback para páginas que montam o preço com JavaScript). Não existe equivalente no JDK; para tê-lo seria
  preciso adicionar a biblioteca *Playwright for Java*.
- **Painel `/admin` removido.** Usuários são criados pelo comando `create-user`.
- **Sessões em memória:** reiniciar o servidor desloga os usuários.
- **Dados em arquivos TSV** (mais simples, adequado a uso pessoal/pequeno). Não há migração automática do `db.sqlite3` antigo.
- **Melhorias:** redirecionamentos HTTP são revalidados contra SSRF a cada salto, tamanho máximo de resposta (8 MB), limite de
  tentativas de login por IP, cabeçalhos de segurança, senhas com PBKDF2-SHA256.

## Testes

`./build.sh` executa `tracker.AllTests` (34 testes: parser de preço/HTML, SSRF, persistência, alertas, e-mail e o servidor HTTP
de ponta a ponta com login, CSRF e isolamento entre usuários), sem JUnit. Para rodar só os testes: `java -cp out tracker.AllTests`.

## Estrutura

```
src/main/java/tracker/
  Main.java      CLI (serve | create-user | scrape-now)
  App.java       servidor HTTP, rotas, sessões, CSRF
  Views.java     HTML + gráfico SVG (front-end em Java)
  Monitor.java   verificação periódica, histórico, alertas
  Scraper.java   download + extração de preço + proteção SSRF
  Html.java / Json.java   parsers mínimos
  Store.java     persistência TSV        Models.java   entidades
  Auth.java      senhas e sessões        Mailer.java   console/SMTP
  Config.java    .env / ambiente         Fmt.java      formatação pt-BR
src/main/resources/static/app.css
src/test/java/tracker/AllTests.java
```

## Produção

Coloque atrás de um proxy HTTPS (nginx/Caddy), defina `COOKIE_SECURE=true`, mantenha `HOST=127.0.0.1`, configure SMTP real e
faça backup da pasta `data/`. O limite de login usa o IP da conexão (atrás de proxy, ele verá o IP do proxy).
