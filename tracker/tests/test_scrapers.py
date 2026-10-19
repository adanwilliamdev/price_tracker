import unittest
from decimal import Decimal

from tracker.scrapers import parse_html, parse_price, validate_public_url


class ParsePriceTests(unittest.TestCase):
    def test_formats(self):
        cases = {
            '1.299,90': '1299.90', '1,299.90': '1299.90', '199.90': '199.90',
            '199,90': '199.90', 'R$ 2.499': '2499.00', '1.299': '1299.00',
            '89': '89.00', 'R$\xa0 1.299.000,50': '1299000.50', 19.9: '19.90',
        }
        for raw, expected in cases.items():
            with self.subTest(raw=raw):
                self.assertEqual(parse_price(raw), Decimal(expected))

    def test_invalid(self):
        for raw in (None, '', 'abc', '0', '0,00', True, '999999999999'):
            with self.subTest(raw=raw):
                self.assertIsNone(parse_price(raw))


class ParseHtmlTests(unittest.TestCase):
    def test_jsonld_wins(self):
        html = '''<html><head><title>Loja</title>
        <meta property="og:title" content="Fone XYZ"><meta property="og:image" content="http://x/i.jpg">
        <script type="application/ld+json">{"@context":"https://schema.org","@graph":[
          {"@type":"Product","name":"Fone XYZ","offers":{"@type":"Offer","price":"249.90","priceCurrency":"BRL"}}]}
        </script></head><body><span class="price">R$ 999,00</span></body></html>'''
        r = parse_html(html)
        self.assertEqual(r.price, Decimal('249.90'))
        self.assertEqual(r.title, 'Fone XYZ')
        self.assertEqual(r.image_url, 'http://x/i.jpg')

    def test_meta_price(self):
        r = parse_html('<meta property="product:price:amount" content="1.599,00"><title>T</title>')
        self.assertEqual(r.price, Decimal('1599.00'))
        self.assertEqual(r.title, 'T')

    def test_dom_skips_old_price(self):
        html = '<span class="price-old">R$ 500,00</span><span class="product-price">R$ 399,90</span>'
        self.assertEqual(parse_html(html).price, Decimal('399.90'))

    def test_not_found(self):
        r = parse_html('<html><body>nada</body></html>')
        self.assertIsNone(r.price)
        self.assertTrue(r.error)


class UrlValidationTests(unittest.TestCase):
    def test_blocks_internal(self):
        for url in ('http://127.0.0.1/x', 'http://10.0.0.5/', 'http://169.254.169.254/latest',
                    'http://[::1]/', 'file:///etc/passwd', 'ftp://example.com/'):
            with self.subTest(url=url):
                self.assertIsNotNone(validate_public_url(url))

    def test_allows_public_ip(self):
        self.assertIsNone(validate_public_url('https://93.184.216.34/produto'))


if __name__ == '__main__':
    unittest.main()
