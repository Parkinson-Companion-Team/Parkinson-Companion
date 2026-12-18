from django.db import models

from writing_test.models import Patient


class TremorSession(models.Model):
    patient = models.ForeignKey(
        Patient, on_delete=models.CASCADE, related_name="tremor_sessions"
    )
    summary = models.TextField()
    results = models.JSONField(default=dict)
    created_at = models.DateTimeField(auto_now_add=True)

    class Meta:
        ordering = ["-created_at"]
        indexes = [
            models.Index(
                fields=["patient", "created_at"],
                name="tremor_patient_created_idx",
            )
        ]

    def __str__(self):
        return f"{self.patient} - tremor session - {self.created_at.date()}"
