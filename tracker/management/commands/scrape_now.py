from django.core.management.base import BaseCommand

from tracker.models import Product
from tracker.tasks import scrape_single_product


class Command(BaseCommand):
    help = 'Verifica os preços agora, sem precisar de Redis/Celery (útil p/ testar ou p/ o Agendador de Tarefas do Windows).'

    def add_arguments(self, parser):
        parser.add_argument('--product', type=int, help='ID de um produto específico.')

    def handle(self, *args, **options):
        products = Product.objects.filter(is_active=True)
        if options['product']:
            products = products.filter(pk=options['product'])
        if not products.exists():
            self.stdout.write('Nenhum produto para verificar.')
            return
        for product in products:
            outcome = scrape_single_product.apply(args=[product.pk]).get()
            style = self.style.SUCCESS if str(outcome).startswith('ok') else self.style.WARNING
            self.stdout.write(style(f'[{product.pk}] {product}: {outcome}'))
