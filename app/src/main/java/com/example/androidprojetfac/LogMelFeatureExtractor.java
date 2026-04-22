package com.example.androidprojetfac;

/**
 * Log-mel feature extraction that reproduces the training preprocessing:
 *
 * <pre>
 * mel = librosa.feature.melspectrogram(y=y, sr=16000, n_fft=400, hop_length=160, n_mels=40)
 * log_mel = librosa.power_to_db(mel, ref=np.max)
 * log_mel = (log_mel - log_mel.mean()) / (log_mel.std() + 1e-6)
 * log_mel = log_mel.T   # [frames][mels]
 * </pre>
 *
 * librosa defaults that matter here: centered frames with zero padding of n_fft / 2,
 * periodic Hann window, power spectrum (|X|^2), Slaney mel scale with Slaney area
 * normalisation (fmin = 0, fmax = sr / 2), and power_to_db with amin = 1e-10 and
 * top_db = 80 relative to the spectrogram maximum.
 *
 * Plain Java with no Android dependencies so it can be checked against librosa off-device.
 */
public final class LogMelFeatureExtractor {

    private static final double AMIN = 1e-10;
    private static final double TOP_DB = 80.0;
    private static final double NORM_EPSILON = 1e-6;

    private final int nFft;
    private final int hopLength;
    private final int nMels;
    private final int nFreqs;

    private final double[] window;
    private final double[][] melWeights;
    private final double[][] dftCos;
    private final double[][] dftSin;

    public LogMelFeatureExtractor(int sampleRate, int nFft, int hopLength, int nMels) {
        this.nFft = nFft;
        this.hopLength = hopLength;
        this.nMels = nMels;
        this.nFreqs = nFft / 2 + 1;

        window = periodicHann(nFft);
        melWeights = slaneyMelFilterBank(sampleRate, nFft, nMels);

        dftCos = new double[nFreqs][nFft];
        dftSin = new double[nFreqs][nFft];
        for (int k = 0; k < nFreqs; k++) {
            for (int n = 0; n < nFft; n++) {
                double angle = 2.0 * Math.PI * ((long) k * n % nFft) / nFft;
                dftCos[k][n] = Math.cos(angle);
                dftSin[k][n] = Math.sin(angle);
            }
        }
    }

    /** Number of frames librosa produces for a centered STFT of {@code numSamples} samples. */
    public int frameCount(int numSamples) {
        return 1 + numSamples / hopLength;
    }

    /**
     * @param waveform mono samples in [-1, 1]
     * @return normalised log-mel features as [frames][mels]
     */
    public float[][] compute(float[] waveform) {
        int nFrames = frameCount(waveform.length);
        int pad = nFft / 2;

        double[] padded = new double[waveform.length + 2 * pad];
        for (int i = 0; i < waveform.length; i++) {
            padded[pad + i] = waveform[i];
        }

        double[][] db = new double[nFrames][nMels];
        double[] frame = new double[nFft];
        double[] power = new double[nFreqs];
        double maxPower = 0.0;

        for (int t = 0; t < nFrames; t++) {
            int start = t * hopLength;
            for (int n = 0; n < nFft; n++) {
                frame[n] = padded[start + n] * window[n];
            }

            for (int k = 0; k < nFreqs; k++) {
                double re = 0.0;
                double im = 0.0;
                double[] c = dftCos[k];
                double[] s = dftSin[k];
                for (int n = 0; n < nFft; n++) {
                    re += frame[n] * c[n];
                    im -= frame[n] * s[n];
                }
                power[k] = re * re + im * im;
            }

            for (int m = 0; m < nMels; m++) {
                double sum = 0.0;
                double[] w = melWeights[m];
                for (int k = 0; k < nFreqs; k++) {
                    sum += w[k] * power[k];
                }
                db[t][m] = sum;
                if (sum > maxPower) {
                    maxPower = sum;
                }
            }
        }

        // power_to_db(S, ref=np.max, amin=1e-10, top_db=80)
        double refDb = 10.0 * Math.log10(Math.max(AMIN, maxPower));
        double maxDb = Double.NEGATIVE_INFINITY;
        for (int t = 0; t < nFrames; t++) {
            for (int m = 0; m < nMels; m++) {
                double v = 10.0 * Math.log10(Math.max(AMIN, db[t][m])) - refDb;
                db[t][m] = v;
                if (v > maxDb) {
                    maxDb = v;
                }
            }
        }
        double floorDb = maxDb - TOP_DB;

        double mean = 0.0;
        int count = nFrames * nMels;
        for (int t = 0; t < nFrames; t++) {
            for (int m = 0; m < nMels; m++) {
                if (db[t][m] < floorDb) {
                    db[t][m] = floorDb;
                }
                mean += db[t][m];
            }
        }
        mean /= count;

        double var = 0.0;
        for (int t = 0; t < nFrames; t++) {
            for (int m = 0; m < nMels; m++) {
                double d = db[t][m] - mean;
                var += d * d;
            }
        }
        double std = Math.sqrt(var / count) + NORM_EPSILON;

        float[][] out = new float[nFrames][nMels];
        for (int t = 0; t < nFrames; t++) {
            for (int m = 0; m < nMels; m++) {
                out[t][m] = (float) ((db[t][m] - mean) / std);
            }
        }
        return out;
    }

    /** scipy.signal.get_window("hann", n, fftbins=True), as used by librosa. */
    private static double[] periodicHann(int n) {
        double[] w = new double[n];
        for (int i = 0; i < n; i++) {
            w[i] = 0.5 - 0.5 * Math.cos(2.0 * Math.PI * i / n);
        }
        return w;
    }

    /** librosa.filters.mel(sr, n_fft, n_mels, fmin=0, fmax=sr/2, htk=False, norm="slaney"). */
    private static double[][] slaneyMelFilterBank(int sampleRate, int nFft, int nMels) {
        int nFreqs = nFft / 2 + 1;
        double fMax = sampleRate / 2.0;

        double[] fftFreqs = new double[nFreqs];
        for (int k = 0; k < nFreqs; k++) {
            fftFreqs[k] = k * fMax / (nFreqs - 1);
        }

        double melMin = hzToMelSlaney(0.0);
        double melMax = hzToMelSlaney(fMax);
        double[] melF = new double[nMels + 2];
        for (int i = 0; i < melF.length; i++) {
            double mel = melMin + (melMax - melMin) * i / (nMels + 1);
            melF[i] = melToHzSlaney(mel);
        }

        double[][] weights = new double[nMels][nFreqs];
        for (int m = 0; m < nMels; m++) {
            double lowerWidth = melF[m + 1] - melF[m];
            double upperWidth = melF[m + 2] - melF[m + 1];
            double enorm = 2.0 / (melF[m + 2] - melF[m]);
            for (int k = 0; k < nFreqs; k++) {
                double lower = (fftFreqs[k] - melF[m]) / lowerWidth;
                double upper = (melF[m + 2] - fftFreqs[k]) / upperWidth;
                weights[m][k] = Math.max(0.0, Math.min(lower, upper)) * enorm;
            }
        }
        return weights;
    }

    private static final double F_SP = 200.0 / 3.0;
    private static final double MIN_LOG_HZ = 1000.0;
    private static final double MIN_LOG_MEL = MIN_LOG_HZ / F_SP;
    private static final double LOG_STEP = Math.log(6.4) / 27.0;

    private static double hzToMelSlaney(double hz) {
        if (hz >= MIN_LOG_HZ) {
            return MIN_LOG_MEL + Math.log(hz / MIN_LOG_HZ) / LOG_STEP;
        }
        return hz / F_SP;
    }

    private static double melToHzSlaney(double mel) {
        if (mel >= MIN_LOG_MEL) {
            return MIN_LOG_HZ * Math.exp(LOG_STEP * (mel - MIN_LOG_MEL));
        }
        return F_SP * mel;
    }
}
