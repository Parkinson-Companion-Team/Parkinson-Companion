import json

from rest_framework import serializers


class TremorSessionInputSerializer(serializers.Serializer):
    schema_version = serializers.IntegerField(min_value=1, max_value=1)
    summary = serializers.CharField(
        min_length=1, max_length=6000, allow_blank=False, trim_whitespace=True
    )
    results = serializers.JSONField()

    def validate_results(self, value):
        allowed_stages = {"resting", "postural", "static_hold", "tapping", "walking"}
        if not isinstance(value, dict) or set(value) != allowed_stages:
            raise serializers.ValidationError(
                "results must contain resting, postural, static_hold, tapping, and walking."
            )
        if any(result is not None and not isinstance(result, dict) for result in value.values()):
            raise serializers.ValidationError("Each stage result must be an object or null.")
        try:
            encoded = json.dumps(value, allow_nan=False, separators=(",", ":"))
        except (TypeError, ValueError):
            raise serializers.ValidationError("results must contain finite JSON values.")
        if len(encoded) > 12_000:
            raise serializers.ValidationError("results is too large.")
        return value
