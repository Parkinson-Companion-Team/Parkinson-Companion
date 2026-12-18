package com.susmita.parkicompanion.assessment;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.os.Bundle;
import android.view.View;
import android.widget.Button;
import android.widget.ProgressBar;
import android.widget.TextView;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AppCompatActivity;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.susmita.parkicompanion.R;
import com.susmita.parkicompanion.network.ApiClient;
import com.susmita.parkicompanion.view.DrawView;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;

import okhttp3.Call;
import okhttp3.MediaType;
import okhttp3.MultipartBody;
import okhttp3.Request;
import okhttp3.Response;

public class HandwritingTestActivity extends AppCompatActivity {

    private static final int MAX_IMAGE_DIMENSION = 2048;

    private DrawView drawView;
    private Button submitButton;
    private Button clearButton;
    private Button uploadImageButton;
    private ProgressBar progressBar;
    private TextView resultText;
    private String testType;
    private ActivityResultLauncher<String> imagePicker;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        imagePicker = registerForActivityResult(
                new ActivityResultContracts.GetContent(),
                uri -> {
                    if (uri != null) {
                        loadPicture(uri);
                    }
                }
        );
        setContentView(R.layout.activity_handwriting_test);

        testType = getIntent().getStringExtra("test_type");
        if (!"meander".equals(testType)) {
            testType = "spiral";
        }
        drawView = findViewById(R.id.drawView);
        clearButton = findViewById(R.id.btnClearDrawing);
        uploadImageButton = findViewById(R.id.btnUploadPicture);
        submitButton = findViewById(R.id.btnSubmitDrawing);
        progressBar = findViewById(R.id.progressDrawing);
        resultText = findViewById(R.id.tvDrawingResult);

        clearButton.setOnClickListener(v -> {
            drawView.clear();
            resultText.setText("");
        });
        uploadImageButton.setOnClickListener(v -> imagePicker.launch("image/*"));
        submitButton.setOnClickListener(v -> submitDrawing());
    }

    private void loadPicture(Uri uri) {
        setControlsEnabled(false);
        progressBar.setVisibility(View.VISIBLE);
        resultText.setText("Loading picture...");

        new Thread(() -> {
            Bitmap bitmap = null;
            IOException loadError = null;
            try {
                bitmap = decodePicture(uri);
            } catch (IOException error) {
                loadError = error;
            }

            Bitmap loadedBitmap = bitmap;
            IOException error = loadError;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) {
                    if (loadedBitmap != null) {
                        loadedBitmap.recycle();
                    }
                    return;
                }

                setControlsEnabled(true);
                progressBar.setVisibility(View.GONE);
                if (error != null || loadedBitmap == null) {
                    resultText.setText("Could not load that picture. Choose another image.");
                    return;
                }

                drawView.setImportedImage(loadedBitmap);
                resultText.setText("Picture loaded. Submit when ready.");
            });
        }, "handwriting-image-loader").start();
    }

    private Bitmap decodePicture(Uri uri) throws IOException {
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        try (InputStream input = getContentResolver().openInputStream(uri)) {
            if (input == null) {
                throw new IOException("Unable to open selected picture");
            }
            BitmapFactory.decodeStream(input, null, bounds);
        }

        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
            throw new IOException("Selected file is not a supported image");
        }

        int sampleSize = 1;
        while (Math.max(bounds.outWidth / sampleSize, bounds.outHeight / sampleSize) > MAX_IMAGE_DIMENSION) {
            sampleSize *= 2;
        }

        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inSampleSize = sampleSize;
        try (InputStream input = getContentResolver().openInputStream(uri)) {
            if (input == null) {
                throw new IOException("Unable to open selected picture");
            }
            Bitmap bitmap = BitmapFactory.decodeStream(input, null, options);
            if (bitmap == null) {
                throw new IOException("Selected file is not a supported image");
            }
            return bitmap;
        }
    }

    private void setControlsEnabled(boolean enabled) {
        clearButton.setEnabled(enabled);
        uploadImageButton.setEnabled(enabled);
        submitButton.setEnabled(enabled);
    }

    private void submitDrawing() {
        if (drawView.isEmpty()) {
            resultText.setText("Draw something or upload a picture before submitting.");
            return;
        }

        setControlsEnabled(false);
        progressBar.setVisibility(View.VISIBLE);
        resultText.setText("Uploading...");
        File drawingFile = new File(getCacheDir(), "drawing.png");
        try {
            Bitmap bitmap = drawView.export();
            try (FileOutputStream output = new FileOutputStream(drawingFile)) {
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, output);
            }
            bitmap.recycle();
        } catch (IOException error) {
            showError("Could not save drawing.");
            return;
        }

        ApiClient.ensureToken(this, new ApiClient.TokenCallback() {
            @Override
            public void onToken(String token) {
                uploadDrawing(drawingFile, token);
            }

            @Override
            public void onFailure(IOException error) {
                drawingFile.delete();
                showError("Can't reach server");
            }
        });
    }

    private void uploadDrawing(File drawingFile, String token) {
        Request request = ApiClient.authenticatedRequest("/writing-test/analyze/", token)
                .post(new MultipartBody.Builder()
                        .setType(MultipartBody.FORM)
                        .addFormDataPart("test_type", testType)
                        .addFormDataPart("uploaded_file", "drawing.png",
                                okhttp3.RequestBody.create(MediaType.parse("image/png"), drawingFile))
                        .build())
                .build();
        ApiClient.client().newCall(request).enqueue(new okhttp3.Callback() {
            @Override
            public void onFailure(Call call, IOException error) {
                drawingFile.delete();
                showError("Can't reach server");
            }

            @Override
            public void onResponse(Call call, Response response) throws IOException {
                try (Response ignored = response) {
                    String body = response.body() == null ? "" : response.body().string();
                    drawingFile.delete();
                    if (!response.isSuccessful()) {
                        String message = "Upload failed";
                        if (!body.isEmpty()) {
                            JsonObject errorBody = JsonParser.parseString(body).getAsJsonObject();
                            if (errorBody.has("error")) {
                                message = errorBody.get("error").getAsString();
                            }
                        }
                        showError(message);
                        return;
                    }
                    JsonObject data = JsonParser.parseString(body).getAsJsonObject()
                            .getAsJsonObject("data");
                    showResult("Stability score: " + data.get("stability_score").getAsString());
                }
            }
        });
    }

    private void showResult(String message) {
        runOnUiThread(() -> {
            setControlsEnabled(true);
            progressBar.setVisibility(View.GONE);
            resultText.setText(message);
        });
    }

    private void showError(String message) {
        runOnUiThread(() -> {
            setControlsEnabled(true);
            progressBar.setVisibility(View.GONE);
            resultText.setText(message);
        });
    }
}
