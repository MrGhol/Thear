package com.example.androidprojetfac;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

import androidx.security.crypto.EncryptedSharedPreferences;
import androidx.security.crypto.MasterKey;

/**
 * User-configurable settings, stored in the "LLMSettings" shared preferences
 * edited by the {@link Settings} screen.
 */
public final class AppSettings {

    public static final String PREFS_NAME = "LLMSettings";
    /** Encrypted store for secrets (Android Keystore backed). */
    public static final String SECURE_PREFS_NAME = "LLMSecrets";

    public static final String KEY_LLM_LINK = "llm_link";
    public static final String KEY_LLM_API = "llm_api";
    public static final String KEY_LLM_MODEL = "llm_model";
    public static final String KEY_KOKORO_URL = "kokoro_url";

    public static final String DEFAULT_LLM_MODEL = "qwen/qwen3.5-9b";
    public static final String DEFAULT_KOKORO_URL = "http://192.168.1.11:8000/tts";

    private static final String TAG = "AppSettings";

    private static SharedPreferences securePrefs;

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

    /** LLM API key, read from encrypted storage (migrating a legacy plain-text value). */
    public static String getApiKey(Context context) {
        SharedPreferences secure = securePrefs(context);
        SharedPreferences plain = prefs(context);

        if (plain.contains(KEY_LLM_API)) {
            String legacy = plain.getString(KEY_LLM_API, "");
            if (secure != plain) {
                secure.edit().putString(KEY_LLM_API, legacy).commit();
                plain.edit().remove(KEY_LLM_API).apply();
            }
            return legacy;
        }
        return secure.getString(KEY_LLM_API, "");
    }

    public static void setApiKey(Context context, String apiKey) {
        SharedPreferences secure = securePrefs(context);
        secure.edit().putString(KEY_LLM_API, apiKey).apply();
        if (secure != prefs(context)) {
            prefs(context).edit().remove(KEY_LLM_API).apply();
        }
    }

    /**
     * EncryptedSharedPreferences instance, or the plain preferences if the
     * keystore is unavailable on this device.
     */
    private static synchronized SharedPreferences securePrefs(Context context) {
        if (securePrefs == null) {
            Context app = context.getApplicationContext();
            try {
                MasterKey masterKey = new MasterKey.Builder(app)
                        .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                        .build();
                securePrefs = EncryptedSharedPreferences.create(
                        app,
                        SECURE_PREFS_NAME,
                        masterKey,
                        EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                        EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM);
            } catch (Exception e) {
                Log.e(TAG, "Encrypted preferences unavailable, using plain storage", e);
                return prefs(app);
            }
        }
        return securePrefs;
    }
}
