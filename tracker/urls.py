from django.urls import path

from . import views

urlpatterns = [
    path('', views.product_list, name='product_list'),
    path('product/<int:pk>/delete/', views.product_delete, name='product_delete'),
    path('product/<int:pk>/toggle/', views.product_toggle, name='product_toggle'),
    path('product/<int:pk>/scrape/', views.product_scrape_now, name='product_scrape_now'),
    path('product/<int:pk>/history/', views.product_history, name='product_history'),
]
