package com.example.visionstick;

import android.Manifest;
import android.annotation.SuppressLint;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothSocket;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import android.speech.tts.TextToSpeech;
import android.telephony.SmsManager;
import android.util.Log;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;
import androidx.cardview.widget.CardView;
import androidx.core.app.ActivityCompat;

import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

public class MainActivity extends AppCompatActivity {

    // *** EMERGENCY CONTACT NUMBER ***
    private static final String EMERGENCY_PHONE = "6374255206";

    private TextView statusText;
    private TextToSpeech textToSpeech;
    private SpeechRecognizer speechRecognizer;
    private Intent speechIntent;
    private boolean isListening = false;

    // --- BLUETOOTH VARS ---
    private BluetoothAdapter bluetoothAdapter;
    private BluetoothSocket mmSocket;
    private InputStream mmInStream;
    private boolean isBtConnected = false;
    private static final UUID BT_MODULE_UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB");

    // --- NAVIGATION RECEIVER ---
    private final BroadcastReceiver navReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if ("NAVIGATION_UPDATE".equals(intent.getAction())) {
                String command = intent.getStringExtra("command");
                if (command != null) {
                    statusText.setText("NAV: " + (command.equals("L") ? "LEFT" : "RIGHT"));
                    sendBluetoothCommand(command);
                }
            }
        }
    };

    @Override
    @SuppressLint("UnspecifiedRegisterReceiverFlag")
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        // 1. STANDARD PERMISSIONS
        String[] permissions = {
                Manifest.permission.RECORD_AUDIO,
                Manifest.permission.CAMERA,
                Manifest.permission.BLUETOOTH,
                Manifest.permission.BLUETOOTH_CONNECT,
                Manifest.permission.BLUETOOTH_SCAN,
                Manifest.permission.SEND_SMS
        };
        ActivityCompat.requestPermissions(this, permissions, 1);

        // 2. SPECIAL PERMISSION: DISPLAY OVER OTHER APPS (Required for Background Launch)
        if (!Settings.canDrawOverlays(this)) {
            Intent intent = new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:" + getPackageName()));
            startActivityForResult(intent, 101);
        }

        // 3. UI Hookup
        statusText = findViewById(R.id.statusText);
        CardView cardVision = findViewById(R.id.cardVision);
        CardView cardNav = findViewById(R.id.cardNav);
        CardView cardSOS = findViewById(R.id.cardSOS);

        statusText.setText("TAP TO CONNECT STICK");

        statusText.setOnClickListener(v -> {
            statusText.setText("RETRYING...");
            connectToVisionStick();
        });

        // 4. Setup Voice
        textToSpeech = new TextToSpeech(this, status -> {
            if (status == TextToSpeech.SUCCESS) {
                textToSpeech.setLanguage(Locale.US);
                connectToVisionStick();
            }
        });

        setupVoiceRecognition();

        // 5. Buttons
        cardVision.setOnClickListener(v -> openVisionMode());
        cardNav.setOnClickListener(v -> speak("Navigation active."));

        // Manual SOS Button
        cardSOS.setOnClickListener(v -> {
            speak("Sending Emergency Alert.");
            sendSOS();
        });

        findViewById(R.id.rootLayout).setOnClickListener(v -> {
            if (!isListening) startListening();
        });

        // --- REGISTER RECEIVER ---
        IntentFilter filter = new IntentFilter("NAVIGATION_UPDATE");
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(navReceiver, filter, Context.RECEIVER_EXPORTED);
        } else {
            registerReceiver(navReceiver, filter);
        }
    }

    // --- BLUETOOTH LOGIC ---
    private void connectToVisionStick() {
        bluetoothAdapter = BluetoothAdapter.getDefaultAdapter();
        if (ActivityCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) {
            return;
        }

        Set<BluetoothDevice> pairedDevices = bluetoothAdapter.getBondedDevices();
        BluetoothDevice visionStick = null;

        for (BluetoothDevice device : pairedDevices) {
            if (device.getName().equals("VisionStick")) {
                visionStick = device;
                break;
            }
        }

        if (visionStick != null) {
            final BluetoothDevice device = visionStick;
            new Thread(() -> {
                try {
                    mmSocket = device.createRfcommSocketToServiceRecord(BT_MODULE_UUID);
                    bluetoothAdapter.cancelDiscovery();
                    mmSocket.connect();
                    successConnection();
                } catch (IOException e) {
                    try {
                        Method m = device.getClass().getMethod("createRfcommSocket", new Class[]{int.class});
                        mmSocket = (BluetoothSocket) m.invoke(device, 1);
                        mmSocket.connect();
                        successConnection();
                    } catch (Exception e2) {
                        runOnUiThread(() -> statusText.setText("CONNECTION FAILED"));
                    }
                }
            }).start();
        } else {
            runOnUiThread(() -> statusText.setText("STICK NOT PAIRED"));
        }
    }

    private void successConnection() {
        try {
            mmInStream = mmSocket.getInputStream();
            isBtConnected = true;
            runOnUiThread(() -> {
                statusText.setText("STICK CONNECTED");
                speak("Connected to Stick.");
            });
            listenForStickCommands();
        } catch (IOException e) { e.printStackTrace(); }
    }

    private void listenForStickCommands() {
        byte[] buffer = new byte[1024];
        int bytes;
        while (isBtConnected) {
            try {
                if (mmInStream.available() > 0) {
                    bytes = mmInStream.read(buffer);
                    String readMessage = new String(buffer, 0, bytes).trim();

                    // --- COMMAND 1: VISION TRIGGER ---
                    if (readMessage.contains("SCAN")) {
                        runOnUiThread(() -> {
                            speak("Opening Vision.");
                            triggerGeminiVision();
                        });
                        Thread.sleep(2000);
                    }

                    // --- COMMAND 2: SOS TRIGGER ---
                    if (readMessage.contains("SOS")) {
                        runOnUiThread(() -> {
                            statusText.setText("EMERGENCY ALERT!");
                            speak("Fall Detected. Sending Alert.");
                            sendSOS();
                        });
                        Thread.sleep(5000);
                    }
                }
            } catch (Exception e) {
                isBtConnected = false;
                break;
            }
        }
    }

    // --- CRITICAL FIX: FORCE BACKGROUND LAUNCH ---
    private void triggerGeminiVision() {
        Intent intent = new Intent(this, VisionActivity.class);
        intent.putExtra("TRIGGER_GEMINI", true);

        // THESE FLAGS ARE MANDATORY FOR BACKGROUND LAUNCH
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);

        startActivity(intent);
    }

    private void sendSOS() {
        if (ActivityCompat.checkSelfPermission(this, Manifest.permission.SEND_SMS) == PackageManager.PERMISSION_GRANTED) {
            try {
                SmsManager smsManager = SmsManager.getDefault();
                String message = "EMERGENCY: User has fallen and needs help. Location unavailable (Demo).";
                smsManager.sendTextMessage(EMERGENCY_PHONE, null, message, null, null);
                Toast.makeText(this, "SOS Sent!", Toast.LENGTH_LONG).show();
            } catch (Exception e) {
                Toast.makeText(this, "SMS Failed", Toast.LENGTH_SHORT).show();
            }
        } else {
            speak("SMS Permission needed.");
            ActivityCompat.requestPermissions(this, new String[]{Manifest.permission.SEND_SMS}, 1);
        }
    }

    private void sendBluetoothCommand(String cmd) {
        if (isBtConnected && mmSocket != null) {
            try {
                mmSocket.getOutputStream().write(cmd.getBytes());
            } catch (IOException e) { }
        }
    }

    private void openVisionMode() {
        // Just open activity normally without auto-trigger flag
        Intent intent = new Intent(this, VisionActivity.class);
        startActivity(intent);
    }

    private void setupVoiceRecognition() {
        speechRecognizer = SpeechRecognizer.createSpeechRecognizer(this);
        speechIntent = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
        speechIntent.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
        speechIntent.putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault());
        speechRecognizer.setRecognitionListener(new RecognitionListener() {
            @Override public void onReadyForSpeech(Bundle params) { statusText.setText("LISTENING..."); isListening = true; }
            @Override public void onEndOfSpeech() { statusText.setText("PROCESSING..."); isListening = false; }
            @Override public void onError(int error) { statusText.setText("TAP TO SPEAK"); isListening = false; }
            @Override public void onResults(Bundle results) {
                isListening = false;
                ArrayList<String> matches = results.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
                if (matches != null && !matches.isEmpty()) processCommand(matches.get(0).toLowerCase());
                else statusText.setText("STICK CONNECTED");
            }
            @Override public void onBeginningOfSpeech() {} @Override public void onRmsChanged(float rmsdB) {}
            @Override public void onBufferReceived(byte[] buffer) {} @Override public void onPartialResults(Bundle partialResults) {}
            @Override public void onEvent(int eventType, Bundle params) {}
        });
    }

    private void startListening() {
        if (speechRecognizer != null) {
            if (textToSpeech != null) textToSpeech.stop();
            speechRecognizer.startListening(speechIntent);
        }
    }

    private void processCommand(String command) {
        statusText.setText("CMD: " + command.toUpperCase());
        if (command.contains("what") || command.contains("describe")) {
            triggerGeminiVision();
        } else if (command.contains("vision")) {
            openVisionMode();
        } else {
            speak("Unknown command.");
        }
    }

    private void speak(String text) {
        if (textToSpeech != null) textToSpeech.speak(text, TextToSpeech.QUEUE_FLUSH, null, null);
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        try { unregisterReceiver(navReceiver); } catch(Exception e){}
        try { if (mmSocket != null) mmSocket.close(); } catch (IOException e) {}
        if (speechRecognizer != null) speechRecognizer.destroy();
        if (textToSpeech != null) textToSpeech.shutdown();
    }
}