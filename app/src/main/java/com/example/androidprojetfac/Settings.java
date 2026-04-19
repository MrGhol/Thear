package com.example.androidprojetfac;

import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.EdgeToEdge;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;

import java.net.URL;

public class Settings extends AppCompatActivity {

    private static final String PREFS_NAME = "LLMSettings";
    private static final String COMPAT_PREFS_NAME = "AssistantSettings";
    private static final String KEY_BACKEND_URL = "assistant_backend_url";

    private EditText backendUrlSlot;
    private Button saveButton;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        EdgeToEdge.enable(this);
        setContentView(R.layout.activity_settings);
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.main), (v, insets) -> {
            Insets systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars());
            v.setPadding(systemBars.left, systemBars.top, systemBars.right, systemBars.bottom);
            return insets;
        });

        bindViews();
        configureBackendOnlyUi();
        loadSettings();
        setupSaveButton();
    }

    private void bindViews() {
        backendUrlSlot = findViewById(R.id.llmlinkslot);
        saveButton = findViewById(R.id.llmbtn);
    }

    private void configureBackendOnlyUi() {
        TextView subtitle = findViewById(R.id.settingsSubtitle);
        TextView backendLabel = findViewById(R.id.linkLabel);
        TextView apiLabel = findViewById(R.id.apiLabel);
        EditText apiSlot = findViewById(R.id.llmapislot);

        subtitle.setText("Configure your assistant backend endpoint");
        backendLabel.setText("Backend URL");
        backendUrlSlot.setHint("http://192.168.1.10:8001/assistant");

        apiLabel.setVisibility(View.GONE);
        apiSlot.setText("");
        apiSlot.setVisibility(View.GONE);
    }

    private void loadSettings() {
        SharedPreferences prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
        String backendUrl = prefs.getString(KEY_BACKEND_URL, "").trim();

        if (backendUrl.isEmpty()) {
            SharedPreferences compatPrefs = getSharedPreferences(COMPAT_PREFS_NAME, MODE_PRIVATE);
            backendUrl = compatPrefs.getString(KEY_BACKEND_URL, "").trim();
        }

        backendUrlSlot.setText(backendUrl);
    }

    private void setupSaveButton() {
        saveButton.setOnClickListener(v -> {
            backendUrlSlot.setError(null);

            String backendUrl;
            try {
                backendUrl = normalizeBackendUrl(backendUrlSlot.getText().toString());
            } catch (IllegalArgumentException e) {
                backendUrlSlot.setError(e.getMessage());
                return;
            }

            SharedPreferences prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
            prefs.edit()
                    .putString(KEY_BACKEND_URL, backendUrl)
                    .remove("llm_link")
                    .remove("llm_api")
                    .apply();

            getSharedPreferences(COMPAT_PREFS_NAME, MODE_PRIVATE)
                    .edit()
                    .remove(KEY_BACKEND_URL)
                    .apply();

            backendUrlSlot.setText(backendUrl);
            Toast.makeText(this, "Backend settings saved", Toast.LENGTH_SHORT).show();

            Intent intent = new Intent(Settings.this, MainActivity.class);
            startActivity(intent);
            finish();
        });
    }

    private String normalizeBackendUrl(String rawValue) {
        String url = rawValue == null ? "" : rawValue.trim();

        if (url.isEmpty()) {
            throw new IllegalArgumentException("Backend URL is required");
        }

        if (!url.startsWith("http://") && !url.startsWith("https://")) {
            url = "http://" + url;
        }

        while (url.endsWith("/") && !"http://".equals(url) && !"https://".equals(url)) {
            url = url.substring(0, url.length() - 1);
        }

        if (!url.endsWith("/assistant")) {
            url += "/assistant";
        }

        try {
            URL parsed = new URL(url);
            String protocol = parsed.getProtocol();
            if (!"http".equals(protocol) && !"https".equals(protocol)) {
                throw new IllegalArgumentException("URL must start with http:// or https://");
            }
            if (parsed.getHost() == null || parsed.getHost().trim().isEmpty()) {
                throw new IllegalArgumentException("URL must include a host");
            }
        } catch (IllegalArgumentException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalArgumentException("Enter a valid backend URL");
        }

        return url;
    }
}
