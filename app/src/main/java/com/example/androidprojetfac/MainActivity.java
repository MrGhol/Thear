package com.example.androidprojetfac;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.util.Log;
import android.widget.*;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;

public class MainActivity extends AppCompatActivity {

    EditText input;
    Button runBtn;
    TextView resultText;
    Button settingsBtn;

    Button voiceBtn;

    private static final int REQ_RECORD_AUDIO = 100;

    Button startServiceBtn;
    Button stopServiceBtn;
    private final BroadcastReceiver assistantReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            String message = intent.getStringExtra("message");
            if (message != null) {
                resultText.setText(message);
            }
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);


        input = findViewById(R.id.input);
        runBtn = findViewById(R.id.runBtn);
        settingsBtn = findViewById(R.id.stbtn);
        resultText = findViewById(R.id.resultText);
        voiceBtn = findViewById(R.id.voiceBtn);
        if (checkSelfPermission(android.Manifest.permission.RECORD_AUDIO)
                != PackageManager.PERMISSION_GRANTED) {

            requestPermissions(
                    new String[]{android.Manifest.permission.RECORD_AUDIO},
                    REQ_RECORD_AUDIO
            );
        }

        voiceBtn.setOnClickListener(v -> {
            Log.d("APPDBG", "voiceBtn clicked");
            startVoiceInput();
        });

        runBtn.setOnClickListener(v -> {
            Log.d("APPDBG", "runBtn clicked");
            String text = input.getText().toString().trim();
            if (text.isEmpty()) {
                Toast.makeText(this, "Enter a command", Toast.LENGTH_SHORT).show();
                return;
            }
            sendCommandToService(text);
        });
        settingsBtn.setOnClickListener(v -> {
            Log.d("APPDBG", "settingsBtn clicked");
            Intent intent = new Intent(MainActivity.this, Settings.class);
            startActivity(intent);
        });
        startServiceBtn = findViewById(R.id.startServiceBtn);
        startServiceBtn.setOnClickListener(v -> {
            Log.d("APPDBG", "startServiceBtn clicked");

            Intent serviceIntent = new Intent(MainActivity.this, VoiceAssistantService.class);
            serviceIntent.setAction("ACTION_START_LISTENING");

            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
                startForegroundService(serviceIntent);
            } else {
                startService(serviceIntent);
            }
        });
        stopServiceBtn = findViewById(R.id.stopServiceBtn);
        stopServiceBtn.setOnClickListener(v -> {
            Log.d("APPDBG", "stopServiceBtn clicked");
            Intent serviceIntent = new Intent(MainActivity.this, VoiceAssistantService.class);
            stopService(serviceIntent);
        });
        IntentFilter filter = new IntentFilter("ASSISTANT_UPDATE");
        ContextCompat.registerReceiver(
                this,
                assistantReceiver,
                filter,
                ContextCompat.RECEIVER_NOT_EXPORTED
        );

    }
    private void startVoiceInput() {
        Intent serviceIntent = new Intent(MainActivity.this, VoiceAssistantService.class);
        serviceIntent.setAction("ACTION_START_LISTENING");

        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
            startForegroundService(serviceIntent);
        } else {
            startService(serviceIntent);
        }
    }

    private void sendCommandToService(String text) {
        Intent serviceIntent = new Intent(MainActivity.this, VoiceAssistantService.class);
        serviceIntent.putExtra("command_text", text);

        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
            startForegroundService(serviceIntent);
        } else {
            startService(serviceIntent);
        }
    }

    @Override
    protected void onDestroy() {
        unregisterReceiver(assistantReceiver);
        super.onDestroy();
    }
}