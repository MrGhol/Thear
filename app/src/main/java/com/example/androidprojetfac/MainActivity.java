package com.example.androidprojetfac;

import android.Manifest;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.widget.Button;
import android.widget.EditText;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;

public class MainActivity extends AppCompatActivity {

    private static final int REQ_RECORD_AUDIO = 100;

    private static final String ACTION_START_LISTENING = "ACTION_START_LISTENING";
    private static final String ACTION_START_COMMAND = "ACTION_START_COMMAND";
    private static final String ACTION_ASSISTANT_UPDATE = "ASSISTANT_UPDATE";

    private EditText input;
    private Button runBtn;
    private Button settingsBtn;
    private Button voiceBtn;
    private Button startServiceBtn;
    private Button stopServiceBtn;

    private TextView resultText;
    private TextView statusText;

    private boolean receiverRegistered = false;

    private final BroadcastReceiver assistantReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (intent == null) return;

            String status = intent.getStringExtra("status");
            String message = intent.getStringExtra("message");
            String transcript = intent.getStringExtra("transcript");
            String reply = intent.getStringExtra("reply");
            String action = intent.getStringExtra("action");

            if (hasText(status)) {
                statusText.setText(status);
            }

            if (hasText(transcript) || hasText(reply)) {
                resultText.setText(formatAssistantResult(transcript, reply, action));
            } else if (hasText(message)) {
                resultText.setText(message);
            }
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        bindViews();
        disableTypedCommandPath();
        setupClickListeners();
        registerAssistantReceiver();

        setAssistantUiState("Idle");
        ensureAudioPermission();
    }

    private void bindViews() {
        input = findViewById(R.id.input);
        runBtn = findViewById(R.id.runBtn);
        settingsBtn = findViewById(R.id.stbtn);
        voiceBtn = findViewById(R.id.voiceBtn);
        startServiceBtn = findViewById(R.id.startServiceBtn);
        stopServiceBtn = findViewById(R.id.stopServiceBtn);

        resultText = findViewById(R.id.resultText);
        statusText = findViewById(R.id.statusText);
    }

    private void disableTypedCommandPath() {
        input.setText("");
        input.setHint("Typed commands are disabled in backend audio mode");
        input.setEnabled(false);

        runBtn.setText("Voice commands only");
        runBtn.setEnabled(false);
        runBtn.setAlpha(0.55f);
    }

    private void setupClickListeners() {
        settingsBtn.setOnClickListener(v -> {
            Intent intent = new Intent(MainActivity.this, Settings.class);
            startActivity(intent);
        });

        voiceBtn.setOnClickListener(v -> {
            if (!hasAudioPermission()) {
                requestAudioPermission();
                return;
            }

            setAssistantUiState("Listening");
            startDirectCommandListening();
        });

        startServiceBtn.setOnClickListener(v -> {
            if (!hasAudioPermission()) {
                requestAudioPermission();
                return;
            }

            setAssistantUiState("Listening for a wake word");
            startAssistantListening();
            Toast.makeText(this, "Wake word listening started", Toast.LENGTH_SHORT).show();
        });

        stopServiceBtn.setOnClickListener(v -> {
            stopAssistantService();
            setAssistantUiState("Stopped");
            Toast.makeText(this, "Assistant service stopped", Toast.LENGTH_SHORT).show();
        });
    }

    private void ensureAudioPermission() {
        if (!hasAudioPermission()) {
            requestAudioPermission();
        }
    }

    private boolean hasAudioPermission() {
        return ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED;
    }

    private void requestAudioPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            requestPermissions(
                    new String[]{Manifest.permission.RECORD_AUDIO},
                    REQ_RECORD_AUDIO
            );
        }
    }

    private void startAssistantListening() {
        Intent serviceIntent = new Intent(this, VoiceAssistantService.class);
        serviceIntent.setAction(ACTION_START_LISTENING);
        startAssistantService(serviceIntent);
    }

    private void startDirectCommandListening() {
        Intent serviceIntent = new Intent(this, VoiceAssistantService.class);
        serviceIntent.setAction(ACTION_START_COMMAND);
        startAssistantService(serviceIntent);
    }

    private void startAssistantService(Intent serviceIntent) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            startForegroundService(serviceIntent);
        } else {
            startService(serviceIntent);
        }
    }

    private void stopAssistantService() {
        Intent serviceIntent = new Intent(this, VoiceAssistantService.class);
        stopService(serviceIntent);
    }

    private void setAssistantUiState(String mainStatus) {
        statusText.setText(mainStatus);
    }

    private void registerAssistantReceiver() {
        IntentFilter filter = new IntentFilter(ACTION_ASSISTANT_UPDATE);
        ContextCompat.registerReceiver(
                this,
                assistantReceiver,
                filter,
                ContextCompat.RECEIVER_NOT_EXPORTED
        );
        receiverRegistered = true;
    }

    private static boolean hasText(String value) {
        return value != null && !value.trim().isEmpty();
    }

    private static String formatAssistantResult(String transcript, String reply, String action) {
        StringBuilder builder = new StringBuilder();

        if (hasText(transcript)) {
            builder.append("You: ").append(transcript.trim());
        }

        if (hasText(reply)) {
            if (builder.length() > 0) {
                builder.append("\n\n");
            }
            builder.append("Assistant: ").append(reply.trim());
        }

        if (hasText(action) && !"none".equalsIgnoreCase(action.trim())) {
            builder.append("\n\nAction: ").append(action.trim());
        }

        return builder.toString();
    }

    @Override
    protected void onDestroy() {
        if (receiverRegistered) {
            unregisterReceiver(assistantReceiver);
            receiverRegistered = false;
        }
        super.onDestroy();
    }

    @Override
    public void onRequestPermissionsResult(
            int requestCode,
            @NonNull String[] permissions,
            @NonNull int[] grantResults
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);

        if (requestCode == REQ_RECORD_AUDIO) {
            boolean granted = grantResults.length > 0
                    && grantResults[0] == PackageManager.PERMISSION_GRANTED;

            if (granted) {
                Toast.makeText(this, "Microphone permission granted", Toast.LENGTH_SHORT).show();
            } else {
                Toast.makeText(this, "Microphone permission is required", Toast.LENGTH_LONG).show();
                setAssistantUiState("Permission needed");
            }
        }
    }
}
