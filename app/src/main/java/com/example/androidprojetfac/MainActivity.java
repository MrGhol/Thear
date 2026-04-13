package com.example.androidprojetfac;

import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Bundle;
import android.speech.RecognizerIntent;
import android.speech.tts.TextToSpeech;
import android.widget.*;
import androidx.appcompat.app.AppCompatActivity;

import java.util.ArrayList;
import java.util.Locale;

public class MainActivity extends AppCompatActivity {

    EditText input;
    Button runBtn;
    TextView resultText;
    Button settingsBtn;

    Button voiceBtn;

    private static final int REQ_RECORD_AUDIO = 100;
    private static final int REQ_SPEECH = 101;

    Button startServiceBtn;
    Button stopServiceBtn;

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

        voiceBtn.setOnClickListener(v -> startVoiceInput());

        runBtn.setOnClickListener(v -> {
            String text = input.getText().toString().trim();
            if (text.isEmpty()) {
                Toast.makeText(this, "Enter a command", Toast.LENGTH_SHORT).show();
                return;
            }
            sendCommandToService(text);
        });
        settingsBtn.setOnClickListener(v -> {
            Intent intent = new Intent(MainActivity.this, Settings.class);
            startActivity(intent);
        });
        startServiceBtn = findViewById(R.id.startServiceBtn);
        startServiceBtn.setOnClickListener(v -> {
            Intent serviceIntent = new Intent(MainActivity.this, VoiceAssistantService.class);

            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
                startForegroundService(serviceIntent);
            } else {
                startService(serviceIntent);
            }
        });
        stopServiceBtn = findViewById(R.id.stopServiceBtn);
        stopServiceBtn.setOnClickListener(v -> {
            Intent serviceIntent = new Intent(MainActivity.this, VoiceAssistantService.class);
            stopService(serviceIntent);
        });
    }
    private void startVoiceInput() {
        Intent intent = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
        intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
        intent.putExtra(RecognizerIntent.EXTRA_PROMPT, "Speak now");

        try {
            startActivityForResult(intent, REQ_SPEECH);
        } catch (Exception e) {
            Toast.makeText(this, "Voice not supported", Toast.LENGTH_SHORT).show();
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
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);

        if (requestCode == REQ_SPEECH && resultCode == RESULT_OK && data != null) {

            ArrayList<String> result =
                    data.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS);

            if (result != null && !result.isEmpty()) {
                String spokenText = result.get(0);

                input.setText(spokenText);
                sendCommandToService(spokenText);
            }
        }
    }
    @Override
    protected void onDestroy() {
        super.onDestroy();
    }
}