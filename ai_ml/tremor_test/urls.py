from django.urls import path

from .views import TremorSessionCollectionView

urlpatterns = [
    path("sessions/", TremorSessionCollectionView.as_view(), name="tremor_sessions"),
]
