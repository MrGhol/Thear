package com.example.androidprojetfac;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Intent;
import android.os.Build;
import android.os.IBinder;
import android.speech.tts.TextToSpeech;

import androidx.core.app.NotificationCompat;

import java.util.Locale;

public class VoiceAssistantService extends Service {

    private static final String CHANNEL_ID = "voice_assistant_channel";
    private static final int NOTIFICATION_ID = 1;

    private TextToSpeech tts;
    private boolean ttsReady = false;
    private AssistantCore assistantCore;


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

        String commandText = null;
        if (intent != null) {
            commandText = intent.getStringExtra("command_text");
        }

        if (commandText != null && !commandText.trim().isEmpty()) {
            processCommand(commandText);
        } else {
            speak("Assistant online.");
        }

        return START_STICKY;
    }


    @Override
    public void onDestroy() {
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
        assistantCore.process(text, new AssistantCore.AssistantCallback() {
            @Override
            public void onSuccess(AssistantCore.AssistantResult result) {

                // execute action (we add this next)
                executeAction(result.action, result.value);

                // speak result
                speak(result.message);
            }

            @Override
            public void onError(String error) {
                speak("I encountered an error.");
            }
        });
    }

}