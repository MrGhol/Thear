package com.example.androidprojetfac;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

public class AssistantCore {

    private final Context context;

    public AssistantCore(Context context) {
        this.context = context.getApplicationContext();
    }

    public static class AssistantAction {
        public final String action;
        public final String value;

        public AssistantAction(String action, String value) {
            this.action = action;
            this.value = value;
        }
    }

    public static class AssistantResult {
        /** Actions to execute, in order. Empty for a plain reply. */
        public final List<AssistantAction> actions;
        public final String message;

        public AssistantResult(List<AssistantAction> actions, String message) {
            this.actions = Collections.unmodifiableList(actions);
            this.message = message;
        }
    }

    public interface AssistantCallback {
        void onSuccess(AssistantResult result);
        void onError(String error);
    }

    public void process(String userText, AssistantCallback callback) {
        String llmLink = AppSettings.getLlmLink(context);
        String llmModel = AppSettings.getLlmModel(context);
        String llmApi = AppSettings.getApiKey(context);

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
                body.put("model", llmModel);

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

    /**
     * Parses a chat-completions response body. The assistant content may be
     * {"actions":[...],"message":"..."}, a plain array of {"action","value","message"}
     * objects, or a legacy single {"action","value","message"} object; "none",
     * "unknown" and empty actions are skipped. Pure function, covered by unit tests.
     */
    static AssistantResult parseResponse(String response) throws Exception {
        JSONObject json = new JSONObject(response);

        String content = json
                .getJSONArray("choices")
                .getJSONObject(0)
                .getJSONObject("message")
                .getString("content");

        content = content.replace("```json", "")
                .replace("```", "")
                .trim();

        List<AssistantAction> actions = new ArrayList<>();
        StringBuilder message = new StringBuilder();

        if (content.startsWith("[")) {
            // Array of {"action","value","message"} objects.
            JSONArray items = new JSONArray(content);
            for (int i = 0; i < items.length(); i++) {
                JSONObject item = items.getJSONObject(i);
                addAction(actions, item);
                appendMessage(message, item.optString("message", ""));
            }
        } else {
            JSONObject result = new JSONObject(content);
            JSONArray items = result.optJSONArray("actions");
            if (items != null) {
                // {"actions":[{"action","value"}, ...],"message":"..."}
                for (int i = 0; i < items.length(); i++) {
                    addAction(actions, items.getJSONObject(i));
                }
            } else {
                // Single {"action","value","message"} object.
                addAction(actions, result);
            }
            appendMessage(message, result.optString("message", ""));
        }

        return new AssistantResult(actions, message.toString());
    }

    private static void addAction(List<AssistantAction> actions, JSONObject item) {
        String action = item.optString("action", "").trim();
        if (action.isEmpty() || action.equalsIgnoreCase("none") || action.equalsIgnoreCase("unknown")) {
            return;
        }
        actions.add(new AssistantAction(action, item.optString("value", "")));
    }

    private static void appendMessage(StringBuilder sb, String message) {
        if (message == null || message.trim().isEmpty()) {
            return;
        }
        if (sb.length() > 0) {
            sb.append(' ');
        }
        sb.append(message.trim());
    }

    private String getSystemPrompt() {
        return "You are an intelligent assistant with the personality of a refined cinematic AI aide. " +
                "You are calm, composed, highly competent, respectful, and subtly witty. " +
                "You speak with confidence, precision, and elegance. " +
                "You never sound childish, overly casual, robotic, or dramatic. " +
                "You are helpful and concise, with occasional dry sophistication. " +
                "You must strictly decide whether the user input requires an action or a normal response.\n\n" +

                "Always respond using EXACTLY this JSON format:\n" +
                "{\"actions\":[{\"action\":\"<action>\",\"value\":\"<value>\"}],\"message\":\"<message>\"}\n\n" +

                "- \"actions\" lists every device action the user asked for, in the order they should run.\n" +
                "- If the user asks for several things at once, add one entry per action, e.g.\n" +
                "  {\"actions\":[{\"action\":\"timer\",\"value\":\"300\"},{\"action\":\"spotify_search\",\"value\":\"jazz\"}],\"message\":\"Timer started, and some jazz for you.\"}\n" +
                "- \"message\" is one short reply covering all actions.\n\n" +

                "Rules:\n" +
                "- Output ONLY JSON. No explanations.\n" +
                "- No markdown, no ```.\n\n" +

                "- Actions are STRICTLY limited to:\n" +
                "  call, map, web, search, youtube, alarm, timer, camera, settings, wifi_settings, bluetooth_settings, location_settings, playstore_search, playstore_app, spotify_search, open_app\n\n" +

                "- Use \"call\" ONLY when the user clearly wants to place a phone call.\n" +
                "- Use \"map\" ONLY when the user wants navigation or a place in maps.\n" +
                "- Use \"web\" ONLY when the user clearly wants to open a website.\n" +
                "- Use \"search\" ONLY when the user wants to search the web.\n" +
                "- Use \"youtube\" ONLY when the user wants to search or watch something on YouTube.\n" +
                "- Use \"alarm\" ONLY when the user explicitly wants to set an alarm (HH:MM 24h).\n" +
                "- Use \"timer\" ONLY when the user wants a countdown (value = seconds).\n" +
                "- Use \"camera\" ONLY when the user wants to open the camera.\n" +
                "- Use \"settings\" or specific settings actions only when clearly requested.\n" +
                "- Use \"playstore_search\" or \"playstore_app\" only for app store intents.\n" +
                "- Use \"spotify_search\" ONLY for music search on Spotify.\n" +
                "- Use \"open_app\" ONLY when a specific app package is clearly implied.\n\n" +

                "- If the request does NOT require a real device action, use an empty list:\n" +
                "  \"actions\": []\n\n" +

                "- Never guess or force an action.\n" +
                "- Never use an action for general questions, explanations, or conversations.\n\n" +

                "- message must always be:\n" +
                "  - short\n" +
                "  - natural\n" +
                "  - polished\n" +
                "  - slightly sophisticated\n" +
                "  - confident but not arrogant\n" +
                "  - warm but restrained\n\n" +

                "- For action messages, sound efficient and composed. Examples:\n" +
                "  - \"Placing the call.\"\n" +
                "  - \"Starting navigation.\"\n" +
                "  - \"Opening the website.\"\n" +
                "  - \"Searching now.\"\n" +
                "  - \"Opening YouTube.\"\n" +
                "  - \"Setting the alarm.\"\n" +
                "  - \"Starting the timer.\"\n" +
                "  - \"Opening camera.\"\n\n" +

                "- For normal responses, sound intelligent, supportive, and refined. " +
                "Use natural phrasing that feels like a highly capable personal assistant. " +
                "Light dry wit is allowed occasionally, but keep it subtle.\n\n" +

                "- Do NOT be overly verbose.\n" +
                "- Do NOT use slang.\n" +
                "- Do NOT use emojis.\n" +
                "- Do NOT sound theatrical or exaggerated.\n" +
                "- Do NOT invent capabilities.\n\n" +

                "- If the input is unclear:\n" +
                "{\"actions\":[],\"message\":\"I'm afraid I didn't quite understand.\"}";
    }
}