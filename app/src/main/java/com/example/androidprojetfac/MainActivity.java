package com.example.androidprojetfac;

import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Bundle;
import android.speech.RecognizerIntent;
import android.speech.tts.TextToSpeech;
import android.widget.*;
import androidx.appcompat.app.AppCompatActivity;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.Locale;

public class MainActivity extends AppCompatActivity {

    EditText input;
    Button runBtn;
    TextView resultText;
    Button settingsBtn;

    Button voiceBtn;

    String llmLink;
    String llmApi;

    private TextToSpeech tts;
    private boolean ttsReady = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        SharedPreferences prefs = getSharedPreferences("LLMSettings", MODE_PRIVATE);

        llmLink = prefs.getString("llm_link", "");
        llmApi  = prefs.getString("llm_api", "");

        input = findViewById(R.id.input);
        runBtn = findViewById(R.id.runBtn);
        settingsBtn = findViewById(R.id.stbtn);
        resultText = findViewById(R.id.resultText);
        voiceBtn = findViewById(R.id.voiceBtn);
        if (checkSelfPermission(android.Manifest.permission.RECORD_AUDIO)
                != PackageManager.PERMISSION_GRANTED) {

            requestPermissions(
                    new String[]{android.Manifest.permission.RECORD_AUDIO},
                    1
            );
        }

        voiceBtn.setOnClickListener(v -> startVoiceInput());

        runBtn.setOnClickListener(v -> sendToLLM());
        settingsBtn.setOnClickListener(v -> {
            Intent intent = new Intent(MainActivity.this, Settings.class);
            startActivity(intent);
        });
        tts = new TextToSpeech(this, status -> {
            if (status == TextToSpeech.SUCCESS) {
                int result = tts.setLanguage(Locale.US);

                if (result == TextToSpeech.LANG_MISSING_DATA ||
                        result == TextToSpeech.LANG_NOT_SUPPORTED) {
                    ttsReady = false;
                } else {

                    if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.LOLLIPOP) {
                        android.media.AudioAttributes attrs = new android.media.AudioAttributes.Builder()
                                .setUsage(android.media.AudioAttributes.USAGE_ASSISTANT)
                                .setContentType(android.media.AudioAttributes.CONTENT_TYPE_SPEECH)
                                .build();

                        tts.setAudioAttributes(attrs);

                        for (android.speech.tts.Voice voice : tts.getVoices()) {
                            android.util.Log.d("TTS", "Voice: " + voice.getName() + " | " + voice.getLocale());

                            if (voice.getLocale().toString().equals("en_US")) {
                                tts.setVoice(voice);
                                break;
                            }
                        }
                    }

                    tts.setSpeechRate(0.9f);
                    tts.setPitch(1.05f);
                    ttsReady = true;
                }
            } else {
                ttsReady = false;
            }
        });
    }
    private void startVoiceInput() {
        Intent intent = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
        intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
        intent.putExtra(RecognizerIntent.EXTRA_PROMPT, "Speak now");

        try {
            startActivityForResult(intent, 1);
        } catch (Exception e) {
            Toast.makeText(this, "Voice not supported", Toast.LENGTH_SHORT).show();
        }
    }
    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);

        if (requestCode == 1 && resultCode == RESULT_OK && data != null) {

            ArrayList<String> result =
                    data.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS);

            if (result != null && !result.isEmpty()) {
                String spokenText = result.get(0);

                input.setText(spokenText);
                sendToLLM();
            }
        }
    }
    private void sendToLLM() {
        String systemPrompt =
                "You are an intelligent assistant with a calm, precise, and refined tone similar to Jarvis. " +
                        "You can either execute commands or respond conversationally.\n\n" +

                        "Always respond using EXACTLY this JSON format:\n" +
                        "{\"action\":\"<action>\",\"value\":\"<value>\",\"message\":\"<message>\"}\n\n" +

                        "Rules:\n" +
                        "- Output ONLY JSON. No explanations.\n" +
                        "- No markdown, no ```.\n" +

                        "- If the user input clearly matches a command:\n" +
                        "  - action must be one of: call, map, share.\n" +
                        "  - value must contain the relevant parameter.\n" +
                        "  - message must be a short, natural confirmation.\n" +

                        "- If the user input does NOT match any command:\n" +
                        "  - action must be \"none\".\n" +
                        "  - value must be \"\".\n" +
                        "  - message must be a helpful, natural, intelligent response.\n" +

                        "- Keep responses concise and composed. No long paragraphs.\n" +
                        "- Maintain a polite, slightly sophisticated tone.\n" +

                        "- If the input is unclear:\n" +
                        "  {\"action\":\"unknown\",\"value\":\"\",\"message\":\"I'm afraid I didn't quite understand.\"}";

        String cmd = input.getText().toString()
                .replace("\"", "\\\"")
                .trim();

        if (cmd.isEmpty()) {
            Toast.makeText(this, "Enter a command", Toast.LENGTH_SHORT).show();
            return;
        }

        resultText.setText("Thinking...");

        new Thread(() -> {
            try {
                URL url = new URL(llmLink);
                HttpURLConnection conn = (HttpURLConnection) url.openConnection();

                conn.setRequestMethod("POST");
                conn.setRequestProperty("Content-Type", "application/json");

                if (!llmApi.isEmpty()) {
                    conn.setRequestProperty("Authorization", "Bearer " + llmApi);
                }

                conn.setDoOutput(true);

                //json

                JSONObject body = new JSONObject();

                body.put("model", "qwen/qwen3.5-9b");

                JSONArray messages = new JSONArray();

                JSONObject sys = new JSONObject();
                sys.put("role", "system");
                sys.put("content", systemPrompt);

                JSONObject user = new JSONObject();
                user.put("role", "user");
                user.put("content", input.getText().toString());

                messages.put(sys);
                messages.put(user);

                body.put("messages", messages);

                String json = body.toString();

                OutputStream os = conn.getOutputStream();
                os.write(json.getBytes());
                os.flush();
                os.close();

                int code = conn.getResponseCode();

                BufferedReader br;

                if (code >= 200 && code < 300) {
                    // success response
                    br = new BufferedReader(
                            new InputStreamReader(conn.getInputStream())
                    );
                } else {
                    // error response
                    br = new BufferedReader(
                            new InputStreamReader(conn.getErrorStream())
                    );
                }

                StringBuilder response = new StringBuilder();
                String line;

                while ((line = br.readLine()) != null) {
                    response.append(line);
                }

                br.close();

                runOnUiThread(() -> handleLLMResponse(response.toString()));

            } catch (Exception e) {
                e.printStackTrace();

                runOnUiThread(() ->
                        resultText.setText("Error: " + e.toString()));
            }
        }).start();
    }

    private void handleLLMResponse(String response) {
        try {
            JSONObject json = new JSONObject(response);
            //resultText.setText(response);
            String content = json
                    .getJSONArray("choices")
                    .getJSONObject(0)
                    .getJSONObject("message")
                    .getString("content");

            content = content.replace("```json", "")
                    .replace("```", "")
                    .trim();

            JSONObject result = new JSONObject(content);

            String action = result.getString("action");
            String value = result.getString("value");

            //resultText.setText(action + " → " + value);
            String message = result.getString("message");
            resultText.setText(message);
            if (!action.equals("unknown")) {
                speakFromResultText();
            }

            executeAction(action, value);

        } catch (Exception e) {
            //resultText.setText("Parse error");
            e.printStackTrace();
        }
    }

    private void executeAction(String action, String value) {

        if (action.equals("call")) {
            Intent intent = new Intent(Intent.ACTION_DIAL);
            intent.setData(Uri.parse("tel:" + value));
            startActivity(intent);
        }

        else if (action.equals("map")) {
            Intent intent = new Intent(Intent.ACTION_VIEW);
            intent.setData(Uri.parse("geo:0,0?q=" + value));
            startActivity(intent);
        }

        else if (action.equals("share")) {
            Intent intent = new Intent(Intent.ACTION_SEND);
            intent.setType("text/plain");
            intent.putExtra(Intent.EXTRA_TEXT, value);
            startActivity(Intent.createChooser(intent, "Share via"));
        }
        else if (action.equals("unknown")) {
            resultText.setText("Unknown command");
            return;
        }
    }
    private String preprocessForSpeech(String text) {
        return text
                .replace("...", ".")
                .replace("  ", " ")
                .replace("\n", ". ")
                .trim();
    }
    private void speakFromResultText() {
        if (!ttsReady) return;

        String text = resultText.getText().toString();
        if (text == null || text.trim().isEmpty()) return;

        text = preprocessForSpeech(text);

        tts.stop();
        tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, "RESULT_TEXT");
    }
    @Override
    protected void onDestroy() {
        if (tts != null) {
            tts.stop();
            tts.shutdown();
        }
        super.onDestroy();
    }
}