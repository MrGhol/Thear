package com.example.androidprojetfac;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import android.util.Log;

import androidx.core.app.NotificationCompat;

import java.io.File;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.function.Consumer;

public class VoiceAssistantService extends Service {

    private static final String TAG = "APPDBG";
    private static final String CHANNEL_ID = "voice_assistant_channel";
    private static final int NOTIFICATION_ID = 1;

    private static final String ACTION_START_LISTENING = "ACTION_START_LISTENING";
    private static final String ACTION_START_COMMAND = "ACTION_START_COMMAND";
    private static final String ACTION_ASSISTANT_UPDATE = "ASSISTANT_UPDATE";

    private static final int COMMAND_MAX_DURATION_MS = 10000;
    private static final long WAKE_ACCEPT_LOCK_MS = 5000L;
    private static final long COMMAND_RECOVERY_DELAY_MS = 1200L;

    private TextToSpeech tts;
    private boolean ttsReady = false;

    private AssistantBackendClient backendClient;
    private CommandAudioRecorder commandRecorder;

    private WakeWordEngine wakeWordEngine;
    private boolean wakeWordReady = false;
    private boolean wakeWordInitializing = false;
    private boolean wakeWordStartRequested = false;
    private boolean serviceDestroyed = false;

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final Map<String, Consumer<String>> actionHandlers = new HashMap<>();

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
    private int commandSessionToken = 0;
    private long lastWakeAcceptedTimeMs = 0L;

    @Override
    public void onCreate() {
        super.onCreate();
        serviceDestroyed = false;
        Log.d(TAG, "Service onCreate");
        createNotificationChannel();
        setupTts();
        backendClient = new AssistantBackendClient(this);
        commandRecorder = new CommandAudioRecorder(this);
        setupActionHandlers();
    }

    @SuppressWarnings("deprecation")
    private void setupTts() {
        tts = new TextToSpeech(this, status -> {
            if (status == TextToSpeech.SUCCESS) {
                int result = tts.setLanguage(Locale.US);

                if (result != TextToSpeech.LANG_MISSING_DATA &&
                        result != TextToSpeech.LANG_NOT_SUPPORTED) {
                    tts.setSpeechRate(0.92f);
                    tts.setPitch(0.9f);
                    ttsReady = true;

                    tts.setOnUtteranceProgressListener(new UtteranceProgressListener() {
                        @Override
                        public void onStart(String utteranceId) {
                        }

                        @Override
                        public void onDone(String utteranceId) {
                            mainHandler.post(VoiceAssistantService.this::handleSpeechFinished);
                        }

                        @Override
                        public void onError(String utteranceId) {
                            mainHandler.post(VoiceAssistantService.this::handleSpeechFinished);
                        }
                    });
                }
            }
        });
    }

    private void handleSpeechFinished() {
        if (serviceDestroyed) {
            return;
        }

        if (awaitingCommandAfterWake) {
            awaitingCommandAfterWake = false;
            startCommandListening();
            return;
        }

        if (returnToWakeAfterSpeech) {
            returnToWakeAfterSpeech = false;
            startWakeWordListening();
            return;
        }

        currentState = AssistantState.IDLE_WAKE_WORD;
        broadcastStatus("Idle");
    }

    private boolean acceptWakeDetection() {
        long now = System.currentTimeMillis();

        if (currentState != AssistantState.IDLE_WAKE_WORD) {
            Log.d(TAG, "Wake ignored in state: " + currentState);
            return false;
        }

        if (now - lastWakeAcceptedTimeMs < WAKE_ACCEPT_LOCK_MS) {
            Log.d(TAG, "Wake ignored during service lock");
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
            Log.d(TAG, "Wake restart already scheduled: " + reason);
            return;
        }

        wakeRestartScheduled = true;
        int token = ++wakeRestartToken;

        Log.d(TAG, "Scheduling wake restart after " + reason);
        broadcastStatus("Returning to wake listening...");

        mainHandler.postDelayed(() -> {
            if (serviceDestroyed || token != wakeRestartToken) {
                return;
            }

            wakeRestartScheduled = false;

            if (currentState != AssistantState.RECOVERING_TO_WAKE &&
                    currentState != AssistantState.SPEAKING) {
                Log.d(TAG, "Wake restart skipped in state: " + currentState);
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
                Log.d(TAG, "Wake engine init START (background)");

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

                Log.d(TAG, "Wake engine init DONE");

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
                Log.e(TAG, "Wake init error", e);
                if (engine != null) {
                    engine.release();
                }

                mainHandler.post(() -> {
                    wakeWordReady = false;
                    wakeWordInitializing = false;
                    broadcastStatus("Wake word init failed: " + safeMessage(e));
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
            Log.d(TAG, "Wake start deferred in state: " + currentState);
            return;
        }

        if (currentState == AssistantState.SPEAKING) {
            returnToWakeAfterSpeech = true;
            wakeWordStartRequested = true;
            broadcastStatus("Wake listening will resume after speech");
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
            broadcastStatus("Wake word start failed: " + safeMessage(e));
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

        if (serviceDestroyed) {
            return;
        }

        if (currentState == AssistantState.LISTENING_COMMAND ||
                currentState == AssistantState.PROCESSING) {
            broadcastStatus("Command already in progress");
            return;
        }

        if (commandRecorder == null) {
            int token = ++commandSessionToken;
            handleCommandFailure("Audio recorder is not available", token);
            return;
        }

        stopWakeWordListening();

        if (tts != null) {
            tts.stop();
        }

        currentState = AssistantState.LISTENING_COMMAND;
        int token = ++commandSessionToken;

        broadcastStatus("Listening for command...");

        commandRecorder.recordOnce(COMMAND_MAX_DURATION_MS, new CommandAudioRecorder.RecordCallback() {
            @Override
            public void onSuccess(File wavFile) {
                mainHandler.post(() -> {
                    if (!isActiveCommand(token)) {
                        deleteAudioFile(wavFile);
                        return;
                    }

                    currentState = AssistantState.PROCESSING;
                    broadcastStatus("Sending audio to assistant...");
                    sendAudioToBackend(wavFile, token);
                });
            }

            @Override
            public void onError(String error) {
                mainHandler.post(() ->
                        handleCommandFailure("Recording failed: " + safeText(error), token)
                );
            }
        });
    }

    private void sendAudioToBackend(File wavFile, int token) {
        broadcastStatus("Thinking...");

        backendClient.processAudio(wavFile, new AssistantBackendClient.AssistantCallback() {
            @Override
            public void onSuccess(AssistantBackendClient.AssistantResult result) {
                mainHandler.post(() -> {
                    deleteAudioFile(wavFile);

                    if (!isActiveCommand(token)) {
                        return;
                    }

                    handleBackendResult(result, token);
                });
            }

            @Override
            public void onError(String error) {
                mainHandler.post(() -> {
                    deleteAudioFile(wavFile);
                    handleCommandFailure("Backend error: " + safeText(error), token);
                });
            }
        });
    }

    private void handleBackendResult(AssistantBackendClient.AssistantResult result, int token) {
        if (result == null) {
            handleCommandFailure("Backend returned an empty response", token);
            return;
        }

        if (!result.ok) {
            String error = result.error == null || result.error.trim().isEmpty()
                    ? "Backend returned ok=false"
                    : result.error;
            handleCommandFailure(error, token);
            return;
        }

        String transcript = safeText(result.transcript);
        String reply = safeText(result.reply);
        String action = safeText(result.action);
        String value = safeText(result.value);

        if (reply.isEmpty()) {
            reply = "Done.";
        }

        broadcastAssistantResult(transcript, reply, action, value, result);

        if (hasAction(action)) {
            executeAction(action, value);
        }

        speak(reply);
    }

    private void handleCommandFailure(String error, int token) {
        if (!isActiveCommand(token)) {
            return;
        }

        currentState = AssistantState.PROCESSING;
        String message = safeText(error);
        if (message.isEmpty()) {
            message = "Command failed";
        }

        Log.w(TAG, message);
        broadcastError(message);
        speak("I couldn't process that.");
    }

    private boolean isActiveCommand(int token) {
        return !serviceDestroyed && token == commandSessionToken;
    }

    private void stopCommandListening() {
        commandSessionToken++;

        if (commandRecorder == null) {
            return;
        }

        try {
            if (commandRecorder.isRecording()) {
                commandRecorder.stop();
            }
        } catch (Exception ignored) {
        }
    }

    private void broadcastStatus(String status) {
        Intent intent = new Intent(ACTION_ASSISTANT_UPDATE);
        intent.putExtra("status", status);
        sendBroadcast(intent);
    }

    private void broadcastError(String error) {
        Intent intent = new Intent(ACTION_ASSISTANT_UPDATE);
        intent.putExtra("status", "Error");
        intent.putExtra("message", "Error: " + error);
        sendBroadcast(intent);
    }

    private void broadcastAssistantResult(
            String transcript,
            String reply,
            String action,
            String value,
            AssistantBackendClient.AssistantResult result
    ) {
        Intent intent = new Intent(ACTION_ASSISTANT_UPDATE);
        intent.putExtra("status", "Done");
        intent.putExtra("message", formatResultMessage(transcript, reply));
        intent.putExtra("transcript", transcript);
        intent.putExtra("reply", reply);
        intent.putExtra("action", action);
        intent.putExtra("value", value);
        intent.putExtra("stt_sec", result.sttSec);
        intent.putExtra("llm_sec", result.llmSec);
        intent.putExtra("total_sec", result.totalSec);
        sendBroadcast(intent);
    }

    private String formatResultMessage(String transcript, String reply) {
        StringBuilder builder = new StringBuilder();

        if (!transcript.isEmpty()) {
            builder.append("You: ").append(transcript);
        }

        if (!reply.isEmpty()) {
            if (builder.length() > 0) {
                builder.append("\n\n");
            }
            builder.append("Assistant: ").append(reply);
        }

        return builder.toString();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        Log.d(TAG, "Service onStartCommand");

        Notification notification = new NotificationCompat.Builder(this, CHANNEL_ID)
                .setContentTitle("Voice Assistant")
                .setContentText("Assistant is running")
                .setSmallIcon(android.R.drawable.ic_btn_speak_now)
                .setOngoing(true)
                .build();

        startForeground(NOTIFICATION_ID, notification);

        String action = intent != null ? intent.getAction() : null;

        if (ACTION_START_COMMAND.equals(action)) {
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

        if (wakeWordEngine != null) {
            wakeWordEngine.release();
            wakeWordEngine = null;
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
        if (!ttsReady || text == null || text.trim().isEmpty()) {
            if (awaitingCommandAfterWake) {
                awaitingCommandAfterWake = false;
                startCommandListening();
            } else if (returnToWakeAfterSpeech) {
                scheduleWakeWordRestart("tts unavailable", COMMAND_RECOVERY_DELAY_MS);
            } else {
                currentState = AssistantState.IDLE_WAKE_WORD;
            }
            return;
        }

        currentState = AssistantState.SPEAKING;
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
        if (!hasAction(action)) {
            return;
        }

        String normalizedAction = action.trim().toLowerCase(Locale.US);
        String normalizedValue = value == null ? "" : value.trim();

        Consumer<String> handler = actionHandlers.get(normalizedAction);
        if (handler == null) {
            Log.w(TAG, "Unknown action: " + normalizedAction);
            return;
        }

        try {
            handler.accept(normalizedValue);
        } catch (Exception e) {
            Log.e(TAG, "Action failed: " + normalizedAction, e);
        }
    }

    private boolean hasAction(String action) {
        return action != null &&
                !action.trim().isEmpty() &&
                !"none".equalsIgnoreCase(action.trim());
    }

    private void launchIntent(Intent intent) {
        try {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(intent);
        } catch (Exception e) {
            Log.e(TAG, "Intent launch failed", e);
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
                Log.e(TAG, "Invalid alarm value: " + value, e);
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
                Log.e(TAG, "Invalid timer value: " + value, e);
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
                Log.w(TAG, "Package not found: " + value);
            }
        });
    }

    private void deleteAudioFile(File file) {
        if (file != null && file.exists() && !file.delete()) {
            Log.w(TAG, "Could not delete temp audio file: " + file.getAbsolutePath());
        }
    }

    private static String safeText(String value) {
        return value == null ? "" : value.trim();
    }

    private static String safeMessage(Exception e) {
        return e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName();
    }
}
