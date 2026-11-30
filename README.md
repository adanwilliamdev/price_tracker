# 🛒 Price Tracker

Aplicação de monitoramento de preços desenvolvida inteiramente em **Java 21**, sem dependências externas. Permite acompanhar preços de produtos, armazenar históricos de variação, visualizar gráficos e receber alertas por e-mail quando um produto atinge o preço desejado.

## 🚀 Tecnologias

- **Java 21** (JDK)
- **Java HTTP Server** (`com.sun.net.httpserver`)
- **Java HTTP Client** (`java.net.http`)
- **HTML5**
- **CSS3**
- **SVG** para gráficos
- **TSV** para persistência de dados
- **SMTP** para envio de notificações

O projeto utiliza exclusivamente recursos nativos do JDK, sem Maven, Gradle, frameworks ou dependências externas.

## ✨ Funcionalidades

- Monitoramento automático de preços de produtos
- Extração de preços de páginas web
- Histórico de variação de preços
- Gráficos SVG gerados dinamicamente
- Configuração de preço-alvo
- Alertas por e-mail quando o preço desejado é atingido
- Autenticação com armazenamento seguro de senhas
- Sessões de usuário e proteção CSRF
- Isolamento de dados entre usuários
- Limitação de tentativas de login
- Proteção contra SSRF
- Filtros para produtos monitorados
- Interface com tema claro e escuro
- Verificação manual de preços
- Persistência de dados em arquivos
- Interface totalmente renderizada no servidor, sem JavaScript

## ⚙️ Requisitos

- JDK 21 ou superior
- Sistema operacional Windows, Linux ou macOS

Nenhuma outra ferramenta é necessária para compilar ou executar o projeto.

## 📦 Instalação e execução

### 1. Compilar o projeto

Linux e macOS:

```bash
./build.sh
```

Windows:

```bat
build.bat
```

O script compila o código, executa os testes automatizados e gera o arquivo:

```text
build/price-tracker.jar
```

### 2. Criar um usuário

```bash
java -jar build/price-tracker.jar create-user ana ana@email.com
```

A senha será solicitada interativamente, com mínimo de 8 caracteres.

### 3. Iniciar o servidor

```bash
java -jar build/price-tracker.jar serve
```

A aplicação estará disponível em:

```text
http://127.0.0.1:8000
```

## 🖥️ Comandos disponíveis

| Comando | Descrição |
|---|---|
| `serve` | Inicia o servidor HTTP |
| `create-user` | Cria uma nova conta de usuário |
| `scrape-now` | Executa uma verificação imediata de preços |

### Verificar todos os produtos

```bash
java -jar build/price-tracker.jar scrape-now
```

### Verificar um produto específico

```bash
java -jar build/price-tracker.jar scrape-now --product 3
```

## 🔧 Configuração

As configurações podem ser definidas por variáveis de ambiente ou por um arquivo `.env`.

Consulte o arquivo `.env.example` para visualizar todas as opções disponíveis.

Configurações incluem:

- Porta do servidor
- Host de escuta
- Diretório de armazenamento
- Intervalo de monitoramento
- Configurações SMTP
- Segurança de cookies
- Configurações de e-mail

## 🏗️ Arquitetura

O projeto utiliza uma arquitetura modular, organizada por responsabilidades.

| Componente | Responsabilidade |
|---|---|
| `Main` | Interface de linha de comando e inicialização |
| `App` | Servidor HTTP, rotas, autenticação, sessões e CSRF |
| `Views` | Renderização HTML e gráficos SVG |
| `Monitor` | Monitoramento periódico, histórico e alertas |
| `Scraper` | Download de páginas e extração de preços |
| `Html` | Parsing e processamento de HTML |
| `Json` | Parsing de JSON |
| `Store` | Persistência e gerenciamento de dados |
| `Models` | Entidades e estruturas de domínio |
| `Auth` | Autenticação, hash de senhas e sessões |
| `Mailer` | Envio de e-mails via SMTP |
| `Config` | Configurações da aplicação |
| `Fmt` | Formatação de valores e dados |

## 📁 Estrutura do projeto

```text
Price-Tracker/
├── src/
│   ├── main/
│   │   ├── java/
│   │   │   └── tracker/
│   │   │       ├── Main.java
│   │   │       ├── App.java
│   │   │       ├── Views.java
│   │   │       ├── Monitor.java
│   │   │       ├── Scraper.java
│   │   │       ├── Html.java
│   │   │       ├── Json.java
│   │   │       ├── Store.java
│   │   │       ├── Models.java
│   │   │       ├── Auth.java
│   │   │       ├── Mailer.java
│   │   │       ├── Config.java
│   │   │       └── Fmt.java
│   │   └── resources/
│   │       └── static/
│   │           └── app.css
│   └── test/
│       └── java/
│           └── tracker/
│               └── AllTests.java
├── data/
├── build.sh
├── build.bat
├── .env.example
└── README.md
```

## 🔐 Segurança

O projeto implementa mecanismos de segurança para proteger usuários e operações:

- Hash de senhas com PBKDF2-SHA256
- Proteção contra CSRF
- Controle de sessões
- Limitação de tentativas de login por IP
- Proteção contra SSRF
- Revalidação de redirecionamentos HTTP
- Limite de 8 MB para respostas HTTP
- Cabeçalhos de segurança
- Isolamento de dados entre usuários
- Content Security Policy com `script-src 'none'`

## 🧪 Testes

O projeto possui testes automatizados executados sem dependências externas.

A suíte cobre:

- Parsing e formatação de preços
- Extração de dados HTML
- Parsing JSON
- Proteção SSRF
- Persistência de dados
- Monitoramento de preços
- Sistema de alertas
- Envio de e-mails
- Servidor HTTP
- Autenticação e login
- Proteção CSRF
- Isolamento entre usuários

### Executar os testes

```bash
./build.sh
```

O script executa os testes automaticamente durante o processo de build.

Para executar somente os testes:

```bash
java -cp out tracker.AllTests
```

## 📊 Monitoramento de preços

O sistema realiza verificações periódicas dos produtos ativos utilizando um agendador e um pool de threads.

Durante cada verificação, são registrados:

- Preço atual
- Data e hora da coleta
- Histórico de variação
- Status da verificação
- Erros de coleta

Quando o preço atinge a meta configurada, o sistema envia uma notificação por e-mail, respeitando o intervalo mínimo de 24 horas entre alertas para o mesmo produto.

## 📈 Histórico de preços

Cada produto possui um histórico de preços que permite acompanhar sua evolução ao longo do tempo.

Os dados são utilizados para gerar gráficos SVG diretamente no servidor, sem bibliotecas gráficas ou JavaScript no navegador.

## 💾 Persistência

Os dados são armazenados localmente em arquivos TSV, com gravação atômica para reduzir o risco de corrupção durante operações de escrita.

A estrutura de armazenamento contempla:

- Usuários
- Produtos monitorados
- Histórico de preços
- Configurações e dados associados

Para preservar os dados, mantenha backups regulares do diretório `data/`.

## 📧 Notificações

O sistema suporta envio de e-mails através de SMTP, com suporte a TLS e SSL.

Também disponibiliza modo de saída no console para facilitar desenvolvimento, testes e diagnóstico.

## 🌐 Interface

A interface é renderizada inteiramente no servidor utilizando Java.

Características:

- HTML gerado dinamicamente
- CSS responsivo
- Tema claro e escuro
- Gráficos SVG
- Filtros por status
- Histórico de preços
- Formulários tradicionais
- Navegação sem JavaScript

## 🚀 Deploy

Para ambientes de produção:

- Utilize um proxy reverso com HTTPS, como Nginx ou Caddy.
- Configure `COOKIE_SECURE=true`.
- Mantenha o servidor vinculado a `127.0.0.1` quando utilizado atrás de proxy.
- Configure credenciais SMTP reais.
- Faça backups regulares do diretório `data/`.
- Restrinja o acesso aos arquivos de configuração e armazenamento.

## 📄 Licença

Este projeto está distribuído sob a licença definida no repositório.

---

Desenvolvido com **Java 21**, utilizando recursos nativos do JDK e foco em simplicidade, segurança e eficiência.
