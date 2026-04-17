package com.example.androidprojetfac;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import android.speech.tts.TextToSpeech;
import android.util.Log;

import androidx.core.app.NotificationCompat;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.function.Consumer;

public class VoiceAssistantService extends Service {

    private static final String CHANNEL_ID = "voice_assistant_channel";
    private static final int NOTIFICATION_ID = 1;

    // Kept so the UI can still explicitly tell the service to enter wake mode.
    private static final String ACTION_START_LISTENING = "ACTION_START_LISTENING";
    private static final long WAKE_ACCEPT_LOCK_MS = 5000L;
    private static final long COMMAND_RECOVERY_DELAY_MS = 1200L;

    private TextToSpeech tts;
    private boolean ttsReady = false;

    private AssistantCore assistantCore;

    // STT is only used for the actual command after wake-up.
    private SpeechRecognizer speechRecognizer;
    private Intent speechRecognizerIntent;
    private boolean isListening = false;

    // Wake engine is abstracted out so we can plug in a real local model later
    // without rewriting the service flow again.
    private WakeWordEngine wakeWordEngine;
    private boolean wakeWordReady = false;
    private boolean wakeWordInitializing = false;
    private boolean wakeWordStartRequested = false;
    private boolean serviceDestroyed = false;

    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    private final Map<String, Consumer<String>> actionHandlers = new HashMap<>();

    // Small state machine so the transitions stay sane.
    private enum AssistantState {
        IDLE_WAKE_WORD,
        LISTENING_COMMAND,
        PROCESSING,
        SPEAKING,
        RECOVERING_TO_WAKE
    }

    private AssistantState currentState = AssistantState.IDLE_WAKE_WORD;

    // Set after wake detection. Once "Yes?" finishes, we switch into command capture.
    private boolean awaitingCommandAfterWake = false;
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

                    tts.setOnUtteranceProgressListener(new android.speech.tts.UtteranceProgressListener() {
                        @Override
                        public void onStart(String utteranceId) {
                        }

                        @Override
                        public void onDone(String utteranceId) {
                            mainHandler.post(() -> {
                                // Two cases:
                                // 1) We just said the wake acknowledgement -> start command STT
                                // 2) We just finished the final assistant reply -> go back to wake mode
                                if (awaitingCommandAfterWake) {
                                    awaitingCommandAfterWake = false;
                                    startCommandListening();
                                } else {
                                    startWakeWordListening();
                                }
                            });
                        }

                        @Override
                        public void onError(String utteranceId) {
                            mainHandler.post(() -> {
                                // Same fallback as onDone(). We do not want TTS errors
                                // to strand the assistant in a dead state.
                                if (awaitingCommandAfterWake) {
                                    awaitingCommandAfterWake = false;
                                    startCommandListening();
                                } else {
                                    startWakeWordListening();
                                }
                            });
                        }
                    });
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
                scheduleWakeWordRestart("command listening error", COMMAND_RECOVERY_DELAY_MS);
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
                    scheduleWakeWordRestart("empty command result", COMMAND_RECOVERY_DELAY_MS);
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
            // Stop should be best-effort. No reason to crash the service here.
        }
    }

    private void startCommandListening() {
        cancelScheduledWakeWordRestart();

        if (speechRecognizer == null) {
            broadcastStatus("Speech recognition not available");
            scheduleWakeWordRestart("speech recognition unavailable", COMMAND_RECOVERY_DELAY_MS);
            return;
        }

        if (isListening) return;

        // Do not let wake detection keep running while capturing the actual command.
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
                scheduleWakeWordRestart("voice start failure", COMMAND_RECOVERY_DELAY_MS);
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
            // Fine to ignore. This is just cleanup while switching states.
        }
    }

    private void broadcastStatus(String message) {
        Log.d("APPDBG", "broadcastStatus: " + message);
        Intent updateIntent = new Intent("ASSISTANT_UPDATE");
        updateIntent.putExtra("message", message);
        sendBroadcast(updateIntent);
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
            // Text commands bypass wake mode and go straight into processing.
            stopWakeWordListening();
            processCommand(commandText);
        } else if (ACTION_START_LISTENING.equals(action)) {
            // Manual nudge from the UI to make sure wake mode is active.
            startWakeWordListening();
        } else {
            broadcastStatus("Assistant online. Listening for wake word...");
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
        if (!ttsReady || text == null || text.trim().isEmpty()) {
            if (awaitingCommandAfterWake) {
                awaitingCommandAfterWake = false;
                startCommandListening();
            } else {
                scheduleWakeWordRestart("tts unavailable", COMMAND_RECOVERY_DELAY_MS);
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

        // ---------- CORE DIRECT ACTIONS ----------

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

        // ---------- APP & SYSTEM SHORTCUTS ----------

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

        // ---------- APPS / MEDIA ----------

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
                executeAction(result.action, result.value);

                Intent updateIntent = new Intent("ASSISTANT_UPDATE");
                updateIntent.putExtra("message", result.message);
                updateIntent.putExtra("action", result.action);
                updateIntent.putExtra("value", result.value);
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
