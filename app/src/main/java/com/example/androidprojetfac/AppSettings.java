package com.example.androidprojetfac;

import android.content.Context;
import android.content.SharedPreferences;

/**
 * User-configurable settings, stored in the "LLMSettings" shared preferences
 * edited by the {@link Settings} screen.
 */
public final class AppSettings {

    public static final String PREFS_NAME = "LLMSettings";

    public static final String KEY_LLM_LINK = "llm_link";
    public static final String KEY_LLM_MODEL = "llm_model";
    public static final String KEY_KOKORO_URL = "kokoro_url";

    public static final String DEFAULT_LLM_MODEL = "qwen/qwen3.5-9b";
    public static final String DEFAULT_KOKORO_URL = "http://192.168.1.11:8000/tts";

    private AppSettings() {
    }

    public static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }

    public static String getLlmLink(Context context) {
        return prefs(context).getString(KEY_LLM_LINK, "");
    }

    /** Model name sent to the LLM endpoint; falls back to the default when empty. */
    public static String getLlmModel(Context context) {
        String model = prefs(context).getString(KEY_LLM_MODEL, "").trim();
        return model.isEmpty() ? DEFAULT_LLM_MODEL : model;
    }

    /**
     * Kokoro TTS endpoint. Uses the default until the user saves the settings;
     * a saved empty value means "use Android TTS only".
     */
    public static String getKokoroUrl(Context context) {
        return prefs(context).getString(KEY_KOKORO_URL, DEFAULT_KOKORO_URL).trim();
    }
}
