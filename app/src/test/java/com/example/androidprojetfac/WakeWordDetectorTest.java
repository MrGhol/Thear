package com.example.androidprojetfac;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** Softmax scoring and threshold / cooldown decisions of the wake-word engine. */
public class WakeWordDetectorTest {

    private static final float THRESHOLD = 0.92f;
    private static final float RESET = 0.55f;
    private static final long COOLDOWN = 4000L;
    private static final long T0 = 1_000_000L;   // well past the initial cooldown

    // --- softmax ---

    @Test
    public void wakeScore_softmaxOfLogits() {
        // softmax([0, ln 3])[1] = 3 / (1 + 3)
        assertEquals(0.75f, WakeWordDetector.wakeScore(new float[]{0f, (float) Math.log(3)}, 1), 1e-6f);
        assertEquals(0.5f, WakeWordDetector.wakeScore(new float[]{2f, 2f}, 1), 1e-6f);
        // 1 / (1 + e^-4)
        assertEquals(0.98201376f, WakeWordDetector.wakeScore(new float[]{-1f, 3f}, 1), 1e-6f);
        assertEquals(0.01798621f, WakeWordDetector.wakeScore(new float[]{-1f, 3f}, 0), 1e-6f);
    }

    @Test
    public void wakeScore_threeClassesSumToOne() {
        float[] logits = {0.3f, 1.7f, -2.2f};
        float sum = 0f;
        for (int i = 0; i < logits.length; i++) {
            sum += WakeWordDetector.wakeScore(logits, i);
        }
        assertEquals(1f, sum, 1e-6f);
    }

    @Test
    public void wakeScore_isStableForLargeLogits() {
        float p = WakeWordDetector.wakeScore(new float[]{1000f, 1010f}, 1);
        assertFalse(Float.isNaN(p));
        assertEquals(1.0 / (1.0 + Math.exp(-10)), p, 1e-6);
        assertEquals(0f, WakeWordDetector.wakeScore(new float[]{1000f, -1000f}, 1), 0f);
    }

    @Test
    public void wakeScore_singleOutputAndEmpty() {
        assertEquals(0.42f, WakeWordDetector.wakeScore(new float[]{0.42f}, 1), 0f);
        assertEquals(0f, WakeWordDetector.wakeScore(new float[0], 1), 0f);
        assertEquals(0f, WakeWordDetector.wakeScore(null, 1), 0f);
    }

    // --- thresholds (production config: 1 window) ---

    private static WakeWordDetector production() {
        return new WakeWordDetector(THRESHOLD, RESET, 1, COOLDOWN);
    }

    @Test
    public void firesAtThresholdOnly() {
        WakeWordDetector d = production();
        assertFalse(d.update(0.10f, T0));
        assertFalse(d.update(0.9199f, T0 + 250));
        assertTrue(d.update(0.92f, T0 + 500));
    }

    @Test
    public void cooldownSuppressesThenAllowsDetection() {
        WakeWordDetector d = production();
        assertTrue(d.update(0.99f, T0));
        assertFalse(d.update(0.99f, T0 + 250));
        assertFalse(d.update(0.99f, T0 + COOLDOWN - 1));
        assertTrue(d.update(0.99f, T0 + COOLDOWN));
    }

    @Test
    public void firstWindowIsNotInCooldown() {
        // The cooldown starts from time 0, so wall-clock timestamps are never blocked.
        assertTrue(production().update(0.95f, System.currentTimeMillis()));
    }

    // --- consecutive-window logic ---

    @Test
    public void requiresConsecutiveWindows() {
        WakeWordDetector d = new WakeWordDetector(THRESHOLD, RESET, 3, COOLDOWN);
        assertFalse(d.update(0.95f, T0));
        assertFalse(d.update(0.95f, T0 + 250));
        assertTrue(d.update(0.95f, T0 + 500));
    }

    @Test
    public void lowScoreResetsCount() {
        WakeWordDetector d = new WakeWordDetector(THRESHOLD, RESET, 2, COOLDOWN);
        assertFalse(d.update(0.95f, T0));
        assertFalse(d.update(0.55f, T0 + 250));   // <= reset threshold
        assertFalse(d.update(0.95f, T0 + 500));
        assertTrue(d.update(0.95f, T0 + 750));
    }

    @Test
    public void inBetweenScoreDecrementsCount() {
        WakeWordDetector d = new WakeWordDetector(THRESHOLD, RESET, 3, COOLDOWN);
        assertFalse(d.update(0.95f, T0));          // 1
        assertFalse(d.update(0.95f, T0 + 250));    // 2
        assertFalse(d.update(0.70f, T0 + 500));    // 1
        assertFalse(d.update(0.95f, T0 + 750));    // 2
        assertTrue(d.update(0.95f, T0 + 1000));    // 3
    }

    @Test
    public void resetClearsCountButKeepsCooldown() {
        WakeWordDetector d = new WakeWordDetector(THRESHOLD, RESET, 2, COOLDOWN);
        assertFalse(d.update(0.95f, T0));
        d.reset();
        assertFalse(d.update(0.95f, T0 + 250));
        assertTrue(d.update(0.95f, T0 + 500));
        d.reset();
        assertFalse(d.update(0.95f, T0 + 750));    // still in cooldown
        assertFalse(d.update(0.95f, T0 + 1000));
    }

    @Test
    public void afterCooldownConsecutiveWindowsAreNeededAgain() {
        WakeWordDetector d = new WakeWordDetector(THRESHOLD, RESET, 2, COOLDOWN);
        assertFalse(d.update(0.95f, T0));
        assertTrue(d.update(0.95f, T0 + 250));
        long end = T0 + 250 + COOLDOWN;
        assertFalse(d.update(0.95f, end - 1));     // still in cooldown
        assertFalse(d.update(0.95f, end));         // first window after cooldown
        assertTrue(d.update(0.95f, end + 250));
    }
}
