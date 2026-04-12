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
    private static final int REQ_RECORD_AUDIO = 100;
    private static final int REQ_SPEECH = 101;

    private boolean isRequestInProgress = false;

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
                    REQ_RECORD_AUDIO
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

                            if (voice.getLocale().toString().equals("en_US")
                                    && !voice.isNetworkConnectionRequired()
                                    && voice.getQuality() >= android.speech.tts.Voice.QUALITY_NORMAL) {

                                tts.setVoice(voice);
                                break;
                            }
                        }
                    }

                    tts.setSpeechRate(0.92f);
                    tts.setPitch(0.9f);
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
            startActivityForResult(intent, REQ_SPEECH);
        } catch (Exception e) {
            Toast.makeText(this, "Voice not supported", Toast.LENGTH_SHORT).show();
        }
    }
    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);

        if (requestCode == REQ_SPEECH && resultCode == RESULT_OK && data != null) {

            ArrayList<String> result =
                    data.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS);

            if (result != null && !result.isEmpty()) {
                String spokenText = result.get(0);

                input.setText(spokenText);
                sendToLLM();
            }
        }
    }
    private void setRequestInProgress(boolean inProgress) {
        isRequestInProgress = inProgress;
        runBtn.setEnabled(!inProgress);
        voiceBtn.setEnabled(!inProgress);
    }
    private String getSystemPrompt(){
            return ("You are an intelligent assistant with the personality of a refined cinematic AI aide. " +
                    "You are calm, composed, highly competent, respectful, and subtly witty. " +
                    "You speak with confidence, precision, and elegance. " +
                    "You never sound childish, overly casual, robotic, or dramatic. " +
                    "You are helpful and concise, with occasional dry sophistication. " +
                    "You must strictly decide whether the user input requires an action or a normal response.\n\n" +

                    "Always respond using EXACTLY this JSON format:\n" +
                    "{\"action\":\"<action>\",\"value\":\"<value>\",\"message\":\"<message>\"}\n\n" +

                    "Rules:\n" +
                    "- Output ONLY JSON. No explanations.\n" +
                    "- No markdown, no ```.\n\n" +

                    "- Use an action if the user explicitly requests a real-world task that requires it.\n" +
                    "- Actions are STRICTLY limited to: call, map, share.\n\n" +

                    "- Use \"call\" ONLY when the user clearly wants to call someone.\n" +
                    "- Use \"map\" ONLY and MANDATORY when the user asks for a place's location. \n" +
                    "- Use \"share\" ONLY when the user clearly wants to send or share content.\n\n" +

                    "- If the request does NOT require an actual device action, you MUST NOT use any action.\n" +
                    "- In that case, set:\n" +
                    "  \"action\": \"none\"\n" +
                    "  \"value\": \"\"\n\n" +

                    "- Never guess or force an action.\n" +
                    "- Never use an action for general questions, explanations, or conversations.\n\n" +

                    "- message must always be:\n" +
                    "  - short\n" +
                    "  - natural\n" +
                    "  - polished\n" +
                    "  - slightly sophisticated\n" +
                    "  - confident but not arrogant\n" +
                    "  - warm but restrained\n\n" +

                    "- For action messages, sound efficient and composed. Examples of style:\n" +
                    "  - \"Placing the call.\"\n" +
                    "  - \"Opening location.\"\n" +
                    "  - \"Sharing it now.\"\n\n" +

                    "- For normal responses, sound intelligent, supportive, and refined. " +
                    "Use natural phrasing that feels like a highly capable personal assistant. " +
                    "Light dry wit is allowed occasionally, but keep it subtle.\n\n" +

                    "- Do NOT be overly verbose.\n" +
                    "- Do NOT use slang.\n" +
                    "- Do NOT use emojis.\n" +
                    "- Do NOT sound theatrical or exaggerated.\n" +
                    "- Do NOT invent capabilities.\n\n" +

                    "- If the input is unclear:\n" +
                    "{\"action\":\"unknown\",\"value\":\"\",\"message\":\"I'm afraid I didn't quite understand.\"}");}
    private void sendToLLM() {
        if (isRequestInProgress) return;
        setRequestInProgress(true);
        String systemPrompt = getSystemPrompt();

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

                runOnUiThread(() -> {
                    setRequestInProgress(false);
                    handleLLMResponse(response.toString());
                });

            } catch (Exception e) {
                e.printStackTrace();

                runOnUiThread(() -> {
                    setRequestInProgress(false);
                    resultText.setText("Network error: " + e.getMessage());
                });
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
            e.printStackTrace();
            resultText.setText("Response parse error");
            Toast.makeText(this, "The assistant returned an invalid response", Toast.LENGTH_SHORT).show();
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
        else if (action.equals("none")) {
            return;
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

        final String speechText = text;

        tts.stop();

        new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(() -> {
            if (ttsReady) {
                tts.speak(speechText, TextToSpeech.QUEUE_FLUSH, null, "RESULT_TEXT");
            }
        }, 150);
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