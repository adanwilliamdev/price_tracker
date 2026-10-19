from decimal import Decimal
from unittest.mock import patch

from django.contrib.auth.models import User
from django.core import mail
from django.test import TestCase, override_settings
from django.urls import reverse

from tracker.models import Alert, PriceHistory, Product
from tracker.scrapers import ScrapeResult
from tracker.tasks import scrape_single_product, send_alert_email


class TaskTests(TestCase):
    def setUp(self):
        self.user = User.objects.create_user('ana', 'ana@example.com', 'pw12345!')
        self.product = Product.objects.create(
            user=self.user, url='https://loja.example/p/1', target_price=Decimal('100.00'))

    @patch('tracker.tasks.send_alert_email')
    @patch('tracker.tasks.scrape')
    def test_alert_created_once_per_day(self, mock_scrape, mock_email):
        mock_scrape.return_value = ScrapeResult(price=Decimal('90.00'), title='Produto X')
        with self.captureOnCommitCallbacks(execute=True):
            scrape_single_product(self.product.id)
            scrape_single_product(self.product.id)  # 2ª leitura: não duplica alerta
        self.product.refresh_from_db()
        self.assertEqual(self.product.name, 'Produto X')
        self.assertEqual(PriceHistory.objects.count(), 2)
        self.assertEqual(Alert.objects.count(), 1)
        mock_email.delay.assert_called_once()

    @patch('tracker.tasks.scrape')
    def test_no_alert_above_target(self, mock_scrape):
        mock_scrape.return_value = ScrapeResult(price=Decimal('150.00'))
        scrape_single_product(self.product.id)
        self.assertEqual(Alert.objects.count(), 0)

    @patch('tracker.tasks.scrape')
    def test_failure_is_recorded(self, mock_scrape):
        mock_scrape.return_value = ScrapeResult(error='HTTP 403')
        scrape_single_product(self.product.id)
        self.product.refresh_from_db()
        self.assertEqual(self.product.last_error, 'HTTP 403')
        self.assertEqual(PriceHistory.objects.count(), 0)

    def test_send_email(self):
        alert = Alert.objects.create(product=self.product, triggered_price=Decimal('90.00'))
        send_alert_email(alert.id)
        alert.refresh_from_db()
        self.assertTrue(alert.sent)
        self.assertEqual(len(mail.outbox), 1)
        self.assertEqual(mail.outbox[0].to, ['ana@example.com'])


@override_settings(CELERY_TASK_ALWAYS_EAGER=True)
class ViewTests(TestCase):
    def setUp(self):
        self.user = User.objects.create_user('ana', 'ana@example.com', 'pw12345!')
        self.client.login(username='ana', password='pw12345!')

    def test_requires_login(self):
        self.client.logout()
        self.assertEqual(self.client.get(reverse('product_list')).status_code, 302)

    @patch('tracker.views.validate_public_url', return_value=None)
    @patch('tracker.views.scrape_single_product')
    def test_add_product_with_brazilian_price(self, mock_task, _):
        self.client.post(reverse('product_list'), {'url': 'https://loja.example/p/1', 'target_price': '1.299,90'})
        product = Product.objects.get()
        self.assertEqual(product.target_price, Decimal('1299.90'))
        mock_task.delay.assert_called_once_with(product.id)

    @patch('tracker.views.validate_public_url', return_value='A URL aponta para um endereço de rede interno.')
    def test_rejects_internal_url(self, _):
        self.client.post(reverse('product_list'), {'url': 'http://127.0.0.1/', 'target_price': '10'})
        self.assertEqual(Product.objects.count(), 0)

    def test_cannot_delete_other_users_product(self):
        other = User.objects.create_user('bob', 'b@example.com', 'pw12345!')
        product = Product.objects.create(user=other, url='https://x.example/1', target_price=Decimal('10'))
        resp = self.client.post(reverse('product_delete', args=[product.id]))
        self.assertEqual(resp.status_code, 404)
        self.assertTrue(Product.objects.filter(pk=product.pk).exists())
