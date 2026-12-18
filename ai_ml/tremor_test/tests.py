from django.contrib.auth.models import User
from django.urls import reverse
from rest_framework.authtoken.models import Token
from rest_framework.test import APITestCase

from writing_test.models import Patient

from .models import TremorSession


class TremorSessionEndpointTests(APITestCase):
    def setUp(self):
        self.user = User.objects.create_user("tremor-user", password="password")
        self.patient = Patient.objects.create(user=self.user)
        token = Token.objects.create(user=self.user)
        self.client.credentials(HTTP_AUTHORIZATION=f"Token {token.key}")
        self.url = reverse("tremor_sessions")
        self.payload = {
            "schema_version": 1,
            "summary": "Exploratory features only.",
            "results": {
                "resting": {"dominant_frequency_hz": 5.0},
                "postural": None,
                "static_hold": {"sample_count": 100},
                "tapping": {"tap_count": 10},
                "walking": None,
            },
        }

    def test_requires_authentication(self):
        self.client.credentials()
        response = self.client.post(self.url, self.payload, format="json")
        self.assertEqual(response.status_code, 401)

    def test_saves_and_lists_only_the_current_users_sessions(self):
        response = self.client.post(self.url, self.payload, format="json")
        self.assertEqual(response.status_code, 201)
        self.assertEqual(response.data["results"], self.payload["results"])

        other_user = User.objects.create_user("another-tremor-user", password="password")
        other_patient = Patient.objects.create(user=other_user)
        TremorSession.objects.create(
            patient=other_patient,
            summary="Private to another user.",
            results=self.payload["results"],
        )

        history = self.client.get(self.url)
        self.assertEqual(history.status_code, 200)
        self.assertEqual(len(history.data["results"]), 1)
        self.assertEqual(history.data["results"][0]["summary"], self.payload["summary"])

    def test_rejects_invalid_schema_and_non_finite_features(self):
        invalid_schema = dict(self.payload, schema_version=2)
        self.assertEqual(
            self.client.post(self.url, invalid_schema, format="json").status_code,
            400,
        )

        invalid_results = (
            '{"schema_version":1,"summary":"Exploratory features only.",'
            '"results":{"resting":{"dominant_frequency_hz":NaN},'
            '"postural":null,"static_hold":{},"tapping":{},"walking":null}}'
        )
        self.assertEqual(
            self.client.post(self.url, invalid_results, content_type="application/json").status_code,
            400,
        )
