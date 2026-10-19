from urllib.parse import urlsplit

from django.contrib.auth.models import User
from django.db import models


class Product(models.Model):
    user = models.ForeignKey(User, on_delete=models.CASCADE)
    url = models.URLField(max_length=1000)
    name = models.CharField(max_length=255, blank=True)
    image_url = models.URLField(max_length=1000, blank=True)
    target_price = models.DecimalField(max_digits=10, decimal_places=2)
    is_active = models.BooleanField(default=True, help_text='Desmarque para pausar o monitoramento.')
    created_at = models.DateTimeField(auto_now_add=True)
    last_checked = models.DateTimeField(null=True, blank=True)
    last_error = models.CharField(max_length=255, blank=True)

    class Meta:
        ordering = ['-created_at']
        constraints = [
            models.UniqueConstraint(fields=['user', 'url'], name='unique_product_url_per_user'),
        ]

    def __str__(self):
        return self.name or self.url

    @property
    def domain(self):
        host = urlsplit(self.url).hostname or ''
        return host.removeprefix('www.')

    @property
    def display_name(self):
        return self.name or self.domain or self.url


class PriceHistory(models.Model):
    product = models.ForeignKey(Product, on_delete=models.CASCADE, related_name='history')
    price = models.DecimalField(max_digits=10, decimal_places=2)
    captured_at = models.DateTimeField(auto_now_add=True)

    class Meta:
        ordering = ['-captured_at']
        indexes = [
            models.Index(fields=['product', '-captured_at'], name='tracker_ph_prod_cap_idx'),
        ]

    def __str__(self):
        return f'{self.product_id} @ {self.price}'


class Alert(models.Model):
    product = models.ForeignKey(Product, on_delete=models.CASCADE, related_name='alerts')
    triggered_price = models.DecimalField(max_digits=10, decimal_places=2)
    created_at = models.DateTimeField(auto_now_add=True)
    sent = models.BooleanField(default=False)
    sent_at = models.DateTimeField(null=True, blank=True)

    class Meta:
        ordering = ['-created_at']

    def __str__(self):
        return f'Alerta {self.product_id} @ {self.triggered_price}'
