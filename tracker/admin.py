from django.contrib import admin

from .models import Alert, PriceHistory, Product
from .tasks import scrape_single_product


@admin.register(Product)
class ProductAdmin(admin.ModelAdmin):
    list_display = ('name', 'user', 'target_price', 'is_active', 'last_checked', 'last_error')
    list_editable = ('is_active',)
    search_fields = ('name', 'url')
    list_filter = ('is_active', 'user')
    actions = ['check_now']

    @admin.action(description='Verificar preço agora')
    def check_now(self, request, queryset):
        for product in queryset:
            scrape_single_product.delay(product.id)
        self.message_user(request, f'{queryset.count()} verificação(ões) iniciada(s).')


@admin.register(PriceHistory)
class PriceHistoryAdmin(admin.ModelAdmin):
    list_display = ('product', 'price', 'captured_at')
    list_filter = ('product',)


@admin.register(Alert)
class AlertAdmin(admin.ModelAdmin):
    list_display = ('product', 'triggered_price', 'created_at', 'sent', 'sent_at')
    list_filter = ('sent',)
