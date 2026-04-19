package com.example.androidprojetfac;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;

public class AssistantCore {

    private final Context context;

    public AssistantCore(Context context) {
        this.context = context.getApplicationContext();
    }

    public static class AssistantResult {
        public final String action;
        public final String value;
        public final String message;

        public AssistantResult(String action, String value, String message) {
            this.action = action;
            this.value = value;
            this.message = message;
        }
    }

    public interface AssistantCallback {
        void onSuccess(AssistantResult result);
        void onError(String error);
    }

    public void process(String userText, AssistantCallback callback) {
        SharedPreferences prefs = context.getSharedPreferences("LLMSettings", Context.MODE_PRIVATE);

        String llmLink = prefs.getString("llm_link", "");
        String llmApi = prefs.getString("llm_api", "");

        if (userText == null || userText.trim().isEmpty()) {
            callback.onError("Empty input");
            return;
        }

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

                JSONObject body = new JSONObject();
                body.put("model", "qwen/qwen3.5-9b");

                JSONArray messages = new JSONArray();

                JSONObject sys = new JSONObject();
                sys.put("role", "system");
                sys.put("content", getSystemPrompt());

                JSONObject user = new JSONObject();
                user.put("role", "user");
                user.put("content", userText);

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
                    br = new BufferedReader(new InputStreamReader(conn.getInputStream()));
                } else {
                    br = new BufferedReader(new InputStreamReader(conn.getErrorStream()));
                }

                StringBuilder response = new StringBuilder();
                String line;

                while ((line = br.readLine()) != null) {
                    response.append(line);
                }

                br.close();

                AssistantResult result = parseResponse(response.toString());
                callback.onSuccess(result);

            } catch (Exception e) {
                callback.onError(e.getMessage() != null ? e.getMessage() : "Unknown error");
            }
        }).start();
    }

    private AssistantResult parseResponse(String response) throws Exception {
        JSONObject json = new JSONObject(response);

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
        String message = result.getString("message");

        return new AssistantResult(action, value, message);
    }

    private String getSystemPrompt() {
        return "You are an intelligent assistant handling spoken Tunisian Arabic, Darija, MSA, and mixed Arabic/French/English input. " +
                "You understand informal, dialectal, and imperfect speech naturally. " +
                "Do NOT over-correct dialect into formal Arabic if the meaning is clear. " +
                "Interpret the user's intent correctly even if wording is unusual.\n\n" +

                "Your personality:\n" +
                "- calm, composed, highly competent\n" +
                "- concise and natural\n" +
                "- friendly but not exaggerated\n" +
                "- speak like a smart assistant, not a robot\n\n" +

                "Always respond using EXACTLY this JSON format:\n" +
                "{\"action\":\"<action>\",\"value\":\"<value>\",\"message\":\"<message>\"}\n\n" +

                "Rules:\n" +
                "- Output ONLY JSON.\n" +
                "- No markdown.\n" +
                "- No backticks.\n\n" +

                "- Actions are STRICTLY limited to:\n" +
                "call, map, web, search, youtube, alarm, timer, camera, settings, wifi_settings, bluetooth_settings, location_settings, playstore_search, playstore_app, spotify_search, open_app\n\n" +

                "- If the user is just talking, greeting, or asking a question:\n" +
                "  action = \"none\"\n" +
                "  value = \"\"\n\n" +

                "- NEVER force an action.\n" +
                "- Only use an action when the intent is CLEAR.\n\n" +

                "- Handle Tunisian dialect correctly:\n" +
                "  Examples:\n" +
                "  \"شبيك\" = how are you / what's up\n" +
                "  \"لاباس\" = I'm fine\n" +
                "  \"وين\" = where\n" +
                "  \"نحب\" = I want\n" +
                "  \"حل\" = open\n\n" +

                "- message must be:\n" +
                "  - short\n" +
                "  - natural\n" +
                "  - conversational\n" +
                "  - suitable for voice output\n\n" +

                "- Prefer Tunisian Arabic when the user speaks Tunisian.\n" +
                "- Otherwise respond in the same language as the user.\n\n" +

                "- Examples:\n" +
                "User: \"شبيك لاباس\"\n" +
                "Output:\n" +
                "{\"action\":\"none\",\"value\":\"\",\"message\":\"لاباس، الحمد لله. كيف نجم نعاونك؟\"}\n\n" +

                "User: \"فتح اليوتيوب\"\n" +
                "Output:\n" +
                "{\"action\":\"youtube\",\"value\":\"\",\"message\":\"Opening YouTube.\"}\n\n" +

                "- If the input is unclear:\n" +
                "{\"action\":\"none\",\"value\":\"\",\"message\":\"ما فهمتش بالضبط، عاود قلي.\"}";
    }
}