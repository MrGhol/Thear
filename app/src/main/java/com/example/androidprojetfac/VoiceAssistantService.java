package com.example.androidprojetfac;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Intent;
import android.media.MediaPlayer;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import android.speech.tts.TextToSpeech;
import android.util.Log;

import androidx.core.app.NotificationCompat;

import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.function.Consumer;

public class VoiceAssistantService extends Service {

    private static final String CHANNEL_ID = "voice_assistant_channel";
    private static final int NOTIFICATION_ID = 1;

    private static final String ACTION_START_LISTENING = "ACTION_START_LISTENING";
    private static final String ACTION_START_COMMAND = "ACTION_START_COMMAND";

    private static final long WAKE_ACCEPT_LOCK_MS = 5000L;
    private static final long COMMAND_RECOVERY_DELAY_MS = 1200L;

    private static final String KOKORO_VOICE = "af_heart";
    private static final double KOKORO_SPEED = 0.90;

    private TextToSpeech tts;
    private boolean ttsReady = false;

    private AssistantCore assistantCore;

    private SpeechRecognizer speechRecognizer;
    private Intent speechRecognizerIntent;
    private boolean isListening = false;

    private WakeWordEngine wakeWordEngine;
    private boolean wakeWordReady = false;
    private boolean wakeWordInitializing = false;
    private boolean wakeWordStartRequested = false;
    private boolean serviceDestroyed = false;

    private final Handler mainHandler = new Handler(android.os.Looper.getMainLooper());

    private final Map<String, Consumer<String>> actionHandlers = new HashMap<>();

    private MediaPlayer mediaPlayer;
    private boolean isSpeakingAudio = false;

    private enum AssistantState {
        IDLE_WAKE_WORD,
        LISTENING_COMMAND,
        PROCESSING,
        SPEAKING,
        RECOVERING_TO_WAKE
    }

    private AssistantState currentState = AssistantState.IDLE_WAKE_WORD;

    private boolean awaitingCommandAfterWake = false;
    private boolean returnToWakeAfterSpeech = false;

    private boolean wakeRestartScheduled = false;
    private int wakeRestartToken = 0;
    private long lastWakeAcceptedTimeMs = 0L;

    @Override
    public void onCreate() {
        super.onCreate();
        serviceDestroyed = false;
        Log.d("APPDBG", "Service onCreate");
        createNotificationChannel();
        setupTts();
        assistantCore = new AssistantCore(this);
        setupSpeechRecognizer();
        setupActionHandlers();
    }

    private void setupTts() {
        tts = new TextToSpeech(this, status -> {
            if (status == TextToSpeech.SUCCESS) {
                int result = tts.setLanguage(Locale.US);

                if (result != TextToSpeech.LANG_MISSING_DATA &&
                        result != TextToSpeech.LANG_NOT_SUPPORTED) {

                    tts.setSpeechRate(0.92f);
                    tts.setPitch(0.9f);
                    ttsReady = true;

                    tts.setOnUtteranceProgressListener(
                            new android.speech.tts.UtteranceProgressListener() {
                                @Override
                                public void onStart(String utteranceId) {
                                }

                                @Override
                                public void onDone(String utteranceId) {
                                    mainHandler.post(() -> handleSpeechFinished());
                                }

                                @Override
                                public void onError(String utteranceId) {
                                    mainHandler.post(() -> handleSpeechFinished());
                                }
                            }
                    );
                }
            }
        });
    }

    private void setupSpeechRecognizer() {
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            broadcastStatus("Speech recognition not available");
            return;
        }

        speechRecognizer = SpeechRecognizer.createSpeechRecognizer(this);

        speechRecognizer.setRecognitionListener(new RecognitionListener() {
            @Override
            public void onReadyForSpeech(Bundle params) {
                if (currentState == AssistantState.LISTENING_COMMAND) {
                    broadcastStatus("Listening for command...");
                }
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
                isListening = false;
                broadcastStatus("Processing...");
            }

            @Override
            public void onError(int error) {
                if (currentState != AssistantState.LISTENING_COMMAND) {
                    Log.d("APPDBG", "Ignoring stale SpeechRecognizer error: " + error);
                    return;
                }

                isListening = false;
                broadcastStatus("Command listening error: " + error);

                if (returnToWakeAfterSpeech || awaitingCommandAfterWake) {
                    scheduleWakeWordRestart("command listening error", COMMAND_RECOVERY_DELAY_MS);
                }
            }

            @Override
            public void onResults(Bundle results) {
                if (currentState != AssistantState.LISTENING_COMMAND) {
                    Log.d("APPDBG", "Ignoring stale SpeechRecognizer results");
                    return;
                }

                isListening = false;

                ArrayList<String> matches =
                        results.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);

                if (matches == null || matches.isEmpty()) {
                    broadcastStatus("No command detected");

                    if (returnToWakeAfterSpeech || awaitingCommandAfterWake) {
                        scheduleWakeWordRestart("empty command result", COMMAND_RECOVERY_DELAY_MS);
                    }
                    return;
                }

                String spokenText = matches.get(0).trim();

                currentState = AssistantState.PROCESSING;
                broadcastStatus("Heard: " + spokenText);
                processCommand(spokenText);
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
        speechRecognizerIntent.putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, false);
        speechRecognizerIntent.putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1);
        speechRecognizerIntent.putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault());
        speechRecognizerIntent.putExtra(RecognizerIntent.EXTRA_PROMPT, "Speak now");
    }

    private boolean acceptWakeDetection() {
        long now = System.currentTimeMillis();

        if (currentState != AssistantState.IDLE_WAKE_WORD) {
            Log.d("APPDBG", "Wake ignored in state: " + currentState);
            return false;
        }

        if (now - lastWakeAcceptedTimeMs < WAKE_ACCEPT_LOCK_MS) {
            Log.d("APPDBG", "Wake ignored during service lock");
            return false;
        }

        lastWakeAcceptedTimeMs = now;
        currentState = AssistantState.SPEAKING;
        cancelScheduledWakeWordRestart();
        return true;
    }

    private void scheduleWakeWordRestart(String reason, long delayMs) {
        if (serviceDestroyed) {
            return;
        }

        currentState = AssistantState.RECOVERING_TO_WAKE;
        wakeWordStartRequested = true;

        if (wakeRestartScheduled) {
            Log.d("APPDBG", "Wake restart already scheduled: " + reason);
            return;
        }

        wakeRestartScheduled = true;
        int token = ++wakeRestartToken;

        Log.d("APPDBG", "Scheduling wake restart after " + reason);
        broadcastStatus("Returning to wake listening...");

        mainHandler.postDelayed(() -> {
            if (serviceDestroyed || token != wakeRestartToken) {
                return;
            }

            wakeRestartScheduled = false;

            if (currentState != AssistantState.RECOVERING_TO_WAKE &&
                    currentState != AssistantState.SPEAKING) {
                Log.d("APPDBG", "Wake restart skipped in state: " + currentState);
                return;
            }

            startWakeWordListening();
        }, delayMs);
    }

    private void cancelScheduledWakeWordRestart() {
        wakeRestartToken++;
        wakeRestartScheduled = false;
    }

    private void setupWakeWordEngine() {
        if (wakeWordReady && wakeWordEngine != null) {
            return;
        }

        if (wakeWordInitializing) {
            return;
        }

        wakeWordInitializing = true;

        new Thread(() -> {
            WakeWordEngine engine = null;
            try {
                Log.d("APPDBG", "Wake engine init START (background)");

                engine = new WakeWordEngine(
                        this,
                        new WakeWordEngine.Listener() {
                            @Override
                            public void onWakeWordDetected() {
                                mainHandler.post(() -> {
                                    if (!acceptWakeDetection()) {
                                        return;
                                    }

                                    stopWakeWordListening();
                                    broadcastStatus("Wake word detected");

                                    awaitingCommandAfterWake = true;
                                    returnToWakeAfterSpeech = true;
                                    speak("Yes?");
                                });
                            }

                            @Override
                            public void onWakeWordError(String error) {
                                mainHandler.post(() ->
                                        broadcastStatus("Wake word error: " + error)
                                );
                            }
                        }
                );

                WakeWordEngine initializedEngine = engine;

                Log.d("APPDBG", "Wake engine init DONE");

                mainHandler.post(() -> {
                    if (serviceDestroyed) {
                        initializedEngine.release();
                        wakeWordInitializing = false;
                        return;
                    }

                    wakeWordEngine = initializedEngine;
                    wakeWordReady = true;
                    wakeWordInitializing = false;

                    broadcastStatus("Wake word ready");

                    if (wakeWordStartRequested && currentState == AssistantState.IDLE_WAKE_WORD) {
                        startWakeWordListening();
                    }
                });

            } catch (Exception e) {
                Log.e("APPDBG", "Wake init error", e);
                if (engine != null) {
                    engine.release();
                }

                mainHandler.post(() -> {
                    wakeWordReady = false;
                    wakeWordInitializing = false;
                    broadcastStatus("Wake word init failed: " + e.getMessage());
                });
            }
        }, "WakeInitThread").start();
    }

    private void startWakeWordListening() {
        if (serviceDestroyed) {
            return;
        }

        if (currentState == AssistantState.LISTENING_COMMAND ||
                currentState == AssistantState.PROCESSING) {
            Log.d("APPDBG", "Wake start deferred in state: " + currentState);
            return;
        }

        cancelScheduledWakeWordRestart();
        wakeWordStartRequested = true;
        returnToWakeAfterSpeech = true;

        if (!wakeWordReady || wakeWordEngine == null) {
            currentState = AssistantState.IDLE_WAKE_WORD;
            broadcastStatus("Initializing wake word...");
            setupWakeWordEngine();
            return;
        }

        currentState = AssistantState.IDLE_WAKE_WORD;
        stopCommandListening();

        if (wakeWordEngine.isRunning()) {
            broadcastStatus("Listening for wake word...");
            return;
        }

        try {
            wakeWordEngine.start();
            broadcastStatus("Listening for wake word...");
        } catch (Exception e) {
            broadcastStatus("Wake word start failed: " + e.getMessage());
        }
    }

    private void stopWakeWordListening() {
        cancelScheduledWakeWordRestart();
        wakeWordStartRequested = false;

        if (wakeWordEngine == null) return;

        try {
            wakeWordEngine.stop();
        } catch (Exception ignored) {
        }
    }

    private void startCommandListening() {
        cancelScheduledWakeWordRestart();

        if (speechRecognizer == null) {
            broadcastStatus("Speech recognition not available");

            if (returnToWakeAfterSpeech || awaitingCommandAfterWake) {
                scheduleWakeWordRestart("speech recognition unavailable", COMMAND_RECOVERY_DELAY_MS);
            }
            return;
        }

        if (isListening) return;

        stopWakeWordListening();

        currentState = AssistantState.LISTENING_COMMAND;
        isListening = true;

        mainHandler.post(() -> {
            try {
                speechRecognizer.startListening(speechRecognizerIntent);
                broadcastStatus("Listening for command...");
            } catch (Exception e) {
                isListening = false;
                broadcastStatus("Voice start failed");

                if (returnToWakeAfterSpeech || awaitingCommandAfterWake) {
                    scheduleWakeWordRestart("voice start failure", COMMAND_RECOVERY_DELAY_MS);
                }
            }
        });
    }

    private void stopCommandListening() {
        if (speechRecognizer == null) return;
        if (!isListening && currentState != AssistantState.LISTENING_COMMAND) return;

        try {
            isListening = false;
            speechRecognizer.cancel();
        } catch (Exception ignored) {
        }
    }

    private void broadcastStatus(String status) {
        Intent intent = new Intent("ASSISTANT_UPDATE");
        intent.putExtra("status", status);
        sendBroadcast(intent);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        Log.d("APPDBG", "Service onStartCommand");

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

        if (commandText != null && !commandText.trim().isEmpty()) {
            stopWakeWordListening();
            returnToWakeAfterSpeech = false;
            awaitingCommandAfterWake = false;
            processCommand(commandText);

        } else if (ACTION_START_COMMAND.equals(action)) {
            stopWakeWordListening();
            returnToWakeAfterSpeech = false;
            awaitingCommandAfterWake = false;
            startCommandListening();

        } else if (ACTION_START_LISTENING.equals(action)) {
            returnToWakeAfterSpeech = true;
            startWakeWordListening();

        } else {
            broadcastStatus("Assistant online. Listening for wake word...");
            returnToWakeAfterSpeech = true;
            startWakeWordListening();
        }

        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        serviceDestroyed = true;
        stopWakeWordListening();
        stopCommandListening();
        stopAllSpeechPlayback();

        if (wakeWordEngine != null) {
            wakeWordEngine.release();
            wakeWordEngine = null;
        }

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
        String normalized = normalizeForSpeech(text);

        if (normalized == null || normalized.trim().isEmpty()) {
            handleSpeechFinished();
            return;
        }

        currentState = AssistantState.SPEAKING;
        stopAllSpeechPlayback();

        String kokoroUrl = AppSettings.getKokoroUrl(this);
        if (kokoroUrl.isEmpty()) {
            speakWithAndroidFallback(normalized);
        } else {
            playKokoro(kokoroUrl, normalized);
        }
    }

    private String normalizeForSpeech(String text) {
        if (text == null) return "";

        String out = text.trim();

        if (out.isEmpty()) return "";

        out = out.replaceAll("\\s+", " ");
        out = out.replace("...", "…");
        return out;
    }

    private void playKokoro(String kokoroUrl, String text) {
        new Thread(() -> {
            HttpURLConnection conn = null;
            InputStream inputStream = null;
            FileOutputStream fileOutputStream = null;

            try {
                JSONObject body = new JSONObject();
                body.put("text", text);
                body.put("voice", KOKORO_VOICE);
                body.put("speed", KOKORO_SPEED);

                URL url = new URL(kokoroUrl);
                conn = (HttpURLConnection) url.openConnection();
                conn.setRequestMethod("POST");
                conn.setRequestProperty("Content-Type", "application/json");
                conn.setConnectTimeout(6000);
                conn.setReadTimeout(20000);
                conn.setDoOutput(true);

                OutputStream os = conn.getOutputStream();
                os.write(body.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
                os.flush();
                os.close();

                int code = conn.getResponseCode();
                if (code < 200 || code >= 300) {
                    throw new Exception("Kokoro HTTP " + code);
                }

                inputStream = conn.getInputStream();

                File outFile = new File(getCacheDir(), "kokoro_tts.wav");
                fileOutputStream = new FileOutputStream(outFile, false);

                byte[] buffer = new byte[8192];
                int len;

                while ((len = inputStream.read(buffer)) != -1) {
                    fileOutputStream.write(buffer, 0, len);
                }

                fileOutputStream.flush();

                File finalOutFile = outFile;
                mainHandler.post(() -> playAudioFile(finalOutFile, text));

            } catch (Exception e) {
                Log.e("APPDBG", "Kokoro TTS failed", e);
                mainHandler.post(() -> speakWithAndroidFallback(text));
            } finally {
                try {
                    if (inputStream != null) inputStream.close();
                } catch (Exception ignored) {
                }

                try {
                    if (fileOutputStream != null) fileOutputStream.close();
                } catch (Exception ignored) {
                }

                if (conn != null) {
                    conn.disconnect();
                }
            }
        }, "KokoroTtsThread").start();
    }

    private void playAudioFile(File file, String fallbackText) {
        try {
            stopMediaPlayerOnly();

            mediaPlayer = new MediaPlayer();
            mediaPlayer.setDataSource(file.getAbsolutePath());

            mediaPlayer.setOnPreparedListener(mp -> {
                isSpeakingAudio = true;
                mp.start();
            });

            mediaPlayer.setOnCompletionListener(mp -> {
                isSpeakingAudio = false;
                mp.release();
                if (mediaPlayer == mp) {
                    mediaPlayer = null;
                }
                handleSpeechFinished();
            });

            mediaPlayer.setOnErrorListener((mp, what, extra) -> {
                Log.e("APPDBG", "MediaPlayer error what=" + what + " extra=" + extra);
                isSpeakingAudio = false;
                try {
                    mp.release();
                } catch (Exception ignored) {
                }
                if (mediaPlayer == mp) {
                    mediaPlayer = null;
                }
                speakWithAndroidFallback(fallbackText);
                return true;
            });

            mediaPlayer.prepareAsync();

        } catch (Exception e) {
            Log.e("APPDBG", "Audio playback failed", e);
            speakWithAndroidFallback(fallbackText);
        }
    }

    private void speakWithAndroidFallback(String text) {
        if (!ttsReady || text == null || text.trim().isEmpty()) {
            if (awaitingCommandAfterWake) {
                awaitingCommandAfterWake = false;
                startCommandListening();
            } else if (returnToWakeAfterSpeech) {
                scheduleWakeWordRestart("tts unavailable", COMMAND_RECOVERY_DELAY_MS);
            }
            return;
        }

        currentState = AssistantState.SPEAKING;
        tts.stop();
        tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, "SERVICE_TTS");
    }

    private void stopAllSpeechPlayback() {
        stopMediaPlayerOnly();

        try {
            if (tts != null) {
                tts.stop();
            }
        } catch (Exception ignored) {
        }

        isSpeakingAudio = false;
    }

    private void stopMediaPlayerOnly() {
        try {
            if (mediaPlayer != null) {
                mediaPlayer.stop();
            }
        } catch (Exception ignored) {
        }

        try {
            if (mediaPlayer != null) {
                mediaPlayer.release();
            }
        } catch (Exception ignored) {
        }

        mediaPlayer = null;
    }

    private void handleSpeechFinished() {
        isSpeakingAudio = false;

        if (awaitingCommandAfterWake) {
            awaitingCommandAfterWake = false;
            startCommandListening();
            return;
        }

        if (returnToWakeAfterSpeech) {
            returnToWakeAfterSpeech = false;
            startWakeWordListening();
        }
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
        if (action == null) return;

        action = action.trim().toLowerCase();
        if (value == null) value = "";

        Consumer<String> handler = actionHandlers.get(action);
        if (handler == null) {
            Log.w("APPDBG", "Unknown action: " + action);
            return;
        }

        try {
            handler.accept(value);
        } catch (Exception e) {
            Log.e("APPDBG", "Action failed: " + action, e);
        }
    }

    private void launchIntent(Intent intent) {
        try {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(intent);
        } catch (Exception e) {
            Log.e("APPDBG", "Intent launch failed", e);
        }
    }

    private void setupActionHandlers() {
        actionHandlers.put("call", value -> {
            Intent intent = new Intent(Intent.ACTION_CALL);
            intent.setData(Uri.parse("tel:" + value));
            launchIntent(intent);
        });

        actionHandlers.put("map", value -> {
            Intent intent = new Intent(Intent.ACTION_VIEW);
            intent.setData(Uri.parse("google.navigation:q=" + Uri.encode(value)));
            intent.setPackage("com.google.android.apps.maps");
            launchIntent(intent);
        });

        actionHandlers.put("web", value -> {
            String url = value.startsWith("http://") || value.startsWith("https://")
                    ? value
                    : "https://" + value;

            Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
            launchIntent(intent);
        });

        actionHandlers.put("search", value -> {
            Intent intent = new Intent(Intent.ACTION_WEB_SEARCH);
            intent.putExtra(android.app.SearchManager.QUERY, value);
            launchIntent(intent);
        });

        actionHandlers.put("youtube", value -> {
            Intent intent = new Intent(Intent.ACTION_SEARCH);
            intent.setPackage("com.google.android.youtube");
            intent.putExtra("query", value);
            launchIntent(intent);
        });

        actionHandlers.put("alarm", value -> {
            try {
                String[] parts = value.split(":");
                if (parts.length != 2) return;

                int hour = Integer.parseInt(parts[0].trim());
                int minute = Integer.parseInt(parts[1].trim());

                Intent intent = new Intent(android.provider.AlarmClock.ACTION_SET_ALARM);
                intent.putExtra(android.provider.AlarmClock.EXTRA_MESSAGE, "Alarm");
                intent.putExtra(android.provider.AlarmClock.EXTRA_HOUR, hour);
                intent.putExtra(android.provider.AlarmClock.EXTRA_MINUTES, minute);
                intent.putExtra(android.provider.AlarmClock.EXTRA_SKIP_UI, true);
                launchIntent(intent);
            } catch (Exception e) {
                Log.e("APPDBG", "Invalid alarm value: " + value, e);
            }
        });

        actionHandlers.put("timer", value -> {
            try {
                int seconds = Integer.parseInt(value.trim());

                Intent intent = new Intent(android.provider.AlarmClock.ACTION_SET_TIMER);
                intent.putExtra(android.provider.AlarmClock.EXTRA_LENGTH, seconds);
                intent.putExtra(android.provider.AlarmClock.EXTRA_MESSAGE, "Timer");
                intent.putExtra(android.provider.AlarmClock.EXTRA_SKIP_UI, true);
                launchIntent(intent);
            } catch (Exception e) {
                Log.e("APPDBG", "Invalid timer value: " + value, e);
            }
        });

        actionHandlers.put("camera", value -> {
            Intent intent = new Intent(android.provider.MediaStore.ACTION_IMAGE_CAPTURE);
            launchIntent(intent);
        });

        actionHandlers.put("settings", value -> {
            Intent intent = new Intent(android.provider.Settings.ACTION_SETTINGS);
            launchIntent(intent);
        });

        actionHandlers.put("wifi_settings", value -> {
            Intent intent = new Intent(android.provider.Settings.ACTION_WIFI_SETTINGS);
            launchIntent(intent);
        });

        actionHandlers.put("bluetooth_settings", value -> {
            Intent intent = new Intent(android.provider.Settings.ACTION_BLUETOOTH_SETTINGS);
            launchIntent(intent);
        });

        actionHandlers.put("location_settings", value -> {
            Intent intent = new Intent(android.provider.Settings.ACTION_LOCATION_SOURCE_SETTINGS);
            launchIntent(intent);
        });

        actionHandlers.put("playstore_search", value -> {
            Intent intent = new Intent(Intent.ACTION_VIEW);
            intent.setData(Uri.parse("market://search?q=" + Uri.encode(value)));
            launchIntent(intent);
        });

        actionHandlers.put("playstore_app", value -> {
            Intent intent = new Intent(Intent.ACTION_VIEW);
            intent.setData(Uri.parse("market://details?id=" + value));
            launchIntent(intent);
        });

        actionHandlers.put("spotify_search", value -> {
            Intent intent = new Intent(Intent.ACTION_VIEW);
            intent.setData(Uri.parse("spotify:search:" + Uri.encode(value)));
            launchIntent(intent);
        });

        actionHandlers.put("open_app", value -> {
            Intent intent = getPackageManager().getLaunchIntentForPackage(value);
            if (intent != null) {
                launchIntent(intent);
            } else {
                Log.w("APPDBG", "Package not found: " + value);
            }
        });
    }

    private void processCommand(String text) {
        currentState = AssistantState.PROCESSING;
        broadcastStatus("Thinking...");

        assistantCore.process(text, new AssistantCore.AssistantCallback() {
            @Override
            public void onSuccess(AssistantCore.AssistantResult result) {
                for (AssistantCore.AssistantAction a : result.actions) {
                    executeAction(a.action, a.value);
                }

                Intent updateIntent = new Intent("ASSISTANT_UPDATE");
                updateIntent.putExtra("message", result.message);
                sendBroadcast(updateIntent);

                speak(result.message);
            }

            @Override
            public void onError(String error) {
                Intent updateIntent = new Intent("ASSISTANT_UPDATE");
                updateIntent.putExtra("message", "Error: " + error);
                sendBroadcast(updateIntent);

                speak("I encountered an error.");
            }
        });
    }
}