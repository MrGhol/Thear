package com.example.androidprojetfac;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Intent;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import android.speech.tts.TextToSpeech;

import androidx.core.app.NotificationCompat;

import java.util.ArrayList;
import java.util.Locale;

public class VoiceAssistantService extends Service {

    private static final String CHANNEL_ID = "voice_assistant_channel";
    private static final int NOTIFICATION_ID = 1;

    private TextToSpeech tts;
    private boolean ttsReady = false;
    private AssistantCore assistantCore;

    private static final String ACTION_START_LISTENING = "ACTION_START_LISTENING";

    private SpeechRecognizer speechRecognizer;
    private Intent speechRecognizerIntent;
    private boolean isListening = false;


    @Override
    public void onCreate() {
        super.onCreate();

        createNotificationChannel();

        tts = new TextToSpeech(this, status -> {
            if (status == TextToSpeech.SUCCESS) {
                int result = tts.setLanguage(Locale.US);

                if (result != TextToSpeech.LANG_MISSING_DATA &&
                        result != TextToSpeech.LANG_NOT_SUPPORTED) {
                    tts.setSpeechRate(0.92f);
                    tts.setPitch(0.9f);
                    ttsReady = true;
                }
            }
        });
        assistantCore = new AssistantCore(this);
        if (SpeechRecognizer.isRecognitionAvailable(this)) {
            speechRecognizer = SpeechRecognizer.createSpeechRecognizer(this);

            speechRecognizer.setRecognitionListener(new RecognitionListener() {
                @Override
                public void onReadyForSpeech(Bundle params) {
                    broadcastStatus("Listening...");
                }

                @Override
                public void onBeginningOfSpeech() {
                }

                @Override
                public void onRmsChanged(float rmsdB) {
                }

                @Override
                public void onBufferReceived(byte[] buffer) {
                }

                @Override
                public void onEndOfSpeech() {
                    broadcastStatus("Processing...");
                }

                @Override
                public void onError(int error) {
                    isListening = false;
                    broadcastStatus("Listening error: " + error);
                }

                @Override
                public void onResults(Bundle results) {
                    isListening = false;

                    ArrayList<String> matches =
                            results.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);

                    if (matches != null && !matches.isEmpty()) {
                        String spokenText = matches.get(0);
                        Intent updateIntent = new Intent("ASSISTANT_UPDATE");
                        updateIntent.putExtra("message", "Heard: " + spokenText);
                        sendBroadcast(updateIntent);
                        processCommand(spokenText);

                        new Handler(Looper.getMainLooper()).postDelayed(() -> {
                            startVoiceInput();
                        }, 800);
                    } else {
                        broadcastStatus("No speech detected");
                    }
                }

                @Override
                public void onPartialResults(Bundle partialResults) {
                }

                @Override
                public void onEvent(int eventType, Bundle params) {
                }
            });

            speechRecognizerIntent = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
            speechRecognizerIntent.putExtra(
                    RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                    RecognizerIntent.LANGUAGE_MODEL_FREE_FORM
            );
            speechRecognizerIntent.putExtra(RecognizerIntent.EXTRA_PROMPT, "Speak now");
        }

    }
    private void startVoiceInput() {
        if (speechRecognizer == null) {
            broadcastStatus("Speech recognition not available");
            return;
        }

        if (isListening) return;

        isListening = true;

        new Handler(Looper.getMainLooper()).post(() -> {
            try {
                speechRecognizer.startListening(speechRecognizerIntent);
            } catch (Exception e) {
                isListening = false;
                broadcastStatus("Voice start failed");
            }
        });
    }
    private void broadcastStatus(String message) {
        Intent updateIntent = new Intent("ASSISTANT_UPDATE");
        updateIntent.putExtra("message", message);
        sendBroadcast(updateIntent);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        Notification notification = new NotificationCompat.Builder(this, CHANNEL_ID)
                .setContentTitle("Voice Assistant")
                .setContentText("Assistant is running")
                .setSmallIcon(android.R.drawable.ic_btn_speak_now)
                .setOngoing(true)
                .build();

        startForeground(NOTIFICATION_ID, notification);

        String action = null;
        String commandText = null;

        if (intent != null) {
            action = intent.getAction();
            commandText = intent.getStringExtra("command_text");
        }

        if (ACTION_START_LISTENING.equals(action)) {
            startVoiceInput();
        } else if (commandText != null && !commandText.trim().isEmpty()) {
            processCommand(commandText);
        } else {
            speak("Assistant online.");
        }

        return START_STICKY;
    }


    @Override
    public void onDestroy() {
        if (speechRecognizer != null) {
            speechRecognizer.destroy();
            speechRecognizer = null;
        }

        if (tts != null) {
            tts.stop();
            tts.shutdown();
        }
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    private void speak(String text) {
        if (!ttsReady || text == null || text.trim().isEmpty()) return;
        tts.stop();
        tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, "SERVICE_TTS");
    }

    private void createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel channel = new NotificationChannel(
                    CHANNEL_ID,
                    "Voice Assistant Service",
                    NotificationManager.IMPORTANCE_LOW
            );

            NotificationManager manager = getSystemService(NotificationManager.class);
            if (manager != null) {
                manager.createNotificationChannel(channel);
            }
        }
    }
    private void executeAction(String action, String value) {

        Intent intent;

        if (action.equals("call")) {
            intent = new Intent(Intent.ACTION_DIAL);
            intent.setData(android.net.Uri.parse("tel:" + value));
        }

        else if (action.equals("map")) {
            intent = new Intent(Intent.ACTION_VIEW);
            intent.setData(android.net.Uri.parse("geo:0,0?q=" + value));
        }

        else if (action.equals("share")) {
            intent = new Intent(Intent.ACTION_SEND);
            intent.setType("text/plain");
            intent.putExtra(Intent.EXTRA_TEXT, value);
            intent = Intent.createChooser(intent, "Share via");
        }

        else {
            return;
        }

        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        startActivity(intent);
    }
    private void processCommand(String text) {
        broadcastStatus("Thinking...");
        assistantCore.process(text, new AssistantCore.AssistantCallback() {
            @Override
            public void onSuccess(AssistantCore.AssistantResult result) {

                // execute action (we add this next)
                executeAction(result.action, result.value);

                // speak result
                speak(result.message);

                //send it to ui
                Intent updateIntent = new Intent("ASSISTANT_UPDATE");
                updateIntent.putExtra("message", result.message);
                updateIntent.putExtra("action", result.action);
                updateIntent.putExtra("value", result.value);
                sendBroadcast(updateIntent);
            }

            @Override
            public void onError(String error) {
                new Handler(Looper.getMainLooper()).postDelayed(() -> {
                    startVoiceInput();
                }, 800);
                speak("I encountered an error.");
                // send error
                Intent updateIntent = new Intent("ASSISTANT_UPDATE");
                updateIntent.putExtra("message", "Error: " + error);
                sendBroadcast(updateIntent);
            }
        });
    }

}