package com.example.androidprojetfac;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.UUID;

public class AssistantBackendClient {

    private static final String PREFS_NAME = "LLMSettings";
    private static final String COMPAT_PREFS_NAME = "AssistantSettings";
    private static final String KEY_BACKEND_URL = "assistant_backend_url";

    private final Context context;

    public AssistantBackendClient(Context context) {
        this.context = context.getApplicationContext();
    }

    public static class AssistantResult {
        public final boolean ok;
        public final String transcript;
        public final String reply;
        public final String action;
        public final String value;
        public final double sttSec;
        public final double llmSec;
        public final double totalSec;
        public final String error;

        public AssistantResult(
                boolean ok,
                String transcript,
                String reply,
                String action,
                String value,
                double sttSec,
                double llmSec,
                double totalSec,
                String error
        ) {
            this.ok = ok;
            this.transcript = transcript;
            this.reply = reply;
            this.action = action;
            this.value = value;
            this.sttSec = sttSec;
            this.llmSec = llmSec;
            this.totalSec = totalSec;
            this.error = error;
        }
    }

    public interface AssistantCallback {
        void onSuccess(AssistantResult result);
        void onError(String error);
    }

    public void processAudio(File audioFile, AssistantCallback callback) {
        if (audioFile == null || !audioFile.exists() || audioFile.length() == 0) {
            callback.onError("Audio file is missing");
            return;
        }

        String backendUrl = getBackendUrl();

        if (backendUrl.isEmpty()) {
            callback.onError("Backend URL is empty. Open Settings and enter the /assistant endpoint.");
            return;
        }

        new Thread(() -> {
            HttpURLConnection conn = null;
            try {
                String boundary = "----VoiceAssistantBoundary" + UUID.randomUUID();
                URL url = new URL(backendUrl);
                conn = (HttpURLConnection) url.openConnection();

                conn.setRequestMethod("POST");
                conn.setDoOutput(true);
                conn.setDoInput(true);
                conn.setUseCaches(false);
                conn.setConnectTimeout(15000);
                conn.setReadTimeout(120000);
                conn.setRequestProperty("Content-Type", "multipart/form-data; boundary=" + boundary);
                conn.setRequestProperty("Accept", "application/json");

                try (DataOutputStream out = new DataOutputStream(conn.getOutputStream())) {
                    writeFilePart(out, boundary, "file", audioFile);
                    out.writeBytes("--" + boundary + "--\r\n");
                    out.flush();
                }

                int code = conn.getResponseCode();
                InputStream stream = code >= 200 && code < 300
                        ? conn.getInputStream()
                        : conn.getErrorStream();
                String response = readStream(stream);

                if (code < 200 || code >= 300) {
                    String message = "Backend HTTP " + code;
                    if (!response.isEmpty()) {
                        message += ": " + response;
                    }
                    callback.onError(message);
                    return;
                }

                JSONObject json = new JSONObject(response);

                boolean ok = json.optBoolean("ok", false);
                String transcript = json.optString("transcript", "");
                String reply = json.optString("reply", "");
                String action = json.optString("action", "none");
                String value = json.optString("value", "");
                String error = json.optString("error", "");

                JSONObject timing = json.optJSONObject("timing");
                double sttSec = timing != null ? timing.optDouble("stt_sec", 0.0) : 0.0;
                double llmSec = timing != null ? timing.optDouble("llm_sec", 0.0) : 0.0;
                double totalSec = timing != null ? timing.optDouble("total_sec", 0.0) : 0.0;

                if (!ok) {
                    callback.onError(error.isEmpty() ? "Backend returned ok=false" : error);
                    return;
                }

                callback.onSuccess(new AssistantResult(
                        true,
                        transcript,
                        reply,
                        action,
                        value,
                        sttSec,
                        llmSec,
                        totalSec,
                        error
                ));

            } catch (Exception e) {
                callback.onError(e.getMessage() != null ? e.getMessage() : "Unknown backend error");
            } finally {
                if (conn != null) {
                    conn.disconnect();
                }
            }
        }, "AssistantBackendClientThread").start();
    }

    private String getBackendUrl() {
        SharedPreferences prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        String backendUrl = prefs.getString(KEY_BACKEND_URL, "").trim();

        if (backendUrl.isEmpty()) {
            SharedPreferences compatPrefs = context.getSharedPreferences(COMPAT_PREFS_NAME, Context.MODE_PRIVATE);
            backendUrl = compatPrefs.getString(KEY_BACKEND_URL, "").trim();
        }

        return normalizeBackendUrl(backendUrl);
    }

    private static String normalizeBackendUrl(String rawValue) {
        String url = rawValue == null ? "" : rawValue.trim();

        if (url.isEmpty()) {
            return "";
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

        return url;
    }

    private static void writeFilePart(
            DataOutputStream out,
            String boundary,
            String fieldName,
            File file
    ) throws Exception {
        String fileName = file.getName();

        out.writeBytes("--" + boundary + "\r\n");
        out.writeBytes("Content-Disposition: form-data; name=\"" + fieldName + "\"; filename=\"" + fileName + "\"\r\n");
        out.writeBytes("Content-Type: audio/wav\r\n\r\n");

        try (FileInputStream fis = new FileInputStream(file)) {
            byte[] buffer = new byte[8192];
            int count;
            while ((count = fis.read(buffer)) != -1) {
                out.write(buffer, 0, count);
            }
        }

        out.writeBytes("\r\n");
    }

    private static String readStream(InputStream inputStream) throws Exception {
        if (inputStream == null) {
            return "";
        }

        StringBuilder sb = new StringBuilder();
        try (BufferedReader br = new BufferedReader(
                new InputStreamReader(inputStream, StandardCharsets.UTF_8)
        )) {
            String line;
            while ((line = br.readLine()) != null) {
                sb.append(line);
            }
        }

        return sb.toString();
    }
}
