import logging
from decimal import Decimal

from django.contrib import messages
from django.contrib.auth.decorators import login_required
from django.db.models import OuterRef, Subquery
from django.http import JsonResponse
from django.shortcuts import get_object_or_404, redirect, render
from django.utils import timezone
from django.views.decorators.http import require_POST

from .models import PriceHistory, Product
from .scrapers import parse_price, validate_public_url
from .tasks import scrape_single_product

logger = logging.getLogger(__name__)


def _enqueue_scrape(product_id):
    """Enfileira a verificação. Se o Redis estiver fora, não derruba a página."""
    try:
        scrape_single_product.delay(product_id)
        return True
    except Exception:  # noqa: BLE001
        logger.exception('Falha ao enfileirar scraping do produto %s', product_id)
        return False


def _decorate(product):
    """Calcula o que a tela precisa: status, distância até a meta e posições da régua (0-100)."""
    latest, target = product.latest_price, product.target_price

    if not product.is_active:
        product.status = 'paused'
    elif latest is None:
        product.status = 'pending'
    elif latest <= target:
        product.status = 'hit'
    else:
        product.status = 'waiting'

    tags = [product.status]
    if product.last_error:
        tags.append('error')
    product.tags = ' '.join(tags)

    if latest is not None:
        # a régua é ampliada em volta dos dois valores para que a distância fique visível
        lo = min(latest, target) * Decimal('0.8')
        hi = max(latest, target) * Decimal('1.05')
        span = hi - lo
        product.cur_pct = int((latest - lo) / span * 100)
        product.tgt_pct = int((target - lo) / span * 100)
        product.seg_left = min(product.cur_pct, product.tgt_pct)
        product.seg_width = abs(product.cur_pct - product.tgt_pct)
        product.gap = abs(latest - target)
        product.gap_pct = int((product.gap / target * 100).to_integral_value())
    return product


@login_required
def product_list(request):
    if request.method == 'POST':
        url = request.POST.get('url', '').strip()
        target_raw = request.POST.get('target_price', '').strip()
        target = parse_price(target_raw)

        if not url or not target_raw:
            messages.error(request, 'Informe a URL e o preço desejado.')
        elif target is None:
            messages.error(request, 'Preço inválido. Use um formato como 199,90.')
        elif (url_error := validate_public_url(url)):
            messages.error(request, url_error)
        elif Product.objects.filter(user=request.user, url=url).exists():
            messages.error(request, 'Você já está acompanhando esta URL.')
        else:
            product = Product.objects.create(user=request.user, url=url, target_price=target)
            if _enqueue_scrape(product.id):
                messages.success(request, 'Produto adicionado. A primeira verificação foi iniciada.')
            else:
                messages.warning(
                    request,
                    'Produto adicionado, mas a fila (Redis) está indisponível. '
                    'Ele será verificado no próximo ciclo.',
                )
        return redirect('product_list')

    history = PriceHistory.objects.filter(product=OuterRef('pk'))
    products = (
        Product.objects.filter(user=request.user)
        .annotate(
            latest_price=Subquery(history.values('price')[:1]),
            lowest_price=Subquery(history.order_by('price').values('price')[:1]),
        )
    )
    products = [_decorate(p) for p in products]
    counts = {
        'total': len(products),
        'hit': sum(p.status == 'hit' for p in products),
        'error': sum(bool(p.last_error) for p in products),
        'paused': sum(p.status == 'paused' for p in products),
    }
    return render(request, 'tracker/product_list.html', {'products': products, 'counts': counts})


@login_required
@require_POST
def product_delete(request, pk):
    product = get_object_or_404(Product, pk=pk, user=request.user)
    product.delete()
    messages.success(request, 'Produto removido.')
    return redirect('product_list')


@login_required
@require_POST
def product_toggle(request, pk):
    product = get_object_or_404(Product, pk=pk, user=request.user)
    product.is_active = not product.is_active
    product.save(update_fields=['is_active'])
    messages.success(request, 'Acompanhamento retomado.' if product.is_active else 'Acompanhamento pausado.')
    return redirect('product_list')


@login_required
@require_POST
def product_scrape_now(request, pk):
    product = get_object_or_404(Product, pk=pk, user=request.user)
    if _enqueue_scrape(product.id):
        messages.success(request, 'Verificação iniciada. Atualize a página em instantes.')
    else:
        messages.error(request, 'A fila (Redis) está indisponível. Tente novamente mais tarde.')
    return redirect('product_list')


@login_required
def product_history(request, pk):
    product = get_object_or_404(Product, pk=pk, user=request.user)
    rows = list(product.history.order_by('-captured_at')[:500])[::-1]
    return JsonResponse({
        'product': product.display_name,
        'target': float(product.target_price),
        'history': [
            {'date': timezone.localtime(h.captured_at).isoformat(), 'price': float(h.price)}
            for h in rows
        ],
    })
