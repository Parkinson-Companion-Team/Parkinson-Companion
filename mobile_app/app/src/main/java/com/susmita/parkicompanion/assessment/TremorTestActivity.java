package com.susmita.parkicompanion.assessment;

import android.content.Context;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.susmita.parkicompanion.R;
import com.susmita.parkicompanion.network.ApiClient;

import org.json.JSONException;

import java.io.IOException;
import java.text.DateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

import okhttp3.Call;
import okhttp3.MediaType;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;

public class TremorTestActivity extends AppCompatActivity implements SensorEventListener {

    private static final int STAGE_RESTING = 0;
    private static final int STAGE_POSTURAL = 1;
    private static final int STAGE_STATIC_HOLD = 2;
    private static final int STAGE_TAPPING = 3;
    private static final int STAGE_GAIT = TremorSignalAnalyzer.GAIT_STAGE;
    private static final int STAGE_COMPLETE = 5;
    private static final long HOLD_DURATION_MS = 10_000L;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final List<TremorSignalAnalyzer.Sample> imuSamples = new ArrayList<>();
    private final List<TouchSample> touchSamples = new ArrayList<>();
    private final List<TapSample> tapSamples = new ArrayList<>();

    private SensorManager sensorManager;
    private Sensor accelerometer;
    private Sensor gyroscope;
    private TextView stageTitle;
    private TextView instructions;
    private TextView timer;
    private TextView activityStatus;
    private TextView summary;
    private ProgressBar progress;
    private Button primaryButton;
    private Button secondaryButton;
    private Button cloudSaveButton;
    private Button cloudHistoryButton;
    private FrameLayout holdTarget;
    private LinearLayout tapTargets;

    private int stage = STAGE_RESTING;
    private boolean running;
    private boolean completed;
    private boolean skipped;
    private boolean restingSkipped;
    private boolean posturalSkipped;
    private boolean gaitSkipped;
    private boolean fingerDown;
    private boolean tapPositionCaptured;
    private boolean sessionSaved;
    private boolean sessionUploaded;
    private long stageStartedAtMs;
    private long holdStartedAtMs;
    private float pendingTapXOffset;
    private float pendingTapYOffset;
    private int tapCount;
    private TremorSignalAnalyzer.Analysis restingAnalysis;
    private TremorSignalAnalyzer.Analysis posturalAnalysis;
    private TremorSignalAnalyzer.Analysis gaitAnalysis;

    private final Runnable timerTick = new Runnable() {
        @Override
        public void run() {
            if (!running) {
                return;
            }

            if (stage == STAGE_STATIC_HOLD) {
                if (!fingerDown) {
                    timer.setText("Touch and hold the target to start");
                    progress.setProgress(0);
                } else {
                    long elapsed = SystemClock.elapsedRealtime() - holdStartedAtMs;
                    updateTimer(HOLD_DURATION_MS - elapsed, HOLD_DURATION_MS);
                    if (elapsed >= HOLD_DURATION_MS) {
                        finishStage();
                        return;
                    }
                }
            } else {
                long duration = stageDurationMs();
                long elapsed = SystemClock.elapsedRealtime() - stageStartedAtMs;
                updateTimer(duration - elapsed, duration);
                if (elapsed >= duration) {
                    finishStage();
                    return;
                }
            }
            handler.postDelayed(this, 100L);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        setContentView(R.layout.activity_tremor_test);

        sensorManager = (SensorManager) getSystemService(Context.SENSOR_SERVICE);
        accelerometer = sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER);
        gyroscope = sensorManager.getDefaultSensor(Sensor.TYPE_GYROSCOPE);

        stageTitle = findViewById(R.id.tvTremorStageTitle);
        instructions = findViewById(R.id.tvTremorInstructions);
        timer = findViewById(R.id.tvTremorTimer);
        activityStatus = findViewById(R.id.tvTremorActivityStatus);
        summary = findViewById(R.id.tvTremorSummary);
        progress = findViewById(R.id.progressTremor);
        primaryButton = findViewById(R.id.btnTremorPrimary);
        secondaryButton = findViewById(R.id.btnTremorSecondary);
        cloudSaveButton = findViewById(R.id.btnTremorCloudSave);
        cloudHistoryButton = findViewById(R.id.btnTremorCloudHistory);
        holdTarget = findViewById(R.id.tremorHoldTarget);
        tapTargets = findViewById(R.id.tremorTapTargets);

        findViewById(R.id.btnTremorBack).setOnClickListener(v -> finish());
        findViewById(R.id.btnTremorHistory).setOnClickListener(v -> showHistory());
        cloudSaveButton.setOnClickListener(v -> confirmCloudUpload());
        cloudHistoryButton.setOnClickListener(v -> loadCloudHistory());
        primaryButton.setOnClickListener(v -> onPrimaryAction());
        secondaryButton.setOnClickListener(v -> onSecondaryAction());
        View leftTapTarget = findViewById(R.id.btnTapLeft);
        View rightTapTarget = findViewById(R.id.btnTapRight);
        leftTapTarget.setOnTouchListener(this::captureTapPosition);
        rightTapTarget.setOnTouchListener(this::captureTapPosition);
        leftTapTarget.setOnClickListener(v -> recordTap(false));
        rightTapTarget.setOnClickListener(v -> recordTap(true));
        holdTarget.setOnTouchListener(this::onHoldTouch);

        renderStage();
    }

    @Override
    public void onSensorChanged(SensorEvent event) {
        if (!running || (stage != STAGE_RESTING && stage != STAGE_POSTURAL && stage != STAGE_GAIT)) {
            return;
        }

        int sensorType = event.sensor.getType();
        if (sensorType != Sensor.TYPE_ACCELEROMETER && sensorType != Sensor.TYPE_GYROSCOPE) {
            return;
        }

        imuSamples.add(new TremorSignalAnalyzer.Sample(stage, sensorType, event.timestamp,
                event.values[0], event.values[1], event.values[2]));
    }

    @Override
    public void onAccuracyChanged(Sensor sensor, int accuracy) {
        // Sensor accuracy changes do not affect the captured sample count.
    }

    @Override
    protected void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        unregisterSensors();
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        super.onDestroy();
    }

    private void onPrimaryAction() {
        if (stage == STAGE_COMPLETE) {
            finish();
        } else if (completed) {
            advanceStage();
        } else if (!running) {
            startStage();
        }
    }

    private void onSecondaryAction() {
        if (stage == STAGE_COMPLETE) {
            saveSession();
        } else if (stage == STAGE_GAIT && running) {
            finishStage();
        } else if (!running
                && (stage == STAGE_GAIT || stage == STAGE_RESTING || stage == STAGE_POSTURAL)) {
            skipped = true;
            if (stage == STAGE_RESTING) restingSkipped = true;
            else if (stage == STAGE_POSTURAL) posturalSkipped = true;
            else gaitSkipped = true;
            completed = true;
            renderStage();
        }
    }

    private void startStage() {
        if (isSensorStage(stage)) {
            if (accelerometer == null && gyroscope == null) {
                Toast.makeText(this, "Motion sensors are not available on this device.", Toast.LENGTH_LONG).show();
                return;
            }
            if (!registerSensors()) {
                Toast.makeText(this, "Motion sensors could not be started.", Toast.LENGTH_LONG).show();
                return;
            }
        }

        running = true;
        completed = false;
        skipped = false;
        progress.setProgress(0);
        activityStatus.setText("");

        if (stage == STAGE_STATIC_HOLD) {
            touchSamples.clear();
            fingerDown = false;
            holdStartedAtMs = 0L;
            timer.setText("Touch and hold the target to start");
            holdTarget.setVisibility(View.VISIBLE);
            primaryButton.setEnabled(false);
            instructions.setText("Rest one finger gently on the target and keep it there for 10 seconds. If you lift early, you can try again.");
            handler.post(timerTick);
        } else {
            stageStartedAtMs = SystemClock.elapsedRealtime();
            timer.setText(formatTime(stageDurationMs()));
            primaryButton.setEnabled(false);
            if (stage == STAGE_TAPPING) {
                tapCount = 0;
                tapSamples.clear();
                tapPositionCaptured = false;
                tapTargets.setVisibility(View.VISIBLE);
                activityStatus.setText("Taps: 0");
            } else if (stage == STAGE_GAIT) {
                secondaryButton.setText("Finish walking test");
                secondaryButton.setVisibility(View.VISIBLE);
            }
            handler.post(timerTick);
        }
        renderButtons();
    }

    private boolean onHoldTouch(View view, MotionEvent event) {
        if (!running || stage != STAGE_STATIC_HOLD) {
            return false;
        }

        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                if (view.getParent() != null) {
                    view.getParent().requestDisallowInterceptTouchEvent(true);
                }
                fingerDown = true;
                holdStartedAtMs = SystemClock.elapsedRealtime();
                touchSamples.clear();
                addTouchSample(event.getX(), event.getY(), event.getPressure(), event.getSize());
                progress.setProgress(0);
                return true;
            case MotionEvent.ACTION_MOVE:
                for (int i = 0; i < event.getHistorySize(); i++) {
                    addTouchSample(event.getHistoricalX(i), event.getHistoricalY(i),
                            event.getHistoricalPressure(i), event.getHistoricalSize(i));
                }
                addTouchSample(event.getX(), event.getY(), event.getPressure(), event.getSize());
                return true;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                if (view.getParent() != null) {
                    view.getParent().requestDisallowInterceptTouchEvent(false);
                }
                if (fingerDown && SystemClock.elapsedRealtime() - holdStartedAtMs >= HOLD_DURATION_MS) {
                    finishStage();
                } else {
                    fingerDown = false;
                    holdStartedAtMs = 0L;
                    timer.setText("Finger lifted. Try the 10-second hold again.");
                }
                return true;
            default:
                return true;
        }
    }

    private void recordTap(boolean rightTarget) {
        if (!running || stage != STAGE_TAPPING) {
            return;
        }
        tapCount++;
        tapSamples.add(new TapSample(SystemClock.elapsedRealtime(), rightTarget,
                pendingTapXOffset, pendingTapYOffset, tapPositionCaptured));
        tapPositionCaptured = false;
        activityStatus.setText("Taps: " + tapCount);
    }

    private boolean captureTapPosition(View view, MotionEvent event) {
        if (event.getActionMasked() == MotionEvent.ACTION_DOWN
                || event.getActionMasked() == MotionEvent.ACTION_CANCEL) {
            tapPositionCaptured = false;
        } else if (event.getActionMasked() == MotionEvent.ACTION_UP
                && view.getWidth() > 0 && view.getHeight() > 0) {
            pendingTapXOffset = event.getX() / view.getWidth() - 0.5f;
            pendingTapYOffset = event.getY() / view.getHeight() - 0.5f;
            tapPositionCaptured = true;
        }
        return false;
    }

    private void addTouchSample(float x, float y, float pressure, float size) {
        touchSamples.add(new TouchSample(x, y, pressure, size));
    }

    private void finishStage() {
        if (!running) {
            return;
        }
        running = false;
        completed = true;
        fingerDown = false;
        handler.removeCallbacks(timerTick);
        unregisterSensors();
        progress.setProgress(100);
        timer.setText("Complete");
        holdTarget.setVisibility(View.GONE);
        tapTargets.setVisibility(View.GONE);
        if (stage == STAGE_STATIC_HOLD) {
            activityStatus.setText("Touch samples captured: " + touchSamples.size());
        } else if (stage == STAGE_TAPPING) {
            activityStatus.setText("Taps captured: " + tapCount);
        } else if (isSensorStage(stage)) {
            TremorSignalAnalyzer.Analysis analysis = TremorSignalAnalyzer.analyze(
                    imuSamples, stage, Sensor.TYPE_ACCELEROMETER, Sensor.TYPE_GYROSCOPE);
            if (stage == STAGE_RESTING) restingAnalysis = analysis;
            else if (stage == STAGE_POSTURAL) posturalAnalysis = analysis;
            else gaitAnalysis = analysis;
            activityStatus.setText(analysis.summary());
        }
        renderStage();
    }

    private void advanceStage() {
        stage++;
        running = false;
        completed = false;
        skipped = false;
        activityStatus.setText("");
        timer.setText("");
        progress.setProgress(0);
        renderStage();
    }

    private void renderStage() {
        holdTarget.setVisibility(View.GONE);
        tapTargets.setVisibility(View.GONE);
        summary.setVisibility(View.GONE);
        progress.setVisibility(View.VISIBLE);
        primaryButton.setEnabled(true);

        if (stage == STAGE_COMPLETE) {
            renderSummary();
            return;
        }

        stageTitle.setText(stageTitleText(stage));
        instructions.setText(stageInstructions(stage));
        if (completed) {
            instructions.setText(skipped
                    ? "This part was skipped. No readings were collected."
                    : "This part is complete. Continue when you are ready.");
            primaryButton.setText(stage == STAGE_GAIT ? "View session summary" : "Continue");
        } else if (running) {
            primaryButton.setText(stage == STAGE_STATIC_HOLD ? "Hold in progress" : "Test in progress");
            primaryButton.setEnabled(false);
        } else {
            primaryButton.setText(stage == STAGE_GAIT ? "Start optional walk" : "Start test");
        }

        if (stage == STAGE_GAIT && !running && !completed) {
            secondaryButton.setText("Skip optional walk");
            secondaryButton.setVisibility(View.VISIBLE);
        } else if ((stage == STAGE_RESTING || stage == STAGE_POSTURAL) && !running && !completed) {
            secondaryButton.setText("Skip this sensor test");
            secondaryButton.setVisibility(View.VISIBLE);
        } else if (stage == STAGE_GAIT && running) {
            secondaryButton.setText("Finish walking test");
            secondaryButton.setVisibility(View.VISIBLE);
        } else {
            secondaryButton.setVisibility(View.GONE);
        }

        if (running && stage == STAGE_STATIC_HOLD) {
            holdTarget.setVisibility(View.VISIBLE);
        } else if (running && stage == STAGE_TAPPING) {
            tapTargets.setVisibility(View.VISIBLE);
        }

        if (!running && !completed) {
            timer.setText("");
            progress.setProgress(0);
        }
        activityStatus.setText(skipped ? "Skipped" : activityStatus.getText());
        TextView step = findViewById(R.id.tvTremorStep);
        step.setText(String.format(Locale.getDefault(), "STEP %d OF 5", stage + 1));
        renderButtons();
    }

    private void renderSummary() {
        stageTitle.setText("Session complete");
        instructions.setText("Raw sensor and touch traces stay on this device. You can choose to upload computed summaries.");
        timer.setText("");
        activityStatus.setText("");
        progress.setVisibility(View.GONE);
        holdTarget.setVisibility(View.GONE);
        tapTargets.setVisibility(View.GONE);
        primaryButton.setText("Done");
        secondaryButton.setText("Save summary on this device");
        secondaryButton.setVisibility(sessionSaved ? View.GONE : View.VISIBLE);
        cloudSaveButton.setText(sessionUploaded ? "Uploaded to account" : "Upload feature summary");
        cloudSaveButton.setEnabled(!sessionUploaded);
        cloudSaveButton.setVisibility(View.VISIBLE);
        summary.setVisibility(View.VISIBLE);
        summary.setText(buildSessionSummary());
        TextView step = findViewById(R.id.tvTremorStep);
        step.setText("SESSION SUMMARY");
    }

    private String buildSessionSummary() {
        return "Resting: " + sensorStageSummary(restingSkipped, restingAnalysis)
                + "\nPostural: " + sensorStageSummary(posturalSkipped, posturalAnalysis)
                + "\nStatic hold: " + touchMetricsSummary()
                + "\nAlternating taps: " + tapMetricsSummary()
                + "\nWalking: " + sensorStageSummary(gaitSkipped, gaitAnalysis)
                + "\n\nFeature estimates are exploratory and non-diagnostic. No trained AI model or medical assessment is provided.";
    }

    private void saveSession() {
        try {
            TremorHistoryStore.save(this, buildSessionSummary());
            sessionSaved = true;
            secondaryButton.setVisibility(View.GONE);
            Toast.makeText(this, "Summary saved on this device.", Toast.LENGTH_SHORT).show();
        } catch (IOException | JSONException error) {
            Toast.makeText(this, "Could not save this session summary.", Toast.LENGTH_LONG).show();
        }
    }

    private void confirmCloudUpload() {
        new AlertDialog.Builder(this)
                .setTitle("Upload tremor summary?")
                .setMessage("This sends computed feature summaries to your authenticated account. Raw sensor and touch traces are not uploaded. The saved record is exploratory and not a diagnosis.")
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Upload", (dialog, which) -> uploadSession())
                .show();
    }

    private void uploadSession() {
        JsonObject payload = buildCloudPayload();
        ApiClient.ensureToken(this, new ApiClient.TokenCallback() {
            @Override
            public void onToken(String token) {
                RequestBody requestBody = RequestBody.create(
                        MediaType.parse("application/json"), payload.toString());
                Request request = ApiClient.authenticatedRequest(
                                "/tremor-test/sessions/", token)
                        .post(requestBody)
                        .build();
                ApiClient.client().newCall(request).enqueue(new okhttp3.Callback() {
                    @Override
                    public void onFailure(Call call, IOException error) {
                        showToast("Could not reach the tremor history service.");
                    }

                    @Override
                    public void onResponse(Call call, Response response) throws IOException {
                        try (Response ignored = response) {
                            String responseBody = response.body() == null
                                    ? "" : response.body().string();
                            if (!response.isSuccessful()) {
                                showToast(apiErrorMessage(response.code(), responseBody));
                                return;
                            }
                            runOnUiThread(() -> {
                                sessionUploaded = true;
                                cloudSaveButton.setText("Uploaded to account");
                                cloudSaveButton.setEnabled(false);
                                Toast.makeText(TremorTestActivity.this,
                                        "Summary uploaded to your account.", Toast.LENGTH_SHORT).show();
                            });
                        }
                    }
                });
            }

            @Override
            public void onFailure(IOException error) {
                showToast("Could not obtain an account token.");
            }
        });
    }

    private void loadCloudHistory() {
        ApiClient.ensureToken(this, new ApiClient.TokenCallback() {
            @Override
            public void onToken(String token) {
                Request request = ApiClient.authenticatedRequest(
                        "/tremor-test/sessions/", token).get().build();
                ApiClient.client().newCall(request).enqueue(new okhttp3.Callback() {
                    @Override
                    public void onFailure(Call call, IOException error) {
                        showToast("Could not reach the tremor history service.");
                    }

                    @Override
                    public void onResponse(Call call, Response response) throws IOException {
                        try (Response ignored = response) {
                            String responseBody = response.body() == null
                                    ? "" : response.body().string();
                            if (!response.isSuccessful()) {
                                showToast(apiErrorMessage(response.code(), responseBody));
                                return;
                            }
                            try {
                                JsonArray entries = JsonParser.parseString(responseBody)
                                        .getAsJsonObject().getAsJsonArray("results");
                                showCloudHistory(entries);
                            } catch (RuntimeException error) {
                                showToast("The server returned an invalid history response.");
                            }
                        }
                    }
                });
            }

            @Override
            public void onFailure(IOException error) {
                showToast("Could not obtain an account token.");
            }
        });
    }

    private void showCloudHistory(JsonArray entries) {
        runOnUiThread(() -> {
            if (entries.size() == 0) {
                Toast.makeText(this, "No account sessions are saved.", Toast.LENGTH_SHORT).show();
                return;
            }
            StringBuilder message = new StringBuilder();
            for (int i = 0; i < entries.size(); i++) {
                JsonObject entry = entries.get(i).getAsJsonObject();
                if (i > 0) {
                    message.append("\n\n--------------------\n\n");
                }
                message.append(entry.get("created_at").getAsString())
                        .append('\n').append(entry.get("summary").getAsString());
            }
            new AlertDialog.Builder(this)
                    .setTitle("Account tremor sessions")
                    .setMessage(message.toString())
                    .setPositiveButton("Close", null)
                    .show();
        });
    }

    private String apiErrorMessage(int statusCode, String body) {
        if (body != null && !body.trim().isEmpty()) {
            String detail = body.trim();
            return detail.length() > 400
                    ? "Request failed (" + statusCode + "): " + detail.substring(0, 400)
                    : "Request failed (" + statusCode + "): " + detail;
        }
        return "Request failed with status " + statusCode + ".";
    }

    private void showToast(String message) {
        runOnUiThread(() ->
                Toast.makeText(TremorTestActivity.this, message, Toast.LENGTH_LONG).show());
    }

    private JsonObject buildCloudPayload() {
        JsonObject payload = new JsonObject();
        payload.addProperty("schema_version", 1);
        payload.addProperty("summary", buildSessionSummary());
        JsonObject results = new JsonObject();
        results.add("resting", analysisJson(restingSkipped ? null : restingAnalysis));
        results.add("postural", analysisJson(posturalSkipped ? null : posturalAnalysis));
        results.add("static_hold", touchJson());
        results.add("tapping", tapJson());
        results.add("walking", analysisJson(gaitSkipped ? null : gaitAnalysis));
        payload.add("results", results);
        return payload;
    }

    private JsonElement analysisJson(TremorSignalAnalyzer.Analysis analysis) {
        if (analysis == null) {
            return JsonNull.INSTANCE;
        }
        JsonObject result = new JsonObject();
        result.add("accelerometer", channelJson(analysis.accelerometer));
        result.add("gyroscope", channelJson(analysis.gyroscope));
        if (analysis.gait == null) {
            result.add("gait", JsonNull.INSTANCE);
        } else {
            JsonObject gait = new JsonObject();
            gait.addProperty("step_count", analysis.gait.stepCount);
            addFinite(gait, "cadence_steps_per_minute",
                    analysis.gait.cadenceStepsPerMinute);
            addFinite(gait, "step_interval_variation_percent",
                    analysis.gait.stepIntervalVariationPercent);
            addFinite(gait, "high_to_low_band_power_ratio",
                    analysis.gait.highToLowBandPowerRatio);
            result.add("gait", gait);
        }
        return result;
    }

    private JsonElement channelJson(TremorSignalAnalyzer.ChannelFeatures channel) {
        if (channel == null) {
            return JsonNull.INSTANCE;
        }
        JsonObject result = new JsonObject();
        result.addProperty("sample_count", channel.sampleCount);
        addFinite(result, "sample_rate_hz", channel.sampleRateHz);
        result.addProperty("available", channel.available);
        addFinite(result, "dominant_frequency_hz", channel.dominantFrequencyHz);
        addFinite(result, "peak_power", channel.peakPower);
        addFinite(result, "spectral_entropy", channel.spectralEntropy);
        addFinite(result, "rms", channel.rms);
        return result;
    }

    private void addFinite(JsonObject target, String key, double value) {
        if (Double.isFinite(value)) {
            target.addProperty(key, value);
        } else {
            target.add(key, JsonNull.INSTANCE);
        }
    }

    private JsonElement touchJson() {
        JsonObject result = new JsonObject();
        result.addProperty("sample_count", touchSamples.size());
        result.addProperty("summary", touchMetricsSummary());
        return result;
    }

    private JsonElement tapJson() {
        JsonObject result = new JsonObject();
        result.addProperty("tap_count", tapCount);
        result.addProperty("summary", tapMetricsSummary());
        return result;
    }

    private void showHistory() {
        try {
            List<TremorHistoryStore.Entry> entries = TremorHistoryStore.load(this);
            if (entries.isEmpty()) {
                Toast.makeText(this, "No saved tremor sessions.", Toast.LENGTH_SHORT).show();
                return;
            }

            DateFormat dateFormat = DateFormat.getDateTimeInstance(
                    DateFormat.MEDIUM, DateFormat.SHORT);
            StringBuilder message = new StringBuilder();
            for (int i = 0; i < entries.size(); i++) {
                TremorHistoryStore.Entry entry = entries.get(i);
                if (i > 0) {
                    message.append("\n\n--------------------\n\n");
                }
                message.append(dateFormat.format(new Date(entry.savedAt)))
                        .append('\n').append(entry.summary);
            }
            new AlertDialog.Builder(this)
                    .setTitle("Saved sessions on this device")
                    .setMessage(message.toString())
                    .setNegativeButton("Clear history", (dialog, which) ->
                            new AlertDialog.Builder(this)
                                    .setTitle("Clear saved sessions?")
                                    .setMessage("This permanently removes the summaries stored on this device.")
                                    .setNegativeButton("Cancel", null)
                                    .setPositiveButton("Clear", (confirmDialog, confirmWhich) -> {
                                        TremorHistoryStore.clear(this);
                                        Toast.makeText(this, "Saved history cleared.", Toast.LENGTH_SHORT).show();
                                    })
                                    .show())
                    .setPositiveButton("Close", null)
                    .show();
        } catch (IOException | JSONException error) {
            Toast.makeText(this, "Could not load saved tremor sessions.", Toast.LENGTH_LONG).show();
        }
    }

    private void renderButtons() {
        if (stage >= STAGE_COMPLETE) {
            return;
        }
        if (stage == STAGE_GAIT && (running || !completed)) {
            secondaryButton.setText(running ? "Finish walking test" : "Skip optional walk");
            secondaryButton.setVisibility(View.VISIBLE);
        } else if ((stage == STAGE_RESTING || stage == STAGE_POSTURAL)
                && !running && !completed) {
            secondaryButton.setText("Skip this sensor test");
            secondaryButton.setVisibility(View.VISIBLE);
        } else {
            secondaryButton.setVisibility(View.GONE);
        }
    }

    private boolean registerSensors() {
        boolean registered = false;
        if (accelerometer != null) {
            registered = sensorManager.registerListener(this, accelerometer, 20_000) || registered;
        }
        if (gyroscope != null) {
            registered = sensorManager.registerListener(this, gyroscope, 20_000) || registered;
        }
        if (!registered) {
            sensorManager.unregisterListener(this);
        }
        return registered;
    }

    private void unregisterSensors() {
        if (sensorManager != null) {
            sensorManager.unregisterListener(this);
        }
    }

    private boolean isSensorStage(int currentStage) {
        return currentStage == STAGE_RESTING || currentStage == STAGE_POSTURAL || currentStage == STAGE_GAIT;
    }

    private long stageDurationMs() {
        switch (stage) {
            case STAGE_RESTING:
                return 25_000L;
            case STAGE_POSTURAL:
            case STAGE_TAPPING:
                return 20_000L;
            case STAGE_GAIT:
                return 30_000L;
            default:
                return HOLD_DURATION_MS;
        }
    }

    private void updateTimer(long remainingMs, long durationMs) {
        long boundedRemaining = Math.max(0L, remainingMs);
        timer.setText(formatTime(boundedRemaining));
        int percent = (int) (((durationMs - boundedRemaining) * 100L) / durationMs);
        progress.setProgress(Math.min(100, Math.max(0, percent)));
    }

    private String formatTime(long milliseconds) {
        return String.format(Locale.getDefault(), "%02d:%02d",
                milliseconds / 60_000L, (milliseconds % 60_000L) / 1_000L);
    }

    private String stageTitleText(int currentStage) {
        switch (currentStage) {
            case STAGE_RESTING:
                return "Resting tremor";
            case STAGE_POSTURAL:
                return "Postural tremor";
            case STAGE_STATIC_HOLD:
                return "Static hold";
            case STAGE_TAPPING:
                return "Alternating taps";
            case STAGE_GAIT:
                return "Walking test (optional)";
            default:
                return "Tremor test";
        }
    }

    private String stageInstructions(int currentStage) {
        switch (currentStage) {
            case STAGE_RESTING:
                return sensorAvailability()
                        + "\nSit comfortably with your forearm supported on your lap. Hold the phone loosely and count backward aloud for 25 seconds. Keep the phone still.";
            case STAGE_POSTURAL:
                return sensorAvailability()
                        + "\nHold the phone securely with your arm extended straight in front of you for 20 seconds. Stay seated or stand somewhere safe.";
            case STAGE_STATIC_HOLD:
                return "Place one finger gently on the target and hold as still as is comfortable for 10 seconds. This records touch movement samples only.";
            case STAGE_TAPPING:
                return "Use your index and middle fingers to alternate between the two targets for 20 seconds. Tap at a comfortable pace.";
            case STAGE_GAIT:
                return sensorAvailability()
                        + "\nOptional: secure the phone in a front pocket, walk 10–15 steps, turn safely, then walk back. Stop immediately if you feel unsteady. This lasts up to 30 seconds. The estimates do not measure arm swing.";
            default:
                return "";
        }
    }

    private String sensorAvailability() {
        String accelStatus = accelerometer == null ? "accelerometer unavailable" : "accelerometer ready";
        String gyroStatus = gyroscope == null ? "gyroscope unavailable" : "gyroscope ready";
        return accelStatus + " · " + gyroStatus + ". Sampling is requested at about 50 Hz; device rates may vary.";
    }

    private String sensorStageSummary(boolean wasSkipped,
                                      TremorSignalAnalyzer.Analysis analysis) {
        if (wasSkipped) {
            return "skipped";
        }
        return analysis == null ? "not collected" : analysis.summary();
    }

    private String touchMetricsSummary() {
        if (touchSamples.isEmpty()) {
            return "not collected";
        }

        double meanX = 0.0;
        double meanY = 0.0;
        double meanPressure = 0.0;
        double meanSize = 0.0;
        for (TouchSample sample : touchSamples) {
            meanX += sample.x;
            meanY += sample.y;
            meanPressure += sample.pressure;
            meanSize += sample.size;
        }
        meanX /= touchSamples.size();
        meanY /= touchSamples.size();
        meanPressure /= touchSamples.size();
        meanSize /= touchSamples.size();

        double varianceX = 0.0;
        double varianceY = 0.0;
        double variancePressure = 0.0;
        double varianceSize = 0.0;
        for (TouchSample sample : touchSamples) {
            varianceX += Math.pow(sample.x - meanX, 2);
            varianceY += Math.pow(sample.y - meanY, 2);
            variancePressure += Math.pow(sample.pressure - meanPressure, 2);
            varianceSize += Math.pow(sample.size - meanSize, 2);
        }
        int sampleCount = touchSamples.size();
        double density = getResources().getDisplayMetrics().density;
        double spatialDeviationDp = Math.sqrt((varianceX + varianceY) / (2.0 * sampleCount)) / density;
        double pressureDeviation = Math.sqrt(variancePressure / sampleCount);
        double sizeDeviation = Math.sqrt(varianceSize / sampleCount);
        return String.format(Locale.getDefault(),
                "%d samples; spatial deviation %.1f dp; pressure deviation %.3f; touch-size deviation %.3f",
                sampleCount, spatialDeviationDp, pressureDeviation, sizeDeviation);
    }

    private String tapMetricsSummary() {
        if (tapSamples.size() < 2) {
            return tapSamples.size() + " taps; not enough to calculate intervals";
        }

        List<Long> intervals = new ArrayList<>();
        int alternatingPairs = 0;
        for (int i = 1; i < tapSamples.size(); i++) {
            TapSample previous = tapSamples.get(i - 1);
            TapSample current = tapSamples.get(i);
            intervals.add(current.timestampMs - previous.timestampMs);
            if (previous.rightTarget != current.rightTarget) {
                alternatingPairs++;
            }
        }

        double meanInterval = mean(intervals, 0, intervals.size());
        double variance = 0.0;
        for (long interval : intervals) {
            variance += Math.pow(interval - meanInterval, 2);
        }
        double intervalDeviation = Math.sqrt(variance / intervals.size());
        double tapSpatialDeviation = tapSpatialDeviation();
        String fatigue = "not enough intervals to compare pace";
        if (intervals.size() >= 2) {
            int split = intervals.size() / 2;
            double earlyMean = mean(intervals, 0, split);
            double lateMean = mean(intervals, split, intervals.size());
            if (earlyMean > 0.0) {
                double changePercent = ((lateMean - earlyMean) / earlyMean) * 100.0;
                fatigue = String.format(Locale.getDefault(), "late-interval change %+.1f%%", changePercent);
            }
        }
        return String.format(Locale.getDefault(),
                "%d taps; mean interval %.0f ms (SD %.0f ms); alternating pairs %d/%d; tap scatter %s; %s",
                tapSamples.size(), meanInterval, intervalDeviation, alternatingPairs,
                intervals.size(),
                Double.isNaN(tapSpatialDeviation) ? "not available"
                        : String.format(Locale.getDefault(), "%.1f%% of target", tapSpatialDeviation),
                fatigue);
    }

    private double tapSpatialDeviation() {
        double meanX = 0.0;
        double meanY = 0.0;
        int positionedTaps = 0;
        for (TapSample sample : tapSamples) {
            if (sample.positionCaptured) {
                meanX += sample.xOffset;
                meanY += sample.yOffset;
                positionedTaps++;
            }
        }
        if (positionedTaps == 0) {
            return Double.NaN;
        }
        meanX /= positionedTaps;
        meanY /= positionedTaps;

        double varianceX = 0.0;
        double varianceY = 0.0;
        for (TapSample sample : tapSamples) {
            if (sample.positionCaptured) {
                varianceX += Math.pow(sample.xOffset - meanX, 2);
                varianceY += Math.pow(sample.yOffset - meanY, 2);
            }
        }
        return Math.sqrt((varianceX + varianceY) / (2.0 * positionedTaps)) * 100.0;
    }

    private double mean(List<Long> values, int start, int end) {
        if (start >= end) {
            return 0.0;
        }
        double total = 0.0;
        for (int i = start; i < end; i++) {
            total += values.get(i);
        }
        return total / (end - start);
    }

    private static final class TouchSample {
        final float x;
        final float y;
        final float pressure;
        final float size;

        TouchSample(float x, float y, float pressure, float size) {
            this.x = x;
            this.y = y;
            this.pressure = pressure;
            this.size = size;
        }
    }

    private static final class TapSample {
        final long timestampMs;
        final boolean rightTarget;
        final float xOffset;
        final float yOffset;
        final boolean positionCaptured;

        TapSample(long timestampMs, boolean rightTarget, float xOffset, float yOffset,
                  boolean positionCaptured) {
            this.timestampMs = timestampMs;
            this.rightTarget = rightTarget;
            this.xOffset = xOffset;
            this.yOffset = yOffset;
            this.positionCaptured = positionCaptured;
        }
    }
}
