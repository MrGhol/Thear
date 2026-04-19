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

    private static final String EXTRA_MESSAGE = "message";
    private static final String EXTRA_COMMAND_TEXT = "command_text";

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

            if (status != null && !status.trim().isEmpty()) {
                statusText.setText(status);
            }

            if (message != null && !message.trim().isEmpty()) {
                resultText.setText(message);
            }
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        bindViews();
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

            setAssistantUiState("Listening (direct)");
            startDirectCommandListening();
        });

        runBtn.setOnClickListener(v -> {
            String text = input.getText().toString().trim();
            if (text.isEmpty()) {
                Toast.makeText(this, "Enter a command", Toast.LENGTH_SHORT).show();
                return;
            }

            setAssistantUiState("Processing");
            sendCommandToService(text);
            input.setText("");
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

    private void sendCommandToService(String text) {
        Intent serviceIntent = new Intent(this, VoiceAssistantService.class);
        serviceIntent.putExtra(EXTRA_COMMAND_TEXT, text);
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