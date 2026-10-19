import os

from celery import Celery
from celery.schedules import crontab

os.environ.setdefault('DJANGO_SETTINGS_MODULE', 'price_tracker.settings')

app = Celery('price_tracker')
app.config_from_object('django.conf:settings', namespace='CELERY')
app.autodiscover_tasks()

# Agendamento (rodado pelo `celery beat`). Padrão: a cada 2 horas.
# Altere com SCRAPE_CRON_HOURS no .env (ex.: "*/1" = toda hora, "8,20" = 8h e 20h).
app.conf.beat_schedule = {
    'scrape-all-products': {
        'task': 'tracker.tasks.scrape_all_products',
        'schedule': crontab(minute=0, hour=os.environ.get('SCRAPE_CRON_HOURS', '*/2')),
    },
}
