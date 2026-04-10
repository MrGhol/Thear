package com.example.androidprojetfac;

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
    }
    private String detectProvider(String url) {
        if (url.contains("openai")) return "openai";
        if (url.contains("google") || url.contains("gemini")) return "gemini";
        if (url.contains(":1234")) return "lmstudio";
        if (url.contains(":11434")) return "ollama";
        return "unknown";
    }
    private void makesettings(){
        EditText llmlinkslot = findViewById(R.id.llmlinkslot);
        EditText llmapislot = findViewById(R.id.llmapislot);
        Button llmbtn = findViewById(R.id.llmbtn);
        llmbtn.setOnClickListener(v ->{
            String llmlink = llmlinkslot.getText().toString();

            if (llmlink == null || llmlink.trim().isEmpty()) {
                Toast.makeText(this, "LLM URL is required", Toast.LENGTH_SHORT).show();
                return;
            }
            if (!llmlink.startsWith("http://") && !llmlink.startsWith("https://")) {
                Toast.makeText(this, "Invalid URL", Toast.LENGTH_SHORT).show();
                return;
            }
            String provider=detectProvider(llmlink);
            String llmapi = llmapislot.getText().toString().trim();

            if (llmapi.isEmpty() &&
                    !provider.equals("lmstudio") &&
                    !provider.equals("ollama")) {
                Toast.makeText(this, "API key is required", Toast.LENGTH_SHORT).show();
                return;
            }
            String api = llmapislot.getText().toString();
        });
    }
}