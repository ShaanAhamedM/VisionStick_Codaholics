package com.codaholics.visionstick;

import android.Manifest;
import android.annotation.SuppressLint;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothManager;
import android.bluetooth.BluetoothSocket;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.location.Location;
import android.location.LocationManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.CancellationSignal;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import android.speech.tts.TextToSpeech;
import android.telephony.SmsManager;
import android.text.InputType;
import android.util.Log;
import android.widget.EditText;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.cardview.widget.CardView;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;
import androidx.core.location.LocationManagerCompat;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Home screen. Owns the Bluetooth link to the stick (ESP32), voice commands,
 * navigation relay and the SOS flow.
 *
 * Stick -> phone: "SCAN" (button press, describe the scene), "SOS" (fall detected, countdown expired)
 * Phone -> stick: "L" / "R" (upcoming turn from Google Maps)
 */
public class MainActivity extends AppCompatActivity {

    private static final String TAG = "VisionStick";
    private static final String STICK_NAME = "VisionStick";
    private static final UUID SPP_UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB");

    private static final int REQ_PERMISSIONS = 1;
    private static final String PREFS = "visionstick";
    private static final String PREF_EMERGENCY_PHONE = "emergency_phone";
    private static final String PREF_OVERLAY_ASKED = "overlay_asked";

    private TextView statusText;
    private TextToSpeech textToSpeech;
    private SpeechRecognizer speechRecognizer;
    private Intent speechIntent;
    private boolean isListening = false;

    private BluetoothAdapter bluetoothAdapter;
    private volatile BluetoothSocket socket;
    private volatile boolean isBtConnected = false;
    private volatile boolean isConnecting = false;
    private volatile boolean isDestroyedFlag = false;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    private final BroadcastReceiver navReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            String command = intent.getStringExtra(MapsListener.EXTRA_COMMAND);
            if (command == null) return;
            boolean left = NavParser.LEFT.equals(command);
            statusText.setText(left ? "NAV: LEFT" : "NAV: RIGHT");
            speak(left ? "Turn left ahead." : "Turn right ahead.");
            sendBluetoothCommand(command);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        statusText = findViewById(R.id.statusText);
        CardView cardVision = findViewById(R.id.cardVision);
        CardView cardNav = findViewById(R.id.cardNav);
        CardView cardSOS = findViewById(R.id.cardSOS);

        statusText.setText("TAP TO CONNECT STICK");
        statusText.setOnClickListener(v -> connectToVisionStick());
        findViewById(R.id.btnBluetooth).setOnClickListener(v -> connectToVisionStick());

        cardVision.setOnClickListener(v -> openVisionMode(false));
        cardNav.setOnClickListener(v -> startNavigationMode());
        cardSOS.setOnClickListener(v -> {
            speak("Sending emergency alert.");
            sendSOS();
        });
        cardSOS.setOnLongClickListener(v -> {
            showEmergencyContactDialog();
            return true;
        });
        findViewById(R.id.rootLayout).setOnClickListener(v -> {
            if (!isListening) startListening();
        });

        textToSpeech = new TextToSpeech(this, status -> {
            if (status == TextToSpeech.SUCCESS) {
                textToSpeech.setLanguage(Locale.US);
                connectToVisionStick();
            }
        });

        setupVoiceRecognition();

        ContextCompat.registerReceiver(this, navReceiver,
                new IntentFilter(MapsListener.ACTION_NAVIGATION_UPDATE),
                ContextCompat.RECEIVER_NOT_EXPORTED);

        if (!requestRuntimePermissions()) maybeAskForOverlayPermission();
    }

    // ---------------------------------------------------------------- Permissions

    /** @return true if a permission dialog was shown. */
    private boolean requestRuntimePermissions() {
        List<String> needed = new ArrayList<>();
        needed.add(Manifest.permission.RECORD_AUDIO);
        needed.add(Manifest.permission.CAMERA);
        needed.add(Manifest.permission.SEND_SMS);
        needed.add(Manifest.permission.ACCESS_FINE_LOCATION);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            needed.add(Manifest.permission.BLUETOOTH_CONNECT);
            needed.add(Manifest.permission.BLUETOOTH_SCAN);
        }
        List<String> missing = new ArrayList<>();
        for (String p : needed) {
            if (!hasPermission(p)) missing.add(p);
        }
        if (missing.isEmpty()) return false;
        ActivityCompat.requestPermissions(this, missing.toArray(new String[0]), REQ_PERMISSIONS);
        return true;
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, @NonNull String[] permissions, @NonNull int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode != REQ_PERMISSIONS) return;
        if (!isBtConnected) connectToVisionStick();
        maybeAskForOverlayPermission();
    }

    /** Lets the stick's button open the camera even while the app is in the background. */
    private void maybeAskForOverlayPermission() {
        SharedPreferences prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        if (Settings.canDrawOverlays(this) || prefs.getBoolean(PREF_OVERLAY_ASKED, false)) return;
        prefs.edit().putBoolean(PREF_OVERLAY_ASKED, true).apply();
        startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:" + getPackageName())));
    }

    private boolean hasPermission(String permission) {
        return ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED;
    }

    private boolean hasBluetoothPermission() {
        return Build.VERSION.SDK_INT < Build.VERSION_CODES.S || hasPermission(Manifest.permission.BLUETOOTH_CONNECT);
    }

    // ---------------------------------------------------------------- Bluetooth

    @SuppressLint("MissingPermission") // checked by hasBluetoothPermission()
    private void connectToVisionStick() {
        if (isBtConnected || isConnecting) return;

        BluetoothManager manager = getSystemService(BluetoothManager.class);
        bluetoothAdapter = manager == null ? null : manager.getAdapter();
        if (bluetoothAdapter == null) {
            setStatus("NO BLUETOOTH ON THIS PHONE");
            return;
        }
        if (!hasBluetoothPermission()) {
            setStatus("BLUETOOTH PERMISSION NEEDED");
            return;
        }
        if (!bluetoothAdapter.isEnabled()) {
            setStatus("TURN ON BLUETOOTH");
            speak("Please turn on Bluetooth.");
            return;
        }

        BluetoothDevice stick = null;
        Set<BluetoothDevice> paired = bluetoothAdapter.getBondedDevices();
        if (paired != null) {
            for (BluetoothDevice device : paired) {
                if (STICK_NAME.equals(device.getName())) {
                    stick = device;
                    break;
                }
            }
        }
        if (stick == null) {
            setStatus("STICK NOT PAIRED");
            speak("Pair the Vision Stick in Bluetooth settings first.");
            return;
        }

        isConnecting = true;
        setStatus("CONNECTING...");
        final BluetoothDevice device = stick;
        new Thread(() -> {
            BluetoothSocket s = openSocket(device);
            isConnecting = false;
            if (isDestroyedFlag) {
                if (s != null) try { s.close(); } catch (IOException ignored) { }
                return;
            }
            if (s == null) {
                setStatus("CONNECTION FAILED - TAP TO RETRY");
                return;
            }
            socket = s;
            isBtConnected = true;
            runOnUiThread(() -> {
                statusText.setText("STICK CONNECTED");
                speak("Connected to stick.");
            });
            listenForStickCommands(s);
        }, "stick-connect").start();
    }

    @SuppressLint("MissingPermission")
    private BluetoothSocket openSocket(BluetoothDevice device) {
        // cancelDiscovery() needs BLUETOOTH_SCAN on Android 12+; it only speeds things up, so skip it without.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S || hasPermission(Manifest.permission.BLUETOOTH_SCAN)) {
            try { bluetoothAdapter.cancelDiscovery(); } catch (SecurityException ignored) { }
        }
        try {
            BluetoothSocket s = device.createRfcommSocketToServiceRecord(SPP_UUID);
            s.connect();
            return s;
        } catch (IOException | SecurityException first) {
            // Some ESP32 / phone combinations only accept the legacy channel-1 socket.
            try {
                Method m = device.getClass().getMethod("createRfcommSocket", int.class);
                BluetoothSocket s = (BluetoothSocket) m.invoke(device, 1);
                s.connect();
                return s;
            } catch (Exception second) {
                Log.w(TAG, "Bluetooth connect failed", second);
                return null;
            }
        }
    }

    /** Runs on the connect thread until the link drops. */
    private void listenForStickCommands(BluetoothSocket s) {
        byte[] buffer = new byte[256];
        StringBuilder pending = new StringBuilder();
        try {
            InputStream in = s.getInputStream();
            while (isBtConnected) {
                int n = in.read(buffer); // blocks until data arrives
                if (n < 0) break;
                pending.append(new String(buffer, 0, n, StandardCharsets.US_ASCII));

                int newline;
                while ((newline = pending.indexOf("\n")) >= 0) {
                    String line = pending.substring(0, newline).trim();
                    pending.delete(0, newline + 1);
                    handleStickMessage(line);
                }
                if (pending.length() > 512) pending.setLength(0);
            }
        } catch (IOException e) {
            Log.i(TAG, "Bluetooth link closed: " + e.getMessage());
        }
        disconnect();
        if (!isDestroyedFlag) setStatus("STICK DISCONNECTED - TAP TO RECONNECT");
    }

    private void handleStickMessage(String message) {
        if (message.contains("SCAN")) {
            runOnUiThread(() -> {
                speak("Opening vision.");
                openVisionMode(true);
            });
        } else if (message.contains("SOS")) {
            runOnUiThread(() -> {
                statusText.setText("EMERGENCY ALERT!");
                speak("Fall detected. Sending alert.");
                sendSOS();
            });
        }
    }

    private void sendBluetoothCommand(String cmd) {
        BluetoothSocket s = socket;
        if (!isBtConnected || s == null) return;
        new Thread(() -> {
            try {
                OutputStream out = s.getOutputStream();
                out.write(cmd.getBytes(StandardCharsets.US_ASCII));
                out.flush();
            } catch (IOException e) {
                Log.w(TAG, "Bluetooth write failed", e);
            }
        }, "stick-write").start();
    }

    private void disconnect() {
        isBtConnected = false;
        BluetoothSocket s = socket;
        socket = null;
        if (s != null) {
            try { s.close(); } catch (IOException ignored) { }
        }
    }

    // ---------------------------------------------------------------- Vision & navigation

    private void openVisionMode(boolean describeImmediately) {
        Intent intent = new Intent(this, VisionActivity.class);
        if (describeImmediately) {
            intent.putExtra(VisionActivity.EXTRA_TRIGGER_GEMINI, true);
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        }
        startActivity(intent);
    }

    private void startNavigationMode() {
        if (!isNotificationAccessGranted()) {
            speak("Allow notification access for Vision Stick, so I can read Google Maps directions.");
            startActivity(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS));
            return;
        }
        speak("Navigation ready. Start directions in Google Maps, and the stick will signal each turn.");
        Intent maps = getPackageManager().getLaunchIntentForPackage("com.google.android.apps.maps");
        if (maps != null) startActivity(maps);
    }

    private boolean isNotificationAccessGranted() {
        String enabled = Settings.Secure.getString(getContentResolver(), "enabled_notification_listeners");
        if (enabled == null) return false;
        ComponentName me = new ComponentName(this, MapsListener.class);
        for (String entry : enabled.split(":")) {
            ComponentName cn = ComponentName.unflattenFromString(entry);
            if (me.equals(cn)) return true;
        }
        return false;
    }

    // ---------------------------------------------------------------- SOS

    private String getEmergencyPhone() {
        String saved = getSharedPreferences(PREFS, MODE_PRIVATE).getString(PREF_EMERGENCY_PHONE, null);
        String phone = SosMessage.normalizePhone(saved);
        return phone != null ? phone : SosMessage.normalizePhone(BuildConfig.EMERGENCY_PHONE);
    }

    private void showEmergencyContactDialog() {
        EditText input = new EditText(this);
        input.setInputType(InputType.TYPE_CLASS_PHONE);
        input.setHint("+91XXXXXXXXXX");
        String current = getEmergencyPhone();
        if (current != null) input.setText(current);

        new AlertDialog.Builder(this)
                .setTitle("Emergency contact")
                .setMessage("SOS texts with your location are sent to this number.")
                .setView(input)
                .setPositiveButton("Save", (d, w) -> {
                    String phone = SosMessage.normalizePhone(input.getText().toString());
                    if (phone == null) {
                        Toast.makeText(this, "Invalid number", Toast.LENGTH_SHORT).show();
                        return;
                    }
                    getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                            .putString(PREF_EMERGENCY_PHONE, phone).apply();
                    speak("Emergency contact saved.");
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void sendSOS() {
        String phone = getEmergencyPhone();
        if (phone == null) {
            speak("No emergency contact set. Long press the S O S button to add one.");
            Toast.makeText(this, "Long-press SOS to set an emergency contact", Toast.LENGTH_LONG).show();
            return;
        }
        if (!hasPermission(Manifest.permission.SEND_SMS)) {
            speak("S M S permission needed.");
            ActivityCompat.requestPermissions(this, new String[]{Manifest.permission.SEND_SMS}, REQ_PERMISSIONS);
            return;
        }

        Toast.makeText(this, "Getting location for SOS...", Toast.LENGTH_SHORT).show();
        getFreshLocation(location -> sendSosSms(phone, location));
    }

    private void sendSosSms(String phone, Location location) {
        String message = location == null
                ? SosMessage.build(null, null)
                : SosMessage.build(location.getLatitude(), location.getLongitude());
        try {
            SmsManager sms = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
                    ? getSystemService(SmsManager.class)
                    : SmsManager.getDefault();
            sms.sendMultipartTextMessage(phone, null, sms.divideMessage(message), null, null);
            Toast.makeText(this, "SOS sent", Toast.LENGTH_LONG).show();
        } catch (Exception e) {
            Log.e(TAG, "SOS SMS failed", e);
            speak("Could not send the emergency message.");
            Toast.makeText(this, "SMS failed", Toast.LENGTH_SHORT).show();
        }
    }

    private interface LocationCallback { void onLocation(Location location); }

    private static final long SOS_LOCATION_TIMEOUT_MS = 8000;

    /**
     * Asks for a current fix (up to 8 s) so the SOS isn't sent with a stale location,
     * then falls back to the most recent known location. Always calls back exactly once.
     */
    @SuppressLint("MissingPermission") // checked below
    private void getFreshLocation(LocationCallback callback) {
        Location lastKnown = getLastKnownLocation();
        LocationManager lm = getSystemService(LocationManager.class);
        boolean permitted = hasPermission(Manifest.permission.ACCESS_FINE_LOCATION)
                || hasPermission(Manifest.permission.ACCESS_COARSE_LOCATION);
        String provider = lm == null ? null
                : lm.isProviderEnabled(LocationManager.GPS_PROVIDER) ? LocationManager.GPS_PROVIDER
                : lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER) ? LocationManager.NETWORK_PROVIDER
                : null;
        if (!permitted || provider == null) {
            callback.onLocation(lastKnown);
            return;
        }

        AtomicBoolean done = new AtomicBoolean(false);
        CancellationSignal cancel = new CancellationSignal();
        Runnable timeout = () -> {
            if (done.compareAndSet(false, true)) {
                cancel.cancel();
                callback.onLocation(lastKnown);
            }
        };
        mainHandler.postDelayed(timeout, SOS_LOCATION_TIMEOUT_MS);
        LocationManagerCompat.getCurrentLocation(lm, provider, cancel, ContextCompat.getMainExecutor(this), location -> {
            if (done.compareAndSet(false, true)) {
                mainHandler.removeCallbacks(timeout);
                callback.onLocation(location != null ? location : lastKnown);
            }
        });
    }

    @SuppressLint("MissingPermission") // checked below
    private Location getLastKnownLocation() {
        if (!hasPermission(Manifest.permission.ACCESS_FINE_LOCATION)
                && !hasPermission(Manifest.permission.ACCESS_COARSE_LOCATION)) return null;
        LocationManager lm = getSystemService(LocationManager.class);
        if (lm == null) return null;
        Location best = null;
        for (String provider : lm.getProviders(true)) {
            Location l = lm.getLastKnownLocation(provider);
            if (l != null && (best == null || l.getTime() > best.getTime())) best = l;
        }
        return best;
    }

    // ---------------------------------------------------------------- Voice

    private void setupVoiceRecognition() {
        if (!SpeechRecognizer.isRecognitionAvailable(this)) return;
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
                if (matches != null && !matches.isEmpty()) processCommand(matches.get(0).toLowerCase(Locale.ROOT));
                else statusText.setText(isBtConnected ? "STICK CONNECTED" : "TAP TO SPEAK");
            }
            @Override public void onBeginningOfSpeech() { }
            @Override public void onRmsChanged(float rmsdB) { }
            @Override public void onBufferReceived(byte[] buffer) { }
            @Override public void onPartialResults(Bundle partialResults) { }
            @Override public void onEvent(int eventType, Bundle params) { }
        });
    }

    private void startListening() {
        if (speechRecognizer == null) {
            speak("Voice recognition is not available on this phone.");
            return;
        }
        if (!hasPermission(Manifest.permission.RECORD_AUDIO)) {
            ActivityCompat.requestPermissions(this, new String[]{Manifest.permission.RECORD_AUDIO}, REQ_PERMISSIONS);
            return;
        }
        if (textToSpeech != null) textToSpeech.stop();
        speechRecognizer.startListening(speechIntent);
    }

    private void processCommand(String command) {
        statusText.setText("CMD: " + command.toUpperCase(Locale.ROOT));
        if (command.contains("help") || command.contains("emergency") || command.contains("sos")) {
            speak("Sending emergency alert.");
            sendSOS();
        } else if (command.contains("what") || command.contains("describe") || command.contains("look")) {
            openVisionMode(true);
        } else if (command.contains("vision") || command.contains("camera")) {
            openVisionMode(false);
        } else if (command.contains("navigat") || command.contains("direction")) {
            startNavigationMode();
        } else if (command.contains("connect")) {
            connectToVisionStick();
        } else {
            speak("Sorry, I didn't catch that. Try: what's in front of me, navigate, or help.");
        }
    }

    // ---------------------------------------------------------------- Helpers

    private void setStatus(String text) {
        runOnUiThread(() -> statusText.setText(text));
    }

    private void speak(String text) {
        if (textToSpeech != null && !isDestroyedFlag) textToSpeech.speak(text, TextToSpeech.QUEUE_FLUSH, null, null);
    }

    @Override
    protected void onDestroy() {
        isDestroyedFlag = true;
        super.onDestroy();
        mainHandler.removeCallbacksAndMessages(null);
        try { unregisterReceiver(navReceiver); } catch (IllegalArgumentException ignored) { }
        disconnect();
        if (speechRecognizer != null) speechRecognizer.destroy();
        if (textToSpeech != null) {
            textToSpeech.shutdown();
            textToSpeech = null;
        }
    }
}
