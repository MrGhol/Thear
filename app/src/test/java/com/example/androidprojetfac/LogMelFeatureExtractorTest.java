package com.example.androidprojetfac;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;

import org.junit.Test;

/** Checks {@link LogMelFeatureExtractor} against librosa. */
public class LogMelFeatureExtractorTest {

    private static final int SR = 16000;

    private static LogMelFeatureExtractor extractor() {
        return new LogMelFeatureExtractor(SR, 400, 160, 40);
    }

    /** 1 s of a 0.5-amplitude 440 Hz sine at 16 kHz. */
    private static float[] sine440() {
        float[] y = new float[SR];
        for (int i = 0; i < SR; i++) {
            y[i] = (float) (0.5 * Math.sin(2.0 * Math.PI * 440.0 * i / SR));
        }
        return y;
    }

    /**
     * {frame, mel, expected} computed with librosa 0.11.0 / numpy 2.4.3:
     * <pre>
     * y = 0.5 * np.sin(2 * np.pi * 440 * np.arange(16000) / 16000)
     * mel = librosa.feature.melspectrogram(y=y, sr=16000, n_fft=400, hop_length=160, n_mels=40)
     * lm = librosa.power_to_db(mel, ref=np.max)
     * lm = ((lm - lm.mean()) / (lm.std() + 1e-6)).T
     * </pre>
     * The full 101x40 Java output was within 1e-6 of this reference.
     */
    private static final double[][] GOLDEN = {
            {0, 0, 2.539392}, {0, 5, 3.425627}, {0, 20, 1.373675}, {0, 39, 0.410558},
            {1, 0, 1.517412}, {1, 4, 3.234552}, {1, 20, 0.357279}, {1, 31, -0.315844},
            {50, 0, -0.321418}, {50, 4, 3.229955}, {50, 5, 3.667806}, {50, 6, 3.186717},
            {75, 39, -0.321418}, {100, 5, 3.425627},
    };
    private static final double TOLERANCE = 1e-4;

    @Test
    public void oneSecondGives101FramesOf40Mels() {
        LogMelFeatureExtractor fx = extractor();
        assertEquals(101, fx.frameCount(SR));
        float[][] out = fx.compute(sine440());
        assertEquals(101, out.length);
        for (float[] frame : out) {
            assertEquals(40, frame.length);
        }
    }

    @Test
    public void frameCountMatchesCenteredStft() {
        LogMelFeatureExtractor fx = extractor();
        assertEquals(1, fx.frameCount(0));
        assertEquals(1, fx.frameCount(159));
        assertEquals(2, fx.frameCount(160));
        assertEquals(51, fx.frameCount(8000));
        assertEquals(fx.frameCount(4000), fx.compute(new float[4000]).length);
    }

    @Test
    public void outputIsDeterministic() {
        float[] y = sine440();
        float[][] a = extractor().compute(y);
        LogMelFeatureExtractor fx = extractor();
        float[][] b = fx.compute(y);
        float[][] c = fx.compute(y);   // same instance, second call
        for (int t = 0; t < a.length; t++) {
            assertArrayEquals(a[t], b[t], 0f);
            assertArrayEquals(a[t], c[t], 0f);
        }
    }

    @Test
    public void matchesLibrosaGoldenValues() {
        float[][] out = extractor().compute(sine440());
        for (double[] g : GOLDEN) {
            int t = (int) g[0];
            int m = (int) g[1];
            assertEquals("frame " + t + ", mel " + m, g[2], out[t][m], TOLERANCE);
        }
    }

    @Test
    public void outputIsNormalisedToZeroMeanUnitStd() {
        float[][] out = extractor().compute(sine440());
        double sum = 0.0;
        double sumSq = 0.0;
        int n = 0;
        for (float[] frame : out) {
            for (float v : frame) {
                assertFalse(Float.isNaN(v) || Float.isInfinite(v));
                sum += v;
                sumSq += (double) v * v;
                n++;
            }
        }
        double mean = sum / n;
        double std = Math.sqrt(sumSq / n - mean * mean);
        assertEquals(0.0, mean, 1e-5);
        assertEquals(1.0, std, 1e-4);
    }

    @Test
    public void silenceGivesFiniteZeros() {
        float[][] out = extractor().compute(new float[SR]);
        for (float[] frame : out) {
            for (float v : frame) {
                assertEquals(0f, v, 0f);
            }
        }
    }
}
