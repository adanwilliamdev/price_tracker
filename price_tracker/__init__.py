# Garante que o app Celery seja carregado quando o Django iniciar,
# para que @shared_task / .delay() usem o broker configurado em settings.py.
from .celery import app as celery_app

__all__ = ('celery_app',)
