# Rastreador de Preços

Aplicação Django que monitora o preço de produtos em lojas online, guarda o histórico e envia um e-mail quando o preço chega ao valor que você definiu.

**Stack:** Django 5 · Celery + Redis (agendamento) · BeautifulSoup/requests (scraping) · SQLite ou PostgreSQL · Playwright (opcional).

## Como funciona

```
Você cadastra URL + preço desejado
        │
        ▼
 Celery Beat (a cada 2h) ──► scrape_all_products ──► 1 tarefa por produto
                                                         │
                         extrai preço (JSON-LD → meta → HTML)
                                                         │
                          salva PriceHistory ── preço ≤ desejado? ──► Alert ──► e-mail
```

- Um alerta por produto a cada 24 h (evita spam).
- Se o site falhar ou bloquear, o motivo aparece na tela (`⚠`) e o produto é tentado de novo no próximo ciclo.
- URLs que apontam para rede interna (`localhost`, `10.x`, `169.254.x`…) são recusadas (proteção contra SSRF).

---

## Início rápido (Windows / PowerShell) — sem Redis e sem PostgreSQL

```powershell
cd "C:\PROJETOS - DEV\price_tracker"

python -m venv venv
venv\Scripts\Activate.ps1          # se der erro de política:  Set-ExecutionPolicy -Scope CurrentUser RemoteSigned
pip install -r requirements.txt

copy .env.example .env             # já vem em modo SQLite + tarefas sem Redis

python manage.py migrate
python manage.py createsuperuser   # defina também um e-mail: é para ele que o alerta vai
python manage.py runserver
```

Abra <http://localhost:8000>, entre com o usuário criado e cadastre um produto.
Neste modo (`CELERY_TASK_ALWAYS_EAGER=True`) as tarefas rodam dentro do próprio Django e os e-mails aparecem **no terminal**.

Para verificar os preços sem a interface (ou agendar no *Agendador de Tarefas* do Windows):

```powershell
python manage.py scrape_now                # todos os produtos ativos
python manage.py scrape_now --product 3    # só o produto 3
```

> Linux/macOS: troque a ativação por `source venv/bin/activate` e `copy` por `cp`.

---

## Modo completo: Redis + worker + beat (agendamento automático)

1. **Redis.** No Windows o jeito mais simples é Docker:

   ```powershell
   docker compose up -d redis        # (ou: docker compose up -d   -> sobe Redis e PostgreSQL)
   ```
   Alternativas: WSL (`sudo apt install redis-server && redis-server`) ou Memurai.

2. No `.env`, defina `CELERY_TASK_ALWAYS_EAGER=False`.

3. Abra **3 terminais** (cada um com a venv ativada):

   ```powershell
   # T1 – web
   python manage.py runserver

   # T2 – worker  (no Windows use --pool=solo; o padrão "prefork" não funciona bem)
   celery -A price_tracker worker --loglevel=info --pool=solo

   # T3 – agendador
   celery -A price_tracker beat --loglevel=info
   ```
   Em Linux/macOS pode omitir `--pool=solo`.

Teste rápido da fila: cadastre um produto e clique em **Verificar agora**; o worker (T2) deve logar a tarefa.

## PostgreSQL (opcional)

```powershell
docker compose up -d db
pip install -r requirements-postgres.txt
```
No `.env`: `DB_ENGINE=postgres` (e ajuste `DB_*` se necessário). Depois `python manage.py migrate`.

## E-mail

Por padrão o e-mail é impresso no terminal. Para enviar de verdade, configure o SMTP no `.env` (veja `.env.example`; no Gmail use uma *senha de app*). O usuário precisa ter e-mail cadastrado (admin → Usuários).

## Sites que carregam o preço com JavaScript

Se aparecer `Preço não encontrado na página`, o site provavelmente monta o preço via JS:

```powershell
pip install -r requirements-playwright.txt
playwright install chromium
```
e defina `PLAYWRIGHT_ENABLED=True` no `.env`. O navegador só é usado quando o método rápido falha.
Observação: alguns sites (Amazon, Mercado Livre etc.) bloqueiam robôs (`HTTP 403/429`); respeite os termos de uso de cada loja e evite intervalos muito curtos.

## Interface

Telas em Django templates (sem build, sem Node, sem CDN; funciona offline):

- **Login** com painel de apresentação.
- **Seus produtos:** formulário de cadastro, filtros (Todos / No preço / Com problema / Pausados) e uma linha por produto com:
  - etiqueta de preço (amarela; fica **verde** quando atinge o preço desejado);
  - régua mostrando a distância entre o preço atual (círculo) e o desejado (traço);
  - menor preço já visto, aviso de erro da última verificação e ações (Histórico, Verificar agora, Pausar/Retomar, Remover).
- **Histórico:** gráfico em SVG com linha do preço desejado e tooltip (mouse ou toque).
- Tema claro/escuro automático, layout responsivo e navegação por teclado.

Arquivos: `templates/base.html`, `templates/tracker/product_list.html`, `templates/registration/login.html`, `tracker/static/tracker/app.css` e `app.js`.
Para trocar as cores, edite as variáveis no início de `app.css` (`--tag`, `--hit`, `--ink`...).

## Estrutura

```
price_tracker/
├── manage.py
├── price_tracker/          # projeto (settings, celery, urls)
├── tracker/
│   ├── models.py           # Product, PriceHistory, Alert
│   ├── scrapers.py         # extração de preço (JSON-LD/meta/HTML) + Playwright opcional
│   ├── tasks.py            # scrape_all_products, scrape_single_product, send_alert_email
│   ├── views.py / urls.py  # lista, cadastro, remoção, "verificar agora", histórico (JSON)
│   ├── admin.py
│   ├── static/tracker/     # app.css + app.js (interface)
│   ├── management/commands/scrape_now.py
│   └── tests/
├── templates/
├── .env.example · docker-compose.yml · requirements*.txt
```

## Testes

```powershell
python manage.py test
```

## Produção (checklist)

- `DJANGO_DEBUG=False`, `DJANGO_SECRET_KEY` forte, `DJANGO_ALLOWED_HOSTS` com seu domínio.
- `CELERY_TASK_ALWAYS_EAGER=False` + Redis + worker + beat como serviços.
- PostgreSQL, SMTP real, servidor WSGI (gunicorn/waitress) e `collectstatic`.

## Solução de problemas

| Sintoma | Causa / solução |
|---|---|
| `source : O termo 'source' não é reconhecido` | Isso é Linux. No PowerShell: `venv\Scripts\Activate.ps1` |
| `createdb`/`redis-server` não reconhecido | Não estão instalados. Use o modo rápido (SQLite + eager) ou `docker compose up -d` |
| `connection to server at "localhost" ... port 5432 failed` | PostgreSQL desligado. Use `DB_ENGINE=sqlite` ou suba o Postgres |
| `Cannot connect to redis://localhost:6379` | Redis desligado. Suba o Redis ou use `CELERY_TASK_ALWAYS_EAGER=True` |
| Worker abre dezenas de processos / tarefas travam no Windows | Use `--pool=solo` |
| Preço lido errado | Abra um issue/ajuste `scrapers.py`; o parser aceita `1.299,90`, `1,299.90`, `199.90` |
