# 🛒 Price Tracker

**Rastreamento automatizado de preços, histórico de valores e alertas personalizados por e-mail.**

O **Price Tracker** é uma aplicação web desenvolvida com Django para monitorar preços de produtos em lojas online. O usuário cadastra a URL de um produto, define o preço desejado e acompanha as variações de valor ao longo do tempo, recebendo notificações quando o preço atinge sua meta.

O projeto combina desenvolvimento backend com Python, processamento assíncrono, web scraping, persistência de dados e automação de tarefas.

## ✨ Funcionalidades

- **Monitoramento automático:** verificação periódica dos preços a cada duas horas.
- **Metas personalizadas:** definição do preço desejado para cada produto.
- **Histórico de preços:** armazenamento das variações de valores e visualização em gráfico.
- **Alertas por e-mail:** notificações quando o preço atual fica igual ou abaixo da meta definida.
- **Controle de notificações:** limite de um alerta por produto a cada 24 horas.
- **Web scraping resiliente:** extração de preços por JSON-LD, metadados HTML e conteúdo da página.
- **Suporte a JavaScript:** integração opcional com Playwright para páginas que exigem renderização no navegador.
- **Gerenciamento de produtos:** cadastro, consulta, pausa, retomada e remoção.
- **Diagnóstico de falhas:** registro de erros para facilitar a identificação de problemas durante as verificações.
- **Execução flexível:** modo local sem Redis ou execução assíncrona com Celery e Redis.
- **Interface responsiva:** tema claro/escuro automático, navegação por teclado e gráfico SVG interativo.
- **Proteção contra SSRF:** bloqueio de URLs que apontam para endereços locais ou redes internas.

## 🧰 Tecnologias utilizadas

| Tecnologia | Aplicação |
|---|---|
| Python | Linguagem principal |
| Django 5 | Framework web, autenticação e ORM |
| Celery | Processamento assíncrono de tarefas |
| Celery Beat | Agendamento periódico |
| Redis | Broker de mensagens para o Celery |
| BeautifulSoup | Análise e extração de conteúdo HTML |
| Requests | Requisições HTTP |
| Playwright | Renderização opcional de páginas com JavaScript |
| SQLite | Banco de dados para desenvolvimento local |
| PostgreSQL | Banco de dados opcional para ambientes mais robustos |
| HTML, CSS e JavaScript | Interface web |
| SVG | Gráfico de histórico de preços |

## ⚙️ Como funciona

O fluxo de monitoramento conecta o cadastro de produtos à extração de preços, ao histórico e ao sistema de notificações.

```mermaid
flowchart TD
    A[Cadastro do produto e preço desejado] --> B[Celery Beat]
    B --> C[Agendamento a cada 2 horas]
    C --> D[Celery Worker]
    D --> E[Requisição HTTP]
    E --> F[Extração do preço]
    F --> G{Preço encontrado?}
    G -- Não --> H[Registro da falha]
    G -- Sim --> I[Salvamento no histórico]
    I --> J{Preço atual <= meta?}
    J -- Não --> K[Aguardar próxima verificação]
    J -- Sim --> L{Alerta permitido?}
    L -- Sim --> M[Envio de e-mail]
    L -- Não --> K
    M --> K
```

### Etapas do processamento

1. O usuário cadastra um produto com sua URL e o preço desejado.
2. O Celery Beat agenda a rotina de monitoramento.
3. O worker executa uma tarefa para cada produto ativo.
4. O scraper tenta extrair o preço usando dados estruturados, metadados ou HTML.
5. Quando necessário, o Playwright pode renderizar a página para localizar o preço.
6. O preço encontrado é registrado no histórico.
7. Se o valor atingir a meta e respeitar o intervalo de notificações, um alerta por e-mail é enviado.
8. Em caso de falha, o erro é registrado e o produto pode ser verificado novamente no próximo ciclo.

## 🖥️ Interface

A aplicação utiliza templates nativos do Django, sem necessidade de Node.js, processo de build ou CDN.

### Principais telas

- **Login:** autenticação de usuários e apresentação da aplicação.
- **Lista de produtos:** acompanhamento dos preços, metas, menores valores registrados e erros recentes.
- **Histórico:** gráfico SVG com a evolução dos preços e uma referência visual para a meta desejada.
- **Ações de gerenciamento:** consulta do histórico, verificação manual, pausa, retomada e remoção de produtos.

### Indicadores visuais

- Etiqueta de preço com destaque visual quando a meta é atingida.
- Régua comparativa entre o preço atual e o preço desejado.
- Filtros para produtos monitorados, metas atingidas, falhas e itens pausados.
- Layout adaptável a diferentes tamanhos de tela.
- Suporte a temas claro e escuro, conforme a configuração do sistema.

## 🚀 Instalação e execução

### Pré-requisitos

- Python 3.10 ou superior, compatível com as dependências instaladas.
- Git, caso o projeto seja clonado do repositório.
- Docker Desktop apenas para os serviços opcionais em contêineres.

### 1. Clone o repositório

```bash
git clone https://github.com/adanwilliamdev/price_tracker.git
cd price_tracker
```

Substitua `<URL_DO_REPOSITORIO>` pela URL real do seu repositório GitHub.

### 2. Crie e ative o ambiente virtual

No Windows, utilizando PowerShell:

```powershell
python -m venv venv
venv\Scripts\Activate.ps1
```

Se a política de execução impedir a ativação, execute:

```powershell
Set-ExecutionPolicy -Scope CurrentUser RemoteSigned
```

No Linux ou macOS:

```bash
python -m venv venv
source venv/bin/activate
```

### 3. Instale as dependências

```bash
pip install -r requirements.txt
```

### 4. Configure as variáveis de ambiente

Crie o arquivo `.env` a partir do modelo disponibilizado:

```powershell
copy .env.example .env
```

O arquivo de exemplo já está preparado para o modo local com SQLite e execução imediata das tarefas, conforme a configuração descrita no projeto.

Não publique credenciais, chaves secretas ou senhas SMTP no repositório.

### 5. Execute as migrações

```bash
python manage.py migrate
```

### 6. Crie um usuário administrador

```bash
python manage.py createsuperuser
```

Informe um endereço de e-mail válido para receber as notificações.

### 7. Inicie a aplicação

```bash
python manage.py runserver
```

Acesse:

**http://localhost:8000**

Entre com as credenciais criadas e cadastre seu primeiro produto.

## 🔄 Execução sem Redis

O projeto pode ser executado localmente sem instalar Redis ou PostgreSQL. Com `CELERY_TASK_ALWAYS_EAGER=True`, as tarefas do Celery são executadas imediatamente no processo Django, conforme a configuração da aplicação.

Para verificar todos os produtos ativos:

```powershell
python manage.py scrape_now
```

Para verificar apenas um produto:

```powershell
python manage.py scrape_now --product 3
```

Substitua `3` pelo identificador do produto desejado.

Essa abordagem também permite executar verificações manualmente ou configurar a rotina no Agendador de Tarefas do Windows.

## ⚡ Execução com Celery e Redis

Para habilitar o processamento assíncrono e o agendamento automático, utilize os serviços do Docker Compose.

### 1. Inicie o Redis

```powershell
docker compose up -d redis
```

Para iniciar também o PostgreSQL, caso esteja configurado no arquivo Compose:

```powershell
docker compose up -d
```

### 2. Atualize a configuração

No arquivo `.env`, defina:

```env
CELERY_TASK_ALWAYS_EAGER=False
```

Verifique também se a URL de conexão do Redis corresponde ao ambiente em execução.

### 3. Inicie os serviços

Abra três terminais, ativando o ambiente virtual em cada um.

**Terminal 1: aplicação web**

```powershell
python manage.py runserver
```

**Terminal 2: worker do Celery**

```powershell
celery -A price_tracker worker --loglevel=info --pool=solo
```

O parâmetro `--pool=solo` é utilizado para compatibilidade com a execução do worker no Windows.

**Terminal 3: agendador**

```powershell
celery -A price_tracker beat --loglevel=info
```

Com os serviços ativos, cadastre um produto e utilize a ação **Verificar agora** para conferir o processamento das tarefas.

## 🗄️ Configuração do PostgreSQL

O SQLite é suficiente para começar a utilizar a aplicação localmente. Para executar com PostgreSQL:

```powershell
docker compose up -d db
pip install -r requirements-postgres.txt
```

Configure o arquivo `.env`:

```env
DB_ENGINE=postgres
```

Ajuste também as variáveis `DB_*` conforme a configuração do banco e execute:

```powershell
python manage.py migrate
```

## 📧 Configuração de e-mail

Por padrão, a aplicação pode utilizar o backend de e-mail de desenvolvimento do Django, que imprime as mensagens no terminal.

Para enviar notificações reais, configure as variáveis SMTP disponibilizadas em `.env.example`.

No Gmail, utilize uma senha de aplicativo quando exigida pela configuração da conta. O usuário da aplicação também precisa ter um endereço de e-mail cadastrado.

## 🌐 Produtos com preços carregados por JavaScript

Algumas lojas montam os preços dinamicamente no navegador. Quando o scraper convencional não encontra o valor, o projeto permite habilitar o Playwright.

Instale as dependências opcionais:

```powershell
pip install -r requirements-playwright.txt
playwright install chromium
```

No `.env`, configure:

```env
PLAYWRIGHT_ENABLED=True
```

O navegador será utilizado quando o método convencional de extração falhar, conforme a implementação do scraper.

**Observação:** algumas lojas, como Amazon e Mercado Livre, podem bloquear requisições automatizadas ou exigir mecanismos específicos de acesso. Respeite os termos de uso e as políticas de cada site.

## 🔐 Segurança e confiabilidade

O projeto contempla mecanismos para reduzir problemas comuns em aplicações de monitoramento automatizado:

- **Proteção contra SSRF:** rejeição de URLs que apontam para endereços locais ou redes internas, incluindo faixas privadas e endereços de link-local.
- **Tratamento de falhas:** registro de erros durante as tentativas de extração de preços.
- **Controle de notificações:** intervalo mínimo de 24 horas entre alertas do mesmo produto.
- **Reprocessamento:** produtos com falhas podem ser tentados novamente nos ciclos seguintes.
- **Configuração por ambiente:** separação das configurações locais e das credenciais utilizadas na execução.

Essas medidas não substituem uma revisão de segurança completa. Em produção, também é importante validar redirecionamentos, endereços IP resolvidos, limites de requisição e as permissões de rede do processo de scraping.

## 📁 Estrutura do projeto

```text
price_tracker/
├── manage.py
├── price_tracker/
│   ├── settings.py
│   ├── urls.py
│   └── celery.py
├── tracker/
│   ├── models.py
│   ├── scrapers.py
│   ├── tasks.py
│   ├── views.py
│   ├── urls.py
│   ├── admin.py
│   ├── management/
│   │   └── commands/
│   │       └── scrape_now.py
│   ├── tests/
│   └── static/
│       └── tracker/
│           ├── app.css
│           └── app.js
├── templates/
│   ├── base.html
│   ├── tracker/
│   │   └── product_list.html
│   └── registration/
│       └── login.html
├── .env.example
├── docker-compose.yml
├── requirements.txt
├── requirements-postgres.txt
└── requirements-playwright.txt
```

*Estrutura resumida dos principais arquivos; a organização exata pode variar conforme a versão do repositório.*

### Responsabilidades principais

| Arquivo | Responsabilidade |
|---|---|
| `models.py` | Modelos `Product`, `PriceHistory` e `Alert` |
| `scrapers.py` | Extração e interpretação dos preços |
| `tasks.py` | Tarefas de monitoramento e envio de alertas |
| `views.py` | Cadastro, listagem, ações e histórico |
| `celery.py` | Configuração da aplicação Celery |
| `scrape_now.py` | Comando de verificação manual |
| `app.css` | Estilos e temas da interface |
| `app.js` | Interações da interface |

## 🧪 Testes

Execute a suíte de testes do Django:

```powershell
python manage.py test
```

A execução permite verificar os testes disponíveis no projeto. A cobertura efetiva depende dos casos implementados no diretório `tracker/tests/`.

## 🛠️ Solução de problemas

| Problema | Possível solução |
|---|---|
| `source` não é reconhecido | Utilize `venv\Scripts\Activate.ps1` no PowerShell. |
| `createdb` ou `redis-server` não é reconhecido | Utilize o modo local ou inicie os serviços necessários pelo Docker. |
| Erro de conexão na porta `5432` | Confira se o PostgreSQL está ativo e se as variáveis `DB_*` estão corretas. |
| `Cannot connect to redis://localhost:6379` | Inicie o Redis ou habilite `CELERY_TASK_ALWAYS_EAGER=True` para o modo local. |
| Worker com problemas no Windows | Execute o worker com `--pool=solo`. |
| `Preço não encontrado na página` | Verifique o HTML da loja e considere habilitar o Playwright. |
| HTTP `403` ou `429` | A loja pode estar bloqueando requisições automatizadas ou limitando o acesso. |
| Preço interpretado incorretamente | Revise as regras de extração e formatação em `scrapers.py`. |

## 🚀 Preparação para produção

Antes de disponibilizar a aplicação publicamente:

- [ ] Definir `DJANGO_DEBUG=False`.
- [ ] Configurar uma `DJANGO_SECRET_KEY` forte e privada.
- [ ] Restringir `DJANGO_ALLOWED_HOSTS` aos domínios autorizados.
- [ ] Configurar Redis, Celery Worker e Celery Beat como serviços independentes.
- [ ] Utilizar PostgreSQL quando apropriado para o ambiente.
- [ ] Configurar um servidor de aplicação, como Gunicorn em ambientes compatíveis.
- [ ] Configurar SMTP real e validar o envio de notificações.
- [ ] Executar `collectstatic` e configurar a entrega dos arquivos estáticos.
- [ ] Revisar proteção contra SSRF, redirecionamentos, DNS rebinding e acesso a redes internas.
- [ ] Configurar logs, monitoramento e tratamento de falhas.
- [ ] Validar os termos de uso dos sites monitorados.

## 🎯 Objetivo do projeto

O Price Tracker demonstra a aplicação prática de conceitos importantes do desenvolvimento backend com Python, incluindo:

- Desenvolvimento de aplicações web com Django.
- Modelagem de dados e persistência com ORM.
- Processamento assíncrono e agendamento de tarefas.
- Integração com serviços de mensageria.
- Extração e tratamento de dados de páginas web.
- Integração com serviços de e-mail.
- Segurança na validação de URLs.
- Desenvolvimento de interfaces responsivas.
- Testes automatizados e configuração de ambientes.

O projeto foi concebido para explorar problemas reais de automação e monitoramento, mantendo uma configuração local simples e oferecendo opções para uma execução mais completa.

---

**Desenvolvido com Python e Django.**
