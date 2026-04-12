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



    private TextToSpeech tts;
    private boolean ttsReady = false;
    private static final int REQ_RECORD_AUDIO = 100;
    private static final int REQ_SPEECH = 101;

    private boolean isRequestInProgress = false;
    Button startServiceBtn;
    Button stopServiceBtn;
    private AssistantCore assistantCore;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        assistantCore = new AssistantCore(this);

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

        runBtn.setOnClickListener(v -> sendToLLM());
        settingsBtn.setOnClickListener(v -> {
            Intent intent = new Intent(MainActivity.this, Settings.class);
            startActivity(intent);
        });
        tts = new TextToSpeech(this, status -> {
            if (status == TextToSpeech.SUCCESS) {
                int result = tts.setLanguage(Locale.US);

                if (result == TextToSpeech.LANG_MISSING_DATA ||
                        result == TextToSpeech.LANG_NOT_SUPPORTED) {
                    ttsReady = false;
                } else {

                    if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.LOLLIPOP) {
                        android.media.AudioAttributes attrs = new android.media.AudioAttributes.Builder()
                                .setUsage(android.media.AudioAttributes.USAGE_ASSISTANT)
                                .setContentType(android.media.AudioAttributes.CONTENT_TYPE_SPEECH)
                                .build();

                        tts.setAudioAttributes(attrs);

                        for (android.speech.tts.Voice voice : tts.getVoices()) {
                            android.util.Log.d("TTS", "Voice: " + voice.getName() + " | " + voice.getLocale());

                            if (voice.getLocale().toString().equals("en_US")
                                    && !voice.isNetworkConnectionRequired()
                                    && voice.getQuality() >= android.speech.tts.Voice.QUALITY_NORMAL) {

                                tts.setVoice(voice);
                                break;
                            }
                        }
                    }

                    tts.setSpeechRate(0.92f);
                    tts.setPitch(0.9f);
                    ttsReady = true;
                }
            } else {
                ttsReady = false;
            }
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
                sendToLLM();
            }
        }
    }
    private void setRequestInProgress(boolean inProgress) {
        isRequestInProgress = inProgress;
        runBtn.setEnabled(!inProgress);
        voiceBtn.setEnabled(!inProgress);
    }
    private void sendToLLM() {
        if (isRequestInProgress) return;
        setRequestInProgress(true);

        String cmd = input.getText().toString().trim();

        if (cmd.isEmpty()) {
            setRequestInProgress(false);
            Toast.makeText(this, "Enter a command", Toast.LENGTH_SHORT).show();
            return;
        }

        resultText.setText("Thinking...");

        assistantCore.process(cmd, new AssistantCore.AssistantCallback() {
            @Override
            public void onSuccess(AssistantCore.AssistantResult result) {
                runOnUiThread(() -> {
                    setRequestInProgress(false);

                    resultText.setText(result.message);

                    if (!result.action.equals("unknown")) {
                        speakFromResultText();
                    }

                    executeAction(result.action, result.value);
                });
            }

            @Override
            public void onError(String error) {
                runOnUiThread(() -> {
                    setRequestInProgress(false);
                    resultText.setText("Network error: " + error);
                    Toast.makeText(MainActivity.this, "Assistant request failed", Toast.LENGTH_SHORT).show();
                });
            }
        });
    }



    private void executeAction(String action, String value) {

        if (action.equals("call")) {
            Intent intent = new Intent(Intent.ACTION_DIAL);
            intent.setData(Uri.parse("tel:" + value));
            startActivity(intent);
        }

        else if (action.equals("map")) {
            Intent intent = new Intent(Intent.ACTION_VIEW);
            intent.setData(Uri.parse("geo:0,0?q=" + value));
            startActivity(intent);
        }

        else if (action.equals("share")) {
            Intent intent = new Intent(Intent.ACTION_SEND);
            intent.setType("text/plain");
            intent.putExtra(Intent.EXTRA_TEXT, value);
            startActivity(Intent.createChooser(intent, "Share via"));
        }
        else if (action.equals("none")) {
            return;
        }
        else if (action.equals("unknown")) {
            resultText.setText("Unknown command");
            return;
        }
    }
    private String preprocessForSpeech(String text) {
        return text
                .replace("...", ".")
                .replace("  ", " ")
                .replace("\n", ". ")
                .trim();
    }
    private void speakFromResultText() {
        if (!ttsReady) return;

        String text = resultText.getText().toString();
        if (text == null || text.trim().isEmpty()) return;

        text = preprocessForSpeech(text);

        final String speechText = text;

        tts.stop();

        new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(() -> {
            if (ttsReady) {
                tts.speak(speechText, TextToSpeech.QUEUE_FLUSH, null, "RESULT_TEXT");
            }
        }, 150);
    }
    @Override
    protected void onDestroy() {
        if (tts != null) {
            tts.stop();
            tts.shutdown();
        }
        super.onDestroy();
    }
}