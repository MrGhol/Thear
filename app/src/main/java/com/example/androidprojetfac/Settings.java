package com.example.androidprojetfac;

import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.widget.Button;
import android.widget.EditText;
import android.widget.Toast;

import androidx.activity.EdgeToEdge;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;

public class Settings extends AppCompatActivity {
    EditText llmlinkslot;
    EditText llmapislot;
    EditText llmmodelslot;
    EditText kokorourlslot;
    Button llmbtn;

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
        SharedPreferences prefs = AppSettings.prefs(this);

        llmlinkslot = findViewById(R.id.llmlinkslot);
        llmapislot = findViewById(R.id.llmapislot);
        llmmodelslot = findViewById(R.id.llmmodelslot);
        kokorourlslot = findViewById(R.id.kokorourlslot);
        llmbtn = findViewById(R.id.llmbtn);

        llmlinkslot.setText(prefs.getString("llm_link", ""));
        llmapislot.setText(prefs.getString("llm_api", ""));
        llmmodelslot.setText(AppSettings.getLlmModel(this));
        kokorourlslot.setText(AppSettings.getKokoroUrl(this));

        makesettings();
    }
    private String detectProvider(String url) {
        if (url.contains("openai")) return "openai";
        if (url.contains("google") || url.contains("gemini")) return "gemini";
        if (url.contains(":1234")) return "lmstudio";
        if (url.contains(":11434")) return "ollama";
        return "unknown";
    }
    private void makesettings(){

        llmbtn.setOnClickListener(v ->{
            llmlinkslot.setError(null);
            llmapislot.setError(null);
            kokorourlslot.setError(null);
            String llmlink = llmlinkslot.getText().toString().trim();

            if (llmlink.isEmpty()) {
                llmlinkslot.setError("Required");
                return;
            }
            if (!llmlink.startsWith("http://") && !llmlink.startsWith("https://")) {
                llmlinkslot.setError("Invalid URL");
                return;
            }
            String provider=detectProvider(llmlink);
            if ((provider.equals("lmstudio") )) {

                if (!llmlink.contains("/v1/chat/completions")) {

                    if (llmlink.endsWith("/")) {
                        llmlink += "v1/chat/completions";
                    } else {
                        llmlink += "/v1/chat/completions";
                    }

                    llmlinkslot.setText(llmlink);
                }
            }
            String llmapi = llmapislot.getText().toString().trim();

            if (llmapi.isEmpty() &&
                    !provider.equals("lmstudio") &&
                    !provider.equals("ollama")) {
                llmapislot.setError("API key required");
                return;
            }
            String llmmodel = llmmodelslot.getText().toString().trim();
            String kokorourl = kokorourlslot.getText().toString().trim();

            if (!kokorourl.isEmpty()
                    && !kokorourl.startsWith("http://") && !kokorourl.startsWith("https://")) {
                kokorourlslot.setError("Invalid URL");
                return;
            }

            SharedPreferences prefs = AppSettings.prefs(this);
            SharedPreferences.Editor editor = prefs.edit();

            editor.putString(AppSettings.KEY_LLM_LINK, llmlink);
            editor.putString("llm_api", llmapi);
            editor.putString(AppSettings.KEY_LLM_MODEL, llmmodel);
            editor.putString(AppSettings.KEY_KOKORO_URL, kokorourl);

            editor.apply();
            Toast.makeText(this, "Settings saved", Toast.LENGTH_SHORT).show();

            Intent intent = new Intent(Settings.this, MainActivity.class);
            startActivity(intent);
            finish();
        });
    }
}