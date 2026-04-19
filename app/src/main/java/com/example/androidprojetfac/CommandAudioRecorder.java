package com.example.androidprojetfac;

import android.Manifest;
import android.annotation.SuppressLint;
import android.content.Context;
import android.content.pm.PackageManager;
import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.MediaRecorder;

import androidx.core.content.ContextCompat;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;

public class CommandAudioRecorder {

    public interface RecordCallback {
        void onSuccess(File wavFile);
        void onError(String error);
    }

    private static final int SAMPLE_RATE = 16000;
    private static final int CHANNEL_CONFIG = AudioFormat.CHANNEL_IN_MONO;
    private static final int AUDIO_FORMAT = AudioFormat.ENCODING_PCM_16BIT;

    private final Context context;
    private volatile boolean recording = false;

    public CommandAudioRecorder(Context context) {
        this.context = context.getApplicationContext();
    }

    public boolean isRecording() {
        return recording;
    }

    public void stop() {
        recording = false;
    }

    @SuppressLint("MissingPermission")
    public void recordOnce(int maxDurationMs, RecordCallback callback) {
        if (recording) {
            callback.onError("Recorder is already running");
            return;
        }

        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO)
                != PackageManager.PERMISSION_GRANTED) {
            callback.onError("RECORD_AUDIO permission not granted");
            return;
        }

        new Thread(() -> {
            AudioRecord audioRecord = null;

            try {
                int minBuffer = AudioRecord.getMinBufferSize(
                        SAMPLE_RATE,
                        CHANNEL_CONFIG,
                        AUDIO_FORMAT
                );

                if (minBuffer <= 0) {
                    callback.onError("Invalid recorder buffer size");
                    return;
                }

                int bufferSize = Math.max(minBuffer, 4096);

                audioRecord = new AudioRecord(
                        MediaRecorder.AudioSource.MIC,
                        SAMPLE_RATE,
                        CHANNEL_CONFIG,
                        AUDIO_FORMAT,
                        bufferSize
                );

                if (audioRecord.getState() != AudioRecord.STATE_INITIALIZED) {
                    callback.onError("AudioRecord failed to initialize");
                    return;
                }

                recording = true;
                audioRecord.startRecording();

                byte[] buffer = new byte[bufferSize];
                ByteArrayOutputStream pcmStream = new ByteArrayOutputStream();

                long startTime = System.currentTimeMillis();
                long silenceStart = -1L;

                while (recording) {
                    int read = audioRecord.read(buffer, 0, buffer.length);
                    if (read > 0) {
                        pcmStream.write(buffer, 0, read);

                        double rms = computeRms16(buffer, read);

                        if (rms < 700) {
                            if (silenceStart < 0) {
                                silenceStart = System.currentTimeMillis();
                            }
                        } else {
                            silenceStart = -1L;
                        }

                        long elapsed = System.currentTimeMillis() - startTime;
                        if (elapsed >= maxDurationMs) {
                            break;
                        }

                        // stop after about 1.2 sec of silence, but only after 1 sec total audio
                        if (elapsed > 1000 && silenceStart > 0 &&
                                (System.currentTimeMillis() - silenceStart) > 1200) {
                            break;
                        }
                    }
                }

                audioRecord.stop();
                audioRecord.release();
                audioRecord = null;
                recording = false;

                byte[] pcmData = pcmStream.toByteArray();
                if (pcmData.length == 0) {
                    callback.onError("No audio captured");
                    return;
                }

                File outFile = new File(context.getCacheDir(),
                        "command_" + System.currentTimeMillis() + ".wav");

                writeWavFile(outFile, pcmData, SAMPLE_RATE, 1, 16);
                callback.onSuccess(outFile);

            } catch (Exception e) {
                callback.onError(e.getMessage() != null ? e.getMessage() : "Recording failed");
            } finally {
                recording = false;

                try {
                    if (audioRecord != null) {
                        audioRecord.stop();
                    }
                } catch (Exception ignored) {}

                try {
                    if (audioRecord != null) {
                        audioRecord.release();
                    }
                } catch (Exception ignored) {}
            }
        }, "CommandAudioRecorderThread").start();
    }

    private static double computeRms16(byte[] data, int length) {
        long sum = 0;
        int count = 0;

        for (int i = 0; i + 1 < length; i += 2) {
            short sample = (short) ((data[i] & 0xff) | (data[i + 1] << 8));
            sum += (long) sample * sample;
            count++;
        }

        if (count == 0) return 0.0;
        return Math.sqrt((double) sum / count);
    }

    private static void writeWavFile(File file, byte[] pcmData, int sampleRate, int channels, int bitsPerSample) throws Exception {
        try (FileOutputStream fos = new FileOutputStream(file)) {
            int byteRate = sampleRate * channels * bitsPerSample / 8;
            int dataSize = pcmData.length;
            int chunkSize = 36 + dataSize;

            fos.write(new byte[] {
                    'R','I','F','F',
                    (byte) (chunkSize & 0xff),
                    (byte) ((chunkSize >> 8) & 0xff),
                    (byte) ((chunkSize >> 16) & 0xff),
                    (byte) ((chunkSize >> 24) & 0xff),
                    'W','A','V','E',
                    'f','m','t',' ',
                    16,0,0,0,
                    1,0,
                    (byte) channels,0,
                    (byte) (sampleRate & 0xff),
                    (byte) ((sampleRate >> 8) & 0xff),
                    (byte) ((sampleRate >> 16) & 0xff),
                    (byte) ((sampleRate >> 24) & 0xff),
                    (byte) (byteRate & 0xff),
                    (byte) ((byteRate >> 8) & 0xff),
                    (byte) ((byteRate >> 16) & 0xff),
                    (byte) ((byteRate >> 24) & 0xff),
                    (byte) (channels * bitsPerSample / 8),0,
                    (byte) bitsPerSample,0,
                    'd','a','t','a',
                    (byte) (dataSize & 0xff),
                    (byte) ((dataSize >> 8) & 0xff),
                    (byte) ((dataSize >> 16) & 0xff),
                    (byte) ((dataSize >> 24) & 0xff),
            });

            fos.write(pcmData);
            fos.flush();
        }
    }
}