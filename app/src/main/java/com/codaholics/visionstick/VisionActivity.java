package com.codaholics.visionstick;

import android.Manifest;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.Matrix;
import android.graphics.RectF;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.speech.tts.TextToSpeech;
import android.util.Log;
import android.widget.ImageButton;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.camera.core.CameraSelector;
import androidx.camera.core.ImageAnalysis;
import androidx.camera.core.ImageProxy;
import androidx.camera.core.Preview;
import androidx.camera.lifecycle.ProcessCameraProvider;
import androidx.camera.view.PreviewView;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;

import com.google.ai.client.generativeai.GenerativeModel;
import com.google.ai.client.generativeai.java.GenerativeModelFutures;
import com.google.ai.client.generativeai.type.Content;
import com.google.ai.client.generativeai.type.GenerateContentResponse;
import com.google.common.util.concurrent.FutureCallback;
import com.google.common.util.concurrent.Futures;
import com.google.common.util.concurrent.ListenableFuture;

import org.tensorflow.lite.support.image.TensorImage;
import org.tensorflow.lite.task.vision.detector.Detection;
import org.tensorflow.lite.task.vision.detector.ObjectDetector;

import java.io.IOException;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Camera screen with two layers of vision:
 *  1. On-device EfficientDet-Lite0 (TFLite) runs continuously and announces nearby obstacles.
 *  2. Gemini describes the whole scene on demand (tap the screen, voice command, or stick button).
 */
public class VisionActivity extends AppCompatActivity {

    public static final String EXTRA_TRIGGER_GEMINI = "TRIGGER_GEMINI";

    private static final String TAG = "Vision";
    private static final int CAMERA_REQUEST_CODE = 10;
    private static final long DETECTION_INTERVAL_MS = 300;
    private static final int MAX_FRAME_WAIT_RETRIES = 20;

    private static final String SCENE_PROMPT =
            "You are the eyes of a blind person walking with a cane. First warn about any hazard or obstacle "
                    + "directly ahead, then briefly describe the scene. Use at most 25 plain spoken words, no lists or symbols.";

    private PreviewView viewFinder;

    private volatile ObjectDetector objectDetector;
    private GenerativeModelFutures geminiModel;
    private final ObstacleAnnouncer obstacleAnnouncer = new ObstacleAnnouncer();

    private TextToSpeech textToSpeech;
    private volatile Bitmap currentFrame;
    private volatile boolean isGeminiProcessing = false;
    private long lastDetectionAt = 0;
    private ExecutorService cameraExecutor;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_vision);

        viewFinder = findViewById(R.id.viewFinder);
        ImageButton btnBack = findViewById(R.id.btnBack);
        btnBack.setOnClickListener(v -> finish());
        viewFinder.setOnClickListener(v -> describeScene(0));

        String apiKey = BuildConfig.GEMINI_API_KEY.trim();
        if (!apiKey.isEmpty()) {
            geminiModel = GenerativeModelFutures.from(new GenerativeModel(BuildConfig.GEMINI_MODEL, apiKey));
        }

        textToSpeech = new TextToSpeech(this, status -> {
            if (status == TextToSpeech.SUCCESS) textToSpeech.setLanguage(Locale.US);
        });

        try {
            ObjectDetector.ObjectDetectorOptions options = ObjectDetector.ObjectDetectorOptions.builder()
                    .setMaxResults(3)
                    .setScoreThreshold(0.4f)
                    .build();
            objectDetector = ObjectDetector.createFromFileAndOptions(this, "model.tflite", options);
        } catch (IOException e) {
            Log.e(TAG, "Could not load TFLite model", e);
        }

        cameraExecutor = Executors.newSingleThreadExecutor();

        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
            startCamera();
        } else {
            ActivityCompat.requestPermissions(this, new String[]{Manifest.permission.CAMERA}, CAMERA_REQUEST_CODE);
        }

        if (getIntent().getBooleanExtra(EXTRA_TRIGGER_GEMINI, false)) {
            mainHandler.postDelayed(() -> describeScene(0), 1500);
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, @NonNull String[] permissions, @NonNull int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode != CAMERA_REQUEST_CODE) return;
        if (grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
            startCamera();
        } else {
            speak("Camera permission is needed for vision.");
            finish();
        }
    }

    private void startCamera() {
        ListenableFuture<ProcessCameraProvider> providerFuture = ProcessCameraProvider.getInstance(this);
        providerFuture.addListener(() -> {
            if (isFinishing() || isDestroyed()) return;
            try {
                ProcessCameraProvider provider = providerFuture.get();

                Preview preview = new Preview.Builder().build();
                preview.setSurfaceProvider(viewFinder.getSurfaceProvider());

                ImageAnalysis analysis = new ImageAnalysis.Builder()
                        .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
                        .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                        .build();
                analysis.setAnalyzer(cameraExecutor, this::analyzeFrame);

                provider.unbindAll();
                provider.bindToLifecycle(this, CameraSelector.DEFAULT_BACK_CAMERA, preview, analysis);
            } catch (ExecutionException | InterruptedException e) {
                Log.e(TAG, "Camera setup failed", e);
            }
        }, ContextCompat.getMainExecutor(this));
    }

    /** Runs on cameraExecutor for every frame. */
    private void analyzeFrame(ImageProxy image) {
        try {
            long now = SystemClock.elapsedRealtime();
            if (now - lastDetectionAt < DETECTION_INTERVAL_MS) return;
            lastDetectionAt = now;

            Bitmap frame = uprightBitmap(image);
            currentFrame = frame;

            ObjectDetector detector = objectDetector;
            if (detector == null || isGeminiProcessing) return;
            List<Detection> detections = detector.detect(TensorImage.fromBitmap(frame));
            announceObstacle(detections, frame.getWidth(), frame.getHeight(), now);
        } catch (Exception e) {
            Log.w(TAG, "Frame analysis failed", e);
        } finally {
            image.close();
        }
    }

    private static Bitmap uprightBitmap(ImageProxy image) {
        Bitmap bitmap = image.toBitmap(); // handles row stride padding
        int rotation = image.getImageInfo().getRotationDegrees();
        if (rotation == 0) return bitmap;
        Matrix matrix = new Matrix();
        matrix.postRotate(rotation);
        return Bitmap.createBitmap(bitmap, 0, 0, bitmap.getWidth(), bitmap.getHeight(), matrix, true);
    }

    private void announceObstacle(List<Detection> detections, int width, int height, long now) {
        float frameArea = (float) width * height;
        for (Detection d : detections) {
            if (d.getCategories().isEmpty()) continue;
            RectF box = d.getBoundingBox();
            String phrase = obstacleAnnouncer.consider(
                    d.getCategories().get(0).getLabel(),
                    d.getCategories().get(0).getScore(),
                    box.centerX() / width,
                    (box.width() * box.height()) / frameArea,
                    now);
            if (phrase != null) {
                runOnUiThread(() -> {
                    // Never talk over a Gemini description.
                    if (textToSpeech != null && !isGeminiProcessing && !textToSpeech.isSpeaking()) speak(phrase);
                });
                return;
            }
        }
    }

    /** Sends the latest frame to Gemini and reads the answer aloud. */
    public void describeScene(int attempt) {
        if (isGeminiProcessing) return;

        if (geminiModel == null) {
            speak("Scene description is not set up. Add a Gemini A P I key to local properties.");
            Toast.makeText(this, "GEMINI_API_KEY missing in local.properties", Toast.LENGTH_LONG).show();
            return;
        }

        Bitmap frame = currentFrame;
        if (frame == null) {
            if (attempt < MAX_FRAME_WAIT_RETRIES) {
                mainHandler.postDelayed(() -> describeScene(attempt + 1), 500);
            } else {
                speak("The camera is not ready.");
            }
            return;
        }

        isGeminiProcessing = true;
        Toast.makeText(this, "Describing scene...", Toast.LENGTH_SHORT).show();
        speak("Looking.");

        Content content = new Content.Builder()
                .addImage(frame)
                .addText(SCENE_PROMPT)
                .build();

        Futures.addCallback(geminiModel.generateContent(content), new FutureCallback<GenerateContentResponse>() {
            @Override
            public void onSuccess(GenerateContentResponse result) {
                isGeminiProcessing = false;
                if (isDestroyed()) return;
                String description = result.getText();
                if (description != null && !description.trim().isEmpty()) {
                    Log.d(TAG, "Gemini: " + description);
                    speak(description.trim());
                } else {
                    speak("I couldn't describe that. Please try again.");
                }
            }

            @Override
            public void onFailure(@NonNull Throwable t) {
                isGeminiProcessing = false;
                Log.e(TAG, "Gemini request failed", t);
                if (isDestroyed()) return;
                Toast.makeText(VisionActivity.this, "Check your internet connection", Toast.LENGTH_LONG).show();
                speak("I couldn't reach the description service. Check the internet connection.");
            }
        }, ContextCompat.getMainExecutor(this));
    }

    private void speak(String text) {
        if (textToSpeech != null && !isDestroyed()) textToSpeech.speak(text, TextToSpeech.QUEUE_FLUSH, null, "vision");
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        mainHandler.removeCallbacksAndMessages(null);
        // Close the detector on the analysis thread so it is never closed mid-inference.
        cameraExecutor.execute(() -> {
            ObjectDetector detector = objectDetector;
            objectDetector = null;
            if (detector != null) detector.close();
        });
        cameraExecutor.shutdown();
        if (textToSpeech != null) {
            textToSpeech.shutdown();
            textToSpeech = null;
        }
    }
}
