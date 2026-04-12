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
        return "You are an intelligent assistant with the personality of a refined cinematic AI aide. " +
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
                "- Use \"map\" ONLY and MANDATORY when the user asks for a place's location.\n" +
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
                "{\"action\":\"unknown\",\"value\":\"\",\"message\":\"I'm afraid I didn't quite understand.\"}";
    }
}