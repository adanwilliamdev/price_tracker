import logging

from django.contrib import messages
from django.contrib.auth.decorators import login_required
from django.db.models import OuterRef, Subquery
from django.http import JsonResponse
from django.shortcuts import get_object_or_404, redirect, render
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


@login_required
def product_list(request):
    if request.method == 'POST':
        url = request.POST.get('url', '').strip()
        target_raw = request.POST.get('target_price', '').strip()
        target = parse_price(target_raw)

        if not url or not target_raw:
            messages.error(request, 'Informe URL e preço desejado.')
        elif target is None:
            messages.error(request, 'Preço inválido.')
        elif (url_error := validate_public_url(url)):
            messages.error(request, url_error)
        elif Product.objects.filter(user=request.user, url=url).exists():
            messages.error(request, 'Você já está rastreando esta URL.')
        else:
            product = Product.objects.create(user=request.user, url=url, target_price=target)
            if _enqueue_scrape(product.id):
                messages.success(request, 'Produto cadastrado! A primeira verificação foi iniciada.')
            else:
                messages.warning(
                    request,
                    'Produto cadastrado, mas a fila (Redis) está indisponível. '
                    'Ele será verificado no próximo ciclo.',
                )
        return redirect('product_list')

    latest_price = PriceHistory.objects.filter(product=OuterRef('pk')).values('price')[:1]
    products = Product.objects.filter(user=request.user).annotate(latest_price=Subquery(latest_price))
    return render(request, 'tracker/product_list.html', {'products': products})


@login_required
@require_POST
def product_delete(request, pk):
    product = get_object_or_404(Product, pk=pk, user=request.user)
    product.delete()
    messages.success(request, 'Produto removido.')
    return redirect('product_list')


@login_required
@require_POST
def product_scrape_now(request, pk):
    product = get_object_or_404(Product, pk=pk, user=request.user)
    if _enqueue_scrape(product.id):
        messages.success(request, 'Verificação iniciada. Atualize a página em instantes.')
    else:
        messages.error(request, 'Fila indisponível (Redis). Tente novamente mais tarde.')
    return redirect('product_list')


@login_required
def product_history(request, pk):
    product = get_object_or_404(Product, pk=pk, user=request.user)
    rows = list(product.history.order_by('-captured_at')[:500])[::-1]
    data = [{'date': h.captured_at.strftime('%Y-%m-%d %H:%M'), 'price': float(h.price)} for h in rows]
    return JsonResponse({'product': product.name or product.url, 'history': data})
