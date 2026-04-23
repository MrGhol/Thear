package com.example.androidprojetfac;

/**
 * Decision logic of the wake-word engine: turns model logits into a wake probability
 * (softmax) and applies the detection threshold, reset threshold, consecutive-window
 * requirement and cooldown.
 *
 * Plain Java with no Android dependencies so it can be unit-tested off-device.
 * Not thread-safe; WakeWordEngine drives it from its audio thread.
 */
final class WakeWordDetector {

    private final float detectionThreshold;
    private final float resetThreshold;
    private final int requiredConsecutiveDetections;
    private final long cooldownMs;

    private long lastDetectionTimeMs = 0L;
    private int consecutiveDetectionFrames = 0;

    WakeWordDetector(float detectionThreshold, float resetThreshold,
                     int requiredConsecutiveDetections, long cooldownMs) {
        this.detectionThreshold = detectionThreshold;
        this.resetThreshold = resetThreshold;
        this.requiredConsecutiveDetections = requiredConsecutiveDetections;
        this.cooldownMs = cooldownMs;
    }

    /**
     * Probability of {@code wakeClassIndex} given the model output. A single output is
     * returned as is; several outputs are treated as logits and passed through softmax.
     */
    static float wakeScore(float[] output, int wakeClassIndex) {
        if (output == null || output.length == 0) {
            return 0f;
        }

        if (output.length == 1) {
            return output[0];
        }

        // The model outputs logits; class 0 = neg, class 1 = heythere.
        // Thresholds are probabilities, so apply softmax first (as in notebook 05).
        float max = Float.NEGATIVE_INFINITY;
        for (float v : output) {
            max = Math.max(max, v);
        }
        double sum = 0.0;
        for (float v : output) {
            sum += Math.exp(v - max);
        }
        return (float) (Math.exp(output[wakeClassIndex] - max) / sum);
    }

    /**
     * Feeds the score of one audio window.
     *
     * @return true when the wake word is detected for this window
     */
    boolean update(float wakeScore, long nowMs) {
        if (nowMs - lastDetectionTimeMs < cooldownMs) {
            consecutiveDetectionFrames = 0;
            return false;
        }

        if (wakeScore >= detectionThreshold) {
            consecutiveDetectionFrames++;
        } else if (wakeScore <= resetThreshold) {
            consecutiveDetectionFrames = 0;
        } else if (consecutiveDetectionFrames > 0) {
            consecutiveDetectionFrames--;
        }

        if (consecutiveDetectionFrames >= requiredConsecutiveDetections) {
            lastDetectionTimeMs = nowMs;
            consecutiveDetectionFrames = 0;
            return true;
        }
        return false;
    }

    /** Clears the consecutive-window count; the cooldown is kept. */
    void reset() {
        consecutiveDetectionFrames = 0;
    }
}
