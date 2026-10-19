import logging
from datetime import timedelta
from functools import partial
from smtplib import SMTPException

from celery import shared_task
from django.conf import settings
from django.core.mail import send_mail
from django.db import transaction
from django.utils import timezone

from .models import Alert, PriceHistory, Product
from .scrapers import scrape

logger = logging.getLogger(__name__)

ALERT_COOLDOWN = timedelta(hours=24)


@shared_task
def scrape_all_products():
    """Dispara uma tarefa por produto ativo (executada pelo celery beat)."""
    ids = list(Product.objects.filter(is_active=True).values_list('id', flat=True))
    for product_id in ids:
        scrape_single_product.delay(product_id)
    logger.info('Agendada a verificação de %d produto(s).', len(ids))
    return len(ids)


@shared_task
def scrape_single_product(product_id):
    try:
        product = Product.objects.get(id=product_id)
    except Product.DoesNotExist:
        return 'produto não existe'

    result = scrape(product.url, use_playwright=settings.PLAYWRIGHT_ENABLED)
    now = timezone.now()

    if not result.ok:
        # Resiliência: guarda o motivo, não derruba a fila e tenta de novo no próximo ciclo.
        logger.warning('Produto %s: falha no scraping (%s)', product_id, result.error)
        Product.objects.filter(id=product_id).update(last_checked=now, last_error=result.error[:255])
        return f'erro: {result.error}'

    with transaction.atomic():
        if result.title and not product.name:
            product.name = result.title[:255]
        if result.image_url and not product.image_url:
            product.image_url = result.image_url
        product.last_checked = now
        product.last_error = ''
        product.save(update_fields=['name', 'image_url', 'last_checked', 'last_error'])

        PriceHistory.objects.create(product=product, price=result.price)

        if result.price <= product.target_price:
            recently_alerted = Alert.objects.filter(
                product=product, created_at__gte=now - ALERT_COOLDOWN
            ).exists()
            if not recently_alerted:
                alert = Alert.objects.create(product=product, triggered_price=result.price)
                # só envia o e-mail depois do commit, para o worker enxergar o Alert
                transaction.on_commit(partial(_dispatch_email, alert.id))

    return f'ok: {result.price}'


def _dispatch_email(alert_id):
    try:
        send_alert_email.delay(alert_id)
    except Exception:  # noqa: BLE001 - broker fora do ar não pode quebrar o scraping
        logger.exception('Não foi possível enfileirar o e-mail do alerta %s', alert_id)


@shared_task(autoretry_for=(SMTPException, OSError), retry_backoff=True, max_retries=3)
def send_alert_email(alert_id):
    try:
        alert = Alert.objects.select_related('product__user').get(id=alert_id)
    except Alert.DoesNotExist:
        return 'alerta não existe'

    product = alert.product
    user = product.user
    if not user.email:
        logger.warning('Usuário %s não tem e-mail cadastrado; alerta %s não enviado.', user.pk, alert_id)
        return 'usuário sem e-mail'

    name = product.name or product.url
    send_mail(
        subject=f'Alerta de preço: {name}',
        message=(
            'O produto que você está rastreando atingiu o preço desejado.\n\n'
            f'Produto: {name}\n'
            f'Preço atual: R$ {alert.triggered_price}\n'
            f'Preço desejado: R$ {product.target_price}\n'
            f'Link: {product.url}\n'
        ),
        from_email=settings.DEFAULT_FROM_EMAIL,
        recipient_list=[user.email],
        fail_silently=False,
    )

    alert.sent = True
    alert.sent_at = timezone.now()
    alert.save(update_fields=['sent', 'sent_at'])
    return 'enviado'
