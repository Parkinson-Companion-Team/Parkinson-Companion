from rest_framework import status
from rest_framework.parsers import JSONParser
from rest_framework.permissions import IsAuthenticated
from rest_framework.response import Response
from rest_framework.views import APIView

from writing_test.models import Patient

from .models import TremorSession
from .serializers import TremorSessionInputSerializer


def serialize_session(session):
    return {
        "id": session.id,
        "summary": session.summary,
        "results": session.results,
        "created_at": session.created_at.isoformat(),
    }


class TremorSessionCollectionView(APIView):
    parser_classes = [JSONParser]
    permission_classes = [IsAuthenticated]

    def post(self, request, format=None):
        serializer = TremorSessionInputSerializer(data=request.data)
        if not serializer.is_valid():
            return Response(serializer.errors, status=status.HTTP_400_BAD_REQUEST)

        patient, _ = Patient.objects.get_or_create(user=request.user)
        session = TremorSession.objects.create(
            patient=patient,
            summary=serializer.validated_data["summary"],
            results=serializer.validated_data["results"],
        )
        return Response(serialize_session(session), status=status.HTTP_201_CREATED)

    def get(self, request, format=None):
        patient, _ = Patient.objects.get_or_create(user=request.user)
        sessions = TremorSession.objects.filter(patient=patient).order_by("-created_at")[:20]
        return Response({"results": [serialize_session(session) for session in sessions]})
