package com.example.androidprojetfac;

import android.Manifest;
import android.annotation.SuppressLint;
import android.content.Context;
import android.content.pm.PackageManager;
import android.content.res.AssetFileDescriptor;
import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.MediaRecorder;
import android.util.Log;

import com.google.android.gms.tasks.Tasks;
import com.google.android.gms.tflite.java.TfLite;

import org.tensorflow.lite.InterpreterApi;
import org.tensorflow.lite.InterpreterApi.Options.TfLiteRuntime;

import java.io.FileInputStream;
import java.nio.MappedByteBuffer;
import java.nio.channels.FileChannel;

/**
 * WakeWordEngine
 *
 * Current version:
 * - loads TFLite model from assets
 * - initializes Play Services TFLite runtime
 * - logs input/output shapes
 * - runs dummy inference once
 * - opens microphone with AudioRecord
 * - keeps a rolling 1-second audio window
 * - runs live inference every 250 ms
 * - triggers listener with threshold + cooldown
 *
 * IMPORTANT:
 * waveformToInputTensor() computes a native log-mel spectrogram for the model input.
 * Keep it in parity with the Python/librosa preprocessing used during training.
 */
public class WakeWordEngine {

    public interface Listener {
        void onWakeWordDetected();
        void onWakeWordError(String error);
    }

    private static final String TAG = "WakeWordEngine";
    private static final String MODEL_FILE = "wake_word.tflite";

    // Audio config
    private static final int SAMPLE_RATE = 16000;
    private static final int WINDOW_SAMPLES = 16000; // 1 second
    private static final int STEP_SAMPLES = 4000;    // 250 ms
    private static final int N_FFT = 400;
    private static final int HOP_LENGTH = 160;
    private static final float LOG_EPSILON = 1e-6f;

    // Detection config
    private static final float DETECTION_THRESHOLD = 0.92f;
    private static final float DETECTION_RESET_THRESHOLD = 0.55f;
    private static final int REQUIRED_CONSECUTIVE_DETECTIONS = 5;
    private static final long DETECTION_COOLDOWN_MS = 4000L;

    private final Context context;
    private final Listener listener;

    private InterpreterApi interpreter;
    private AudioRecord audioRecord;

    private int[] inputShape;
    private int[] outputShape;

    private int inputBatch = 1;
    private int inputHeight = 1;
    private int inputWidth = 1;
    private int inputChannels = 1;

    private int outputBatch = 1;
    private int outputClasses = 1;

    private volatile boolean running = false;
    private Thread workerThread;
    private long lastDetectionTimeMs = 0L;
    private int consecutiveDetectionFrames = 0;

    private float[] hannWindow;
    private float[][] melFilterBank;
    private float[][] dftCosTable;
    private float[][] dftSinTable;

    public WakeWordEngine(Context context, Listener listener) throws Exception {
        this.context = context.getApplicationContext();
        this.listener = listener;

        initInterpreter();
        inspectModel();
        runDummyInference();
    }

    private void initInterpreter() throws Exception {
        Tasks.await(TfLite.initialize(context));

        MappedByteBuffer modelBuffer = loadModelFile(context, MODEL_FILE);

        InterpreterApi.Options options = new InterpreterApi.Options()
                .setRuntime(TfLiteRuntime.FROM_SYSTEM_ONLY)
                .setNumThreads(2);

        interpreter = InterpreterApi.create(modelBuffer, options);
        Log.d(TAG, "TFLite interpreter created successfully");
    }

    private void inspectModel() {
        if (interpreter == null) {
            throw new IllegalStateException("Interpreter is null");
        }

        inputShape = interpreter.getInputTensor(0).shape();
        outputShape = interpreter.getOutputTensor(0).shape();

        Log.d(TAG, "Input shape: " + shapeToString(inputShape));
        Log.d(TAG, "Output shape: " + shapeToString(outputShape));

        if (inputShape.length == 4) {
            inputBatch = inputShape[0];
            inputHeight = inputShape[1];
            inputWidth = inputShape[2];
            inputChannels = inputShape[3];
        } else if (inputShape.length == 3) {
            inputBatch = inputShape[0];
            inputHeight = inputShape[1];
            inputWidth = inputShape[2];
            inputChannels = 1;
        } else if (inputShape.length == 2) {
            inputBatch = inputShape[0];
            inputHeight = 1;
            inputWidth = inputShape[1];
            inputChannels = 1;
        } else {
            throw new IllegalStateException("Unsupported input tensor rank: " + inputShape.length);
        }

        if (outputShape.length == 2) {
            outputBatch = outputShape[0];
            outputClasses = outputShape[1];
        } else if (outputShape.length == 1) {
            outputBatch = 1;
            outputClasses = outputShape[0];
        } else {
            throw new IllegalStateException("Unsupported output tensor rank: " + outputShape.length);
        }
    }

    private void runDummyInference() {
        if (interpreter == null) {
            throw new IllegalStateException("Interpreter is null");
        }

        float[][][][] input4d = new float[inputBatch][inputHeight][inputWidth][inputChannels];
        float[][] output2d = new float[outputBatch][outputClasses];

        interpreter.run(input4d, output2d);

        StringBuilder sb = new StringBuilder();
        sb.append("Dummy inference output: [");
        for (int i = 0; i < outputClasses; i++) {
            sb.append(output2d[0][i]);
            if (i < outputClasses - 1) sb.append(", ");
        }
        sb.append("]");

        Log.d(TAG, sb.toString());
    }

    public synchronized void start() {
        if (running) {
            Log.d(TAG, "Wake engine already running");
            return;
        }

        if (interpreter == null) {
            notifyError("Interpreter not initialized");
            return;
        }

        if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO)
                != PackageManager.PERMISSION_GRANTED) {
            notifyError("RECORD_AUDIO permission not granted");
            return;
        }

        running = true;
        consecutiveDetectionFrames = 0;

        workerThread = new Thread(() -> {
            Log.d(TAG, "Wake engine thread started");

            short[] ringBuffer = new short[WINDOW_SAMPLES];
            short[] readBuffer = new short[STEP_SAMPLES];

            try {
                audioRecord = createAudioRecord();
                audioRecord.startRecording();

                int filled = 0;

                while (running) {
                    int read = audioRecord.read(readBuffer, 0, readBuffer.length);

                    if (read <= 0) {
                        continue;
                    }

                    if (filled < WINDOW_SAMPLES) {
                        int toCopy = Math.min(read, WINDOW_SAMPLES - filled);
                        System.arraycopy(readBuffer, 0, ringBuffer, filled, toCopy);
                        filled += toCopy;

                        if (filled < WINDOW_SAMPLES) {
                            continue;
                        }

                        if (toCopy < read) {
                            int extra = read - toCopy;
                            shiftLeft(ringBuffer, extra);
                            System.arraycopy(readBuffer, toCopy, ringBuffer, WINDOW_SAMPLES - extra, extra);
                        }
                    } else {
                        int shift = Math.min(read, WINDOW_SAMPLES);
                        shiftLeft(ringBuffer, shift);
                        System.arraycopy(readBuffer, read - shift, ringBuffer, WINDOW_SAMPLES - shift, shift);
                    }

                    float[] waveform = shortToFloat(ringBuffer);
                    float[][][][] inputTensor = waveformToInputTensor(waveform);
                    float[] output = runInference(inputTensor);
                    float wakeScore = extractWakeScore(output);

                    Log.d(TAG, "Wake score: " + wakeScore);

                    long now = System.currentTimeMillis();
                    if (now - lastDetectionTimeMs < DETECTION_COOLDOWN_MS) {
                        consecutiveDetectionFrames = 0;
                        continue;
                    }

                    if (wakeScore >= DETECTION_THRESHOLD) {
                        consecutiveDetectionFrames++;
                    } else if (wakeScore <= DETECTION_RESET_THRESHOLD) {
                        consecutiveDetectionFrames = 0;
                    } else if (consecutiveDetectionFrames > 0) {
                        consecutiveDetectionFrames--;
                    }

                    if (consecutiveDetectionFrames >= REQUIRED_CONSECUTIVE_DETECTIONS) {
                        lastDetectionTimeMs = now;
                        consecutiveDetectionFrames = 0;
                        Log.d(TAG, "Wake word detected after consecutive frames");

                        if (listener != null) {
                            listener.onWakeWordDetected();
                        }
                    }
                }

            } catch (SecurityException se) {
                notifyError("Microphone permission denied");
            } catch (Exception e) {
                notifyError("Wake engine loop failed: " + safeMessage(e));
            } finally {
                try {
                    if (audioRecord != null) {
                        audioRecord.stop();
                    }
                } catch (Exception ignored) {
                }

                try {
                    if (audioRecord != null) {
                        audioRecord.release();
                    }
                } catch (Exception ignored) {
                }

                audioRecord = null;
                running = false;
                consecutiveDetectionFrames = 0;
                Log.d(TAG, "Wake engine thread stopped");
            }
        }, "WakeWordEngineThread");

        workerThread.start();
    }

    public synchronized void stop() {
        running = false;
        consecutiveDetectionFrames = 0;

        if (workerThread != null) {
            workerThread.interrupt();
            workerThread = null;
        }

        try {
            if (audioRecord != null) {
                audioRecord.stop();
            }
        } catch (Exception ignored) {
        }
    }

    public boolean isRunning() {
        return running;
    }

    public synchronized void release() {
        stop();

        try {
            if (audioRecord != null) {
                audioRecord.release();
            }
        } catch (Exception ignored) {
        }
        audioRecord = null;

        if (interpreter != null) {
            interpreter.close();
            interpreter = null;
        }
    }

    public synchronized float[] runInference(float[][][][] inputTensor) {
        if (interpreter == null) {
            throw new IllegalStateException("Interpreter not initialized");
        }

        float[][] output = new float[outputBatch][outputClasses];
        interpreter.run(inputTensor, output);
        return output[0];
    }

    public int[] getInputShape() {
        return inputShape;
    }

    public int[] getOutputShape() {
        return outputShape;
    }

    @SuppressLint("MissingPermission")
    private AudioRecord createAudioRecord() {
        int minBuffer = AudioRecord.getMinBufferSize(
                SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT
        );

        if (minBuffer <= 0) {
            throw new IllegalStateException("Invalid AudioRecord min buffer size: " + minBuffer);
        }

        int recordBufferSize = Math.max(minBuffer, WINDOW_SAMPLES * 2);

        AudioRecord record = new AudioRecord(
                MediaRecorder.AudioSource.MIC,
                SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                recordBufferSize
        );

        if (record.getState() != AudioRecord.STATE_INITIALIZED) {
            throw new IllegalStateException("AudioRecord failed to initialize");
        }

        return record;
    }

    private void shiftLeft(short[] array, int count) {
        if (count <= 0 || count >= array.length) {
            return;
        }
        System.arraycopy(array, count, array, 0, array.length - count);
    }

    private float[] shortToFloat(short[] pcm) {
        float[] out = new float[pcm.length];
        for (int i = 0; i < pcm.length; i++) {
            out[i] = pcm[i] / 32768.0f;
        }
        return out;
    }

    private float[][][][] waveformToInputTensor(float[] waveform) {
        float[][] mel = computeLogMelSpectrogram(waveform);
        float[][][][] input = new float[1][inputHeight][inputWidth][inputChannels];

        for (int t = 0; t < inputHeight; t++) {
            for (int m = 0; m < inputWidth; m++) {
                for (int c = 0; c < inputChannels; c++) {
                    input[0][t][m][c] = mel[t][m];
                }
            }
        }

        return input;
    }

    private float[][] computeLogMelSpectrogram(float[] waveform) {
        ensureFeatureExtractionTables();

        int nFrames = inputHeight;
        int nMels = inputWidth;
        int nFreqs = N_FFT / 2 + 1;

        float[][] melSpectrogram = new float[nFrames][nMels];
        int pad = N_FFT / 2;
        float[] padded = new float[waveform.length + 2 * pad];
        System.arraycopy(waveform, 0, padded, pad, waveform.length);

        float[] frameBuffer = new float[N_FFT];
        float[] power = new float[nFreqs];

        for (int frame = 0; frame < nFrames; frame++) {
            int start = frame * HOP_LENGTH;

            for (int i = 0; i < N_FFT; i++) {
                int idx = start + i;
                float sample = idx < padded.length ? padded[idx] : 0f;
                frameBuffer[i] = sample * hannWindow[i];
            }

            computePowerSpectrum(frameBuffer, power);

            for (int m = 0; m < nMels; m++) {
                float sum = 0f;
                for (int k = 0; k < nFreqs; k++) {
                    sum += power[k] * melFilterBank[m][k];
                }
                melSpectrogram[frame][m] = (float) Math.log(sum + LOG_EPSILON);
            }
        }

        float mean = 0f;
        float var = 0f;
        int count = nFrames * nMels;

        for (int t = 0; t < nFrames; t++) {
            for (int m = 0; m < nMels; m++) {
                mean += melSpectrogram[t][m];
            }
        }
        mean /= count;

        for (int t = 0; t < nFrames; t++) {
            for (int m = 0; m < nMels; m++) {
                float d = melSpectrogram[t][m] - mean;
                var += d * d;
            }
        }

        float std = (float) Math.sqrt(var / count) + 1e-6f;

        for (int t = 0; t < nFrames; t++) {
            for (int m = 0; m < nMels; m++) {
                melSpectrogram[t][m] = (melSpectrogram[t][m] - mean) / std;
            }
        }

        Log.d(TAG, "Mel[0][0]: " + melSpectrogram[0][0]);
        Log.d(TAG, "Mel mean/std computed");

        return melSpectrogram;
    }

    private void ensureFeatureExtractionTables() {
        if (hannWindow == null) {
            hannWindow = createHannWindow(N_FFT);
        }
        if (melFilterBank == null || melFilterBank.length != inputWidth) {
            melFilterBank = createMelFilterBank(N_FFT, inputWidth);
        }
        if (dftCosTable == null || dftSinTable == null) {
            createDftTables(N_FFT);
        }
    }

    private float[] createHannWindow(int nFft) {
        float[] window = new float[nFft];
        for (int i = 0; i < nFft; i++) {
            window[i] = (float) (0.5 - 0.5 * Math.cos(2 * Math.PI * i / (nFft - 1)));
        }
        return window;
    }

    private void computePowerSpectrum(float[] frame, float[] power) {
        for (int k = 0; k < power.length; k++) {
            double real = 0.0;
            double imag = 0.0;
            float[] cosRow = dftCosTable[k];
            float[] sinRow = dftSinTable[k];

            for (int n = 0; n < frame.length; n++) {
                real += frame[n] * cosRow[n];
                imag -= frame[n] * sinRow[n];
            }

            power[k] = (float) (real * real + imag * imag);
        }
    }

    private void createDftTables(int nFft) {
        int nFreqs = nFft / 2 + 1;
        dftCosTable = new float[nFreqs][nFft];
        dftSinTable = new float[nFreqs][nFft];

        for (int k = 0; k < nFreqs; k++) {
            for (int n = 0; n < nFft; n++) {
                double angle = 2.0 * Math.PI * k * n / nFft;
                dftCosTable[k][n] = (float) Math.cos(angle);
                dftSinTable[k][n] = (float) Math.sin(angle);
            }
        }
    }

    private float[][] createMelFilterBank(int nFft, int nMels) {
        int nFreqs = nFft / 2 + 1;
        float[][] filter = new float[nMels][nFreqs];

        float fMin = 0f;
        float fMax = SAMPLE_RATE / 2f;

        float melMin = hzToMel(fMin);
        float melMax = hzToMel(fMax);

        float[] melPoints = new float[nMels + 2];
        for (int i = 0; i < melPoints.length; i++) {
            melPoints[i] = melMin + (melMax - melMin) * i / (nMels + 1);
        }

        int[] bin = new int[nMels + 2];
        for (int i = 0; i < bin.length; i++) {
            float hz = melToHz(melPoints[i]);
            bin[i] = Math.min(nFreqs - 1, (int) ((nFft + 1) * hz / SAMPLE_RATE));
        }

        for (int m = 1; m <= nMels; m++) {
            int left = bin[m - 1];
            int center = bin[m];
            int right = bin[m + 1];

            if (center > left) {
                for (int k = left; k < center; k++) {
                    filter[m - 1][k] = (k - left) / (float) (center - left);
                }
            }

            if (right > center) {
                for (int k = center; k < right; k++) {
                    filter[m - 1][k] = (right - k) / (float) (right - center);
                }
            }
        }

        return filter;
    }

    private float hzToMel(float hz) {
        return 2595f * (float) Math.log10(1f + hz / 700f);
    }

    private float melToHz(float mel) {
        return 700f * ((float) Math.pow(10f, mel / 2595f) - 1f);
    }

    private float extractWakeScore(float[] output) {
        if (output == null || output.length == 0) {
            return 0f;
        }

        if (output.length == 1) {
            return output[0];
        }

        return output[1];
    }

    private void notifyError(String error) {
        Log.e(TAG, error);
        if (listener != null) {
            listener.onWakeWordError(error);
        }
    }

    private static String safeMessage(Exception e) {
        return e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName();
    }

    private static String shapeToString(int[] shape) {
        if (shape == null || shape.length == 0) return "[]";

        StringBuilder sb = new StringBuilder("[");
        for (int i = 0; i < shape.length; i++) {
            sb.append(shape[i]);
            if (i < shape.length - 1) sb.append(", ");
        }
        sb.append("]");
        return sb.toString();
    }

    private static MappedByteBuffer loadModelFile(Context context, String assetName) throws Exception {
        AssetFileDescriptor fileDescriptor = context.getAssets().openFd(assetName);
        FileInputStream inputStream = new FileInputStream(fileDescriptor.getFileDescriptor());
        FileChannel fileChannel = inputStream.getChannel();

        long startOffset = fileDescriptor.getStartOffset();
        long declaredLength = fileDescriptor.getDeclaredLength();

        return fileChannel.map(FileChannel.MapMode.READ_ONLY, startOffset, declaredLength);
    }
}
