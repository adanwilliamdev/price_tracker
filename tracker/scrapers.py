"""Extração de preço de páginas de produto.

Ordem de tentativa (da mais confiável para a menos):
  1. JSON-LD (schema.org/Product)  -> preço, nome e imagem
  2. <meta> / itemprop (og:price:amount, product:price:amount, itemprop="price")
  3. Elementos HTML com "price" na classe/id (heurística)

Este módulo não depende do Django para poder ser testado isoladamente.
"""
import ipaddress
import json
import logging
import re
import socket
from dataclasses import dataclass
from decimal import Decimal, InvalidOperation
from urllib.parse import urlsplit

import requests
from bs4 import BeautifulSoup
from requests.adapters import HTTPAdapter
from urllib3.util.retry import Retry

logger = logging.getLogger(__name__)

HEADERS = {
    'User-Agent': (
        'Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 '
        '(KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36'
    ),
    'Accept': 'text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8',
    'Accept-Language': 'pt-BR,pt;q=0.9,en;q=0.5',
}
MAX_PRICE = Decimal('99999999.99')  # cabe em DecimalField(max_digits=10, decimal_places=2)
_EXCLUDE_CLASS = re.compile(
    r'old|original|was|before|from|install|parcel|unit|ship|frete|discount|desconto|strike|riscad|list-price',
    re.I,
)


@dataclass
class ScrapeResult:
    price: Decimal | None = None
    title: str = ''
    image_url: str = ''
    error: str = ''

    @property
    def ok(self):
        return self.price is not None


# --------------------------------------------------------------------------
# Preço
# --------------------------------------------------------------------------
def parse_price(raw):
    """Converte texto/número em Decimal. Aceita '1.299,90', '1,299.90', '199.90', 'R$ 199'."""
    if raw is None or isinstance(raw, bool):
        return None
    if isinstance(raw, (int, float, Decimal)):
        text = str(raw)
    else:
        text = re.sub(r'[^\d,.]', '', str(raw)).strip('.,')
    if not text:
        return None

    if ',' in text and '.' in text:
        if text.rfind(',') > text.rfind('.'):      # 1.299,90
            text = text.replace('.', '').replace(',', '.')
        else:                                      # 1,299.90
            text = text.replace(',', '')
    elif ',' in text:
        head, _, tail = text.rpartition(',')
        if len(tail) == 3 and head:                # 1,299  (milhar)
            text = text.replace(',', '')
        else:                                      # 199,90
            text = head.replace(',', '') + '.' + tail
    elif '.' in text:
        head, _, tail = text.rpartition('.')
        if len(tail) == 3 and head:                # 1.299  (milhar pt-BR)
            text = text.replace('.', '')
        else:                                      # 199.90
            text = head.replace('.', '') + '.' + tail

    try:
        value = Decimal(text).quantize(Decimal('0.01'))
    except (InvalidOperation, ValueError):
        return None
    return value if 0 < value <= MAX_PRICE else None


def _price_from_text(text):
    match = re.search(r'R\$\s*([\d.,]+)', text or '')
    if match:
        return parse_price(match.group(1))
    if re.fullmatch(r'[\s\d.,]+', text or ''):
        return parse_price(text)
    return None


# --------------------------------------------------------------------------
# Parsing do HTML
# --------------------------------------------------------------------------
def _walk(node):
    if isinstance(node, list):
        for item in node:
            yield from _walk(item)
    elif isinstance(node, dict):
        yield node
        for value in node.values():
            if isinstance(value, (dict, list)):
                yield from _walk(value)


def _is_product(node):
    kind = node.get('@type')
    kinds = kind if isinstance(kind, list) else [kind]
    return 'Product' in kinds


def _first_str(value):
    if isinstance(value, list):
        value = value[0] if value else ''
    if isinstance(value, dict):
        value = value.get('url', '')
    return value if isinstance(value, str) else ''


def _offer_prices(offers):
    prices = []
    for offer in _walk(offers):
        for key in ('lowPrice', 'price'):
            if key in offer:
                price = parse_price(offer[key])
                if price:
                    prices.append(price)
                    break
        spec = offer.get('priceSpecification')
        if isinstance(spec, dict) and parse_price(spec.get('price')):
            prices.append(parse_price(spec['price']))
    return prices


def _from_jsonld(soup):
    for tag in soup.find_all('script', type='application/ld+json'):
        try:
            data = json.loads(tag.string or tag.get_text() or '')
        except ValueError:
            continue
        for node in _walk(data):
            if _is_product(node):
                prices = _offer_prices(node.get('offers'))
                if prices:
                    return min(prices), _first_str(node.get('name')), _first_str(node.get('image'))
    return None, '', ''


def _from_meta(soup):
    wanted = {'product:price:amount', 'og:price:amount', 'product:sale_price:amount'}
    for meta in soup.find_all('meta'):
        key = (meta.get('property') or meta.get('name') or meta.get('itemprop') or '').lower()
        if key in wanted or key == 'price':
            price = parse_price(meta.get('content'))
            if price:
                return price
    for el in soup.find_all(attrs={'itemprop': 'price'}):
        price = parse_price(el.get('content')) or _price_from_text(el.get_text(' ', strip=True))
        if price:
            return price
    return None


def _from_dom(soup):
    pattern = re.compile('price|preco|preço', re.I)
    checked = 0
    for el in soup.find_all(['span', 'div', 'p', 'strong', 'ins'], class_=pattern):
        classes = ' '.join(el.get('class', []))
        if _EXCLUDE_CLASS.search(classes):
            continue
        price = _price_from_text(el.get_text(' ', strip=True))
        if price:
            return price
        checked += 1
        if checked >= 40:
            break
    for el in soup.find_all(['span', 'div', 'p'], id=pattern):
        price = _price_from_text(el.get_text(' ', strip=True))
        if price:
            return price
    return None


def _meta_content(soup, *keys):
    for key in keys:
        tag = soup.find('meta', attrs={'property': key}) or soup.find('meta', attrs={'name': key})
        if tag and tag.get('content'):
            return tag['content'].strip()
    return ''


def parse_html(html):
    """Extrai preço/título/imagem de um HTML já baixado."""
    soup = BeautifulSoup(html, 'html.parser')
    price, ld_name, ld_image = _from_jsonld(soup)
    if price is None:
        price = _from_meta(soup)
    if price is None:
        price = _from_dom(soup)

    title = _meta_content(soup, 'og:title', 'twitter:title') or ld_name
    if not title and soup.title and soup.title.string:
        title = soup.title.string
    image = _meta_content(soup, 'og:image', 'twitter:image') or ld_image

    result = ScrapeResult(price=price, title=' '.join(title.split())[:255], image_url=image[:1000])
    if price is None:
        result.error = 'Preço não encontrado na página.'
    return result


# --------------------------------------------------------------------------
# Rede
# --------------------------------------------------------------------------
def validate_public_url(url):
    """Retorna None se a URL é http(s) pública; senão, a mensagem de erro.

    Evita SSRF (o servidor buscar localhost, rede interna, metadados de cloud...).
    """
    try:
        parts = urlsplit(url)
        port = parts.port
    except ValueError:
        return 'URL inválida.'
    if parts.scheme not in ('http', 'https') or not parts.hostname:
        return 'Informe uma URL http(s) válida.'
    try:
        infos = socket.getaddrinfo(parts.hostname, port or (443 if parts.scheme == 'https' else 80),
                                   proto=socket.IPPROTO_TCP)
    except socket.gaierror:
        return 'Não foi possível resolver o domínio da URL.'
    for info in infos:
        ip = ipaddress.ip_address(info[4][0].split('%')[0])
        if not ip.is_global:
            return 'A URL aponta para um endereço de rede interno.'
    return None


def _session():
    session = requests.Session()
    retry = Retry(total=2, backoff_factor=1, status_forcelist=(429, 500, 502, 503, 504),
                  allowed_methods=('GET',))
    session.mount('http://', HTTPAdapter(max_retries=retry))
    session.mount('https://', HTTPAdapter(max_retries=retry))
    session.headers.update(HEADERS)
    return session


def fetch_html(url, timeout=15):
    """Baixa o HTML. Retorna (html, erro)."""
    try:
        resp = _session().get(url, timeout=timeout)
    except requests.RequestException as exc:
        return '', f'Falha de rede: {exc.__class__.__name__}'
    if resp.status_code >= 400:
        hint = ' (o site pode estar bloqueando robôs)' if resp.status_code in (401, 403, 429) else ''
        return '', f'HTTP {resp.status_code}{hint}'
    return resp.text, ''


def fetch_html_playwright(url, timeout_ms=30000):
    """Fallback para páginas que montam o preço com JavaScript. Requer:
    pip install -r requirements-playwright.txt && playwright install chromium
    """
    try:
        from playwright.sync_api import sync_playwright
    except ImportError:
        return '', 'Playwright não instalado.'
    try:
        with sync_playwright() as pw:
            browser = pw.chromium.launch(headless=True)
            try:
                page = browser.new_page(user_agent=HEADERS['User-Agent'], locale='pt-BR')
                page.goto(url, wait_until='networkidle', timeout=timeout_ms)
                return page.content(), ''
            finally:
                browser.close()
    except Exception as exc:  # noqa: BLE001 - qualquer falha do navegador vira mensagem
        return '', f'Playwright falhou: {exc.__class__.__name__}'


def scrape(url, use_playwright=False):
    """Pipeline completo. Nunca levanta exceção: o erro vai em ScrapeResult.error."""
    error = validate_public_url(url)
    if error:
        return ScrapeResult(error=error)

    html, error = fetch_html(url)
    result = parse_html(html) if html else ScrapeResult(error=error)

    if result.price is None and use_playwright:
        html_js, error_js = fetch_html_playwright(url)
        if html_js:
            result_js = parse_html(html_js)
            if result_js.price is not None:
                return result_js
        elif not html:
            result.error = error_js
    return result
