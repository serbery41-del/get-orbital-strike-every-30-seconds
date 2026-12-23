package dev.arena.homebase.common;

import java.util.*;

/**
 * Shared voice preset registry and click-free 16-bit mono PCM DSP processor (48 kHz, Simple Voice Chat compatible).
 *
 * <p>Includes {@code off} (normal) plus 8 distinct presets: {@code deep}, {@code chip}, {@code titan},
 * {@code wraith}, {@code robot}, {@code radio}, {@code glitch}, and {@code echo}.
 *
 * <p>Pitch shifting uses a dual-tap Hann-windowed overlap-add delay line (4,096-sample ring buffer,
 * zero heap allocations in the audio hot path) so frame boundaries never click or pop.
 */
public final class VoicePresets {
    public static final int SAMPLE_RATE = 48_000;
    private static final int ECHO_DELAY_SAMPLES = 7_680; // 160 ms at 48 kHz
    private static final int PITCH_BUF_SIZE = 4_096;     // power of 2 (~85 ms grain ring)
    private static final int PITCH_BUF_MASK = PITCH_BUF_SIZE - 1;
    private static final int PITCH_WINDOW = 1_024;       // ~21.3 ms Hann grain window
    private static final double TWO_PI = 2.0 * Math.PI;

    public record Preset(
        String id,
        String label,
        String description,
        double pitch,
        double ringHz,
        double ringMix,
        double drive,
        int bitShift,
        boolean radioBand,
        double echoMix,
        double echoFeedback,
        boolean glitch
    ) {}

    public static final Preset OFF = new Preset("off", "Normal", "Unmodified voice", 1.0, 0, 0, 1.0, 0, false, 0, 0, false);

    public static final List<Preset> ALL = List.of(
        OFF,
        new Preset("deep",   "Deep",     "Low booming pitch (0.68x)",                 0.68,   0.0, 0.00, 1.15, 0, false, 0.00, 0.00, false),
        new Preset("chip",   "Chipmunk", "High squeaky pitch (1.58x)",                1.58,   0.0, 0.00, 1.00, 0, false, 0.00, 0.00, false),
        new Preset("titan",  "Titan",    "Massive monstrous sub-voice (0.52x)",       0.52,   0.0, 0.00, 1.85, 0, false, 0.18, 0.30, false),
        new Preset("wraith", "Wraith",   "Eerie hollow whisper (0.80x + shimmer)",    0.80,  24.0, 0.55, 1.10, 0, false, 0.25, 0.40, false),
        new Preset("robot",  "Robot",    "Metallic vocoder + subtle bitcrush",        1.00, 110.0, 0.80, 1.25, 3, false, 0.00, 0.00, false),
        new Preset("radio",  "Radio",    "Walkie-talkie bandpass + static grit",      1.00,   0.0, 0.00, 2.10, 2, true,  0.00, 0.00, false),
        new Preset("glitch", "Glitch",   "Corrupted Null stutter & pitch wobble",     0.86,  42.0, 0.35, 1.40, 2, false, 0.20, 0.35, true),
        new Preset("echo",   "Echo",     "Haunting hallway delay (160ms feedback)",   1.00,   0.0, 0.00, 1.00, 0, false, 0.42, 0.52, false)
    );

    private static final Map<String, Preset> BY_ID = new LinkedHashMap<>();
    static {
        for (Preset p : ALL) BY_ID.put(p.id(), p);
    }

    /** Per-player reusable DSP scratch state (zero allocation inside the audio hot path). */
    public static final class State {
        // Dual-tap overlap-add pitch shifter state
        private final float[] pitchBuf = new float[PITCH_BUF_SIZE];
        private int pitchWrite;
        private double shiftPhase;
        private double aaPrevY; // gentle anti-alias low-pass for upward pitch shifts

        // Filter / modulation / echo state
        private double modAngle;
        private double hpPrevX, hpPrevY;
        private double lpPrevY;
        private int echoPos;
        private final float[] echoBuf = new float[ECHO_DELAY_SAMPLES];
        private int frameCount;
        private float[] resampled = new float[960];

        public void reset() {
            Arrays.fill(pitchBuf, 0f);
            pitchWrite = 0;
            shiftPhase = 0;
            aaPrevY = 0;
            modAngle = 0;
            hpPrevX = 0;
            hpPrevY = 0;
            lpPrevY = 0;
            echoPos = 0;
            frameCount = 0;
            Arrays.fill(echoBuf, 0f);
        }
    }

    private VoicePresets() {}

    public static Preset get(String id) {
        if (id == null) return OFF;
        String norm = id.toLowerCase(Locale.ROOT).trim();
        if (norm.equals("normal") || norm.equals("none") || norm.equals("clear")) return OFF;
        if (norm.equals("chipmunk")) norm = "chip";
        Preset p = BY_ID.get(norm);
        return p == null ? OFF : p;
    }

    public static boolean valid(String id) {
        if (id == null) return false;
        String norm = id.toLowerCase(Locale.ROOT).trim();
        return norm.equals("normal") || norm.equals("none") || norm.equals("clear") || norm.equals("chipmunk") || BY_ID.containsKey(norm);
    }

    public static Preset next(String currentId) {
        Preset cur = get(currentId);
        int idx = ALL.indexOf(cur);
        return ALL.get((idx + 1) % ALL.size());
    }

    public static String ids() {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < ALL.size(); i++) {
            if (i > 0) sb.append('|');
            sb.append(ALL.get(i).id());
        }
        return sb.toString();
    }

    /**
     * Resolves which preset should apply to a player right now.
     * Explicit per-player preset overrides the invisible-player default.
     */
    public static Preset resolve(String playerOverride, boolean invisible, String invisPreset) {
        if (playerOverride != null && !playerOverride.isBlank()) return get(playerOverride);
        if (invisible && invisPreset != null && !invisPreset.isBlank()) return get(invisPreset);
        return OFF;
    }

    /**
     * Applies {@code preset} in-place to a mono 16-bit PCM frame (typically 960 samples = 20 ms at 48 kHz).
     * Guarantees finite, clamped output within {@code [Short.MIN_VALUE, Short.MAX_VALUE]}.
     */
    public static void processPcm(short[] samples, Preset preset, State state) {
        if (samples == null || samples.length == 0 || preset == null || preset == OFF) return;
        int n = samples.length;
        if (state.resampled.length < n) state.resampled = new float[n];
        float[] buf = state.resampled;

        // 1) Click-free dual-tap Hann-windowed pitch shifting
        double pitch = preset.pitch();
        if (preset.glitch()) {
            state.frameCount++;
            // Subtle eerie pitch wobble + brief micro-stutter every ~14 frames.
            pitch += Math.sin(state.frameCount * 0.65) * 0.09;
            if (state.frameCount % 14 == 0) {
                for (int i = 0; i < n; i++) buf[i] = samples[Math.min(i >> 1, n - 1)] * (1f / 32768f);
            } else {
                pitchShift(samples, buf, n, pitch, state);
            }
        } else if (Math.abs(pitch - 1.0) > 0.005) {
            pitchShift(samples, buf, n, pitch, state);
        } else {
            for (int i = 0; i < n; i++) buf[i] = samples[i] * (1f / 32768f);
        }

        double modStep = preset.ringHz() > 0 ? (TWO_PI * preset.ringHz()) / SAMPLE_RATE : 0.0;
        double drive = preset.drive();
        double ringMix = preset.ringMix();
        double echoMix = preset.echoMix();
        double echoFb = preset.echoFeedback();
        int bitLevels = preset.bitShift() > 0 ? (1 << Math.max(2, 16 - preset.bitShift())) : 0;

        // 2) Per-sample FX chain (zero heap allocations)
        for (int i = 0; i < n; i++) {
            double x = buf[i];

            if (preset.radioBand()) {
                // One-pole high-pass (~350 Hz) -> low-pass (~3000 Hz)
                double hp = 0.955 * (state.hpPrevY + x - state.hpPrevX);
                state.hpPrevX = x;
                state.hpPrevY = hp;
                double lp = state.lpPrevY + 0.32 * (hp - state.lpPrevY);
                state.lpPrevY = lp;
                x = lp;
            }

            if (modStep > 0) {
                double carrier = Math.sin(state.modAngle);
                state.modAngle += modStep;
                if (state.modAngle > TWO_PI) state.modAngle -= TWO_PI;
                x = x * (1.0 - ringMix) + (x * carrier) * ringMix;
            }

            if (drive != 1.0) {
                x = Math.tanh(x * drive);
            }

            if (bitLevels > 0) {
                x = Math.rint(x * bitLevels) / bitLevels;
            }

            if (echoMix > 0) {
                float delayed = state.echoBuf[state.echoPos];
                double next = x + delayed * echoFb;
                state.echoBuf[state.echoPos] = (float) clamp(next, -1.0, 1.0);
                state.echoPos++;
                if (state.echoPos >= ECHO_DELAY_SAMPLES) state.echoPos = 0;
                x = x * (1.0 - echoMix * 0.5) + delayed * echoMix;
            }

            if (!Double.isFinite(x)) x = 0.0;
            int out = (int) Math.round(clamp(x, -1.0, 1.0) * 32767.0);
            samples[i] = (short) out;
        }
    }

    /**
     * Dual-tap overlap-add pitch shifter with Hann crossfade windowing (constant unity gain).
     * Eliminates 20 ms frame-boundary clicks caused by naive per-frame circular resampling.
     */
    private static void pitchShift(short[] src, float[] dst, int n, double pitch, State state) {
        double p = clamp(pitch, 0.35, 2.5);
        double phaseInc = (1.0 - p) / PITCH_WINDOW;
        double phase = state.shiftPhase;
        int w = state.pitchWrite;
        float[] ring = state.pitchBuf;
        boolean lowpass = p > 1.15;
        double aaAlpha = lowpass ? clamp(0.95 / p, 0.32, 0.85) : 1.0;
        double aaY = state.aaPrevY;

        for (int i = 0; i < n; i++) {
            float in = src[i] * (1f / 32768f);
            if (lowpass) {
                aaY += aaAlpha * (in - aaY);
                in = (float) aaY;
            }
            ring[w] = in;

            // Two Hann-windowed taps offset by 0.5 cycle: sum of weights is always 1.0.
            double p0 = phase;
            double p1 = phase + 0.5;
            if (p1 >= 1.0) p1 -= 1.0;

            double d0 = p0 * PITCH_WINDOW + 1.0;
            double d1 = p1 * PITCH_WINDOW + 1.0;
            double g0 = 0.5 - 0.5 * Math.cos(TWO_PI * p0);
            double g1 = 0.5 - 0.5 * Math.cos(TWO_PI * p1);

            dst[i] = (float) (readLinear(ring, w - d0) * g0 + readLinear(ring, w - d1) * g1);

            w = (w + 1) & PITCH_BUF_MASK;
            phase += phaseInc;
            phase -= Math.floor(phase); // keep in [0, 1) regardless of upward/downward shift
        }

        state.pitchWrite = w;
        state.shiftPhase = phase;
        state.aaPrevY = aaY;
    }

    private static double readLinear(float[] ring, double pos) {
        int i0 = ((int) Math.floor(pos)) & PITCH_BUF_MASK;
        int i1 = (i0 + 1) & PITCH_BUF_MASK;
        double frac = pos - Math.floor(pos);
        return ring[i0] + (ring[i1] - ring[i0]) * frac;
    }

    private static double clamp(double v, double lo, double hi) {
        return v < lo ? lo : (v > hi ? hi : v);
    }
}
