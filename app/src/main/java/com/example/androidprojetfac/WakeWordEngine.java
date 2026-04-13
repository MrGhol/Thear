package com.example.androidprojetfac;

import android.content.Context;

/**
 * Placeholder wake-word engine.
 *
 * For now this is only the contract and lifecycle the service needs.
 * Later this class will hold the real local wake model pipeline:
 * - AudioRecord
 * - audio buffering
 * - preprocessing
 * - model inference
 * - threshold / smoothing / cooldown
 */
public class WakeWordEngine {

    public interface Listener {
        void onWakeWordDetected();
        void onWakeWordError(String error);
    }

    private final Context context;
    private final Listener listener;

    private boolean running = false;

    public WakeWordEngine(Context context, Listener listener) {
        this.context = context.getApplicationContext();
        this.listener = listener;
    }

    /**
     * Starts idle wake listening.
     * Stub for now.
     */
    public void start() {
        running = true;
    }

    /**
     * Stops idle wake listening.
     */
    public void stop() {
        running = false;
    }

    /**
     * Returns whether the wake engine is active.
     */
    public boolean isRunning() {
        return running;
    }

    /**
     * Cleanup hook for future resources.
     */
    public void release() {
        stop();
    }

    /**
     * Temporary manual trigger so the service flow can be tested
     * before the real model is connected.
     */
    public void simulateWakeWord() {
        if (running && listener != null) {
            listener.onWakeWordDetected();
        }
    }
}