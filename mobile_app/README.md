# Mobile app

## Connecting to the backend

The Android emulator uses `http://10.0.2.2:8000` to reach a backend running on
the development laptop. For a real phone, change the base URL in
`ApiClient.java` to the laptop's LAN IP address, keep the phone and laptop on
the same Wi-Fi network, and run Django with:

```powershell
cd ai_ml
python manage.py runserver 0.0.0.0:8000
```

The tremor test is frontend-only: IMU, touchscreen hold, and tap samples are
analyzed for descriptive signal features in memory, but are not uploaded or
clinically interpreted. Users may explicitly save feature summaries to
app-private, non-backed-up storage on the device. No trained tremor model is used.
The session summary can also be explicitly uploaded to the authenticated
`/tremor-test/sessions/` API. Only computed features are sent, never raw sensor
or touchscreen traces.
