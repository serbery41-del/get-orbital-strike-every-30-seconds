package dev.clientphone.voice;

import dev.clientphone.config.PhoneConfigManager;
import io.github.jaredmdobson.concentus.OpusApplication;
import io.github.jaredmdobson.concentus.OpusDecoder;
import io.github.jaredmdobson.concentus.OpusEncoder;
import io.github.jaredmdobson.concentus.OpusException;
import io.github.jaredmdobson.concentus.OpusSignal;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioSystem;
import javax.sound.sampled.DataLine;
import javax.sound.sampled.SourceDataLine;
import javax.sound.sampled.TargetDataLine;
import java.util.Map;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

/**
 * Mode B Non-SVC Voice Fallback Engine: captures 48 kHz 16-bit mono PCM via
 * {@code javax.sound.sampled}, encodes 20 ms VOIP Opus frames via pure-Java Concentus, and mixes
 * incoming multi-peer Opus streams with per-caller volume multipliers.
 */
public final class OpusRelayAudioEngine {
    private static final Logger LOGGER = LoggerFactory.getLogger("ClientPhone/OpusVoice");

    public static final int SAMPLE_RATE = 48_000;
    public static final int FRAME_SAMPLES = 960; // 20 ms at 48 kHz mono
    public static final int PCM_FRAME_BYTES = FRAME_SAMPLES * 2;
    public static final int MAX_OPUS_BYTES = 512;
    private static final int JITTER_QUEUE_CAPACITY = 16;
    private static final double TALK_RMS_THRESHOLD = 320.0;

    private final PhoneConfigManager configManager;
    private final AtomicBoolean running = new AtomicBoolean(false);
    private volatile boolean muted = false;
    private volatile boolean deafened = false;
    private volatile long localTalkingUntilMs = 0L;

    private final Map<String, PeerStream> peerStreams = new ConcurrentHashMap<>();
    private Thread captureThread;
    private Thread playbackThread;

    public OpusRelayAudioEngine(PhoneConfigManager configManager) {
        this.configManager = configManager;
    }

    public synchronized void start(Consumer<byte[]> outboundOpusConsumer) {
        if (running.getAndSet(true)) {
            return;
        }
        peerStreams.clear();

        captureThread = new Thread(() -> runCaptureLoop(outboundOpusConsumer), "ClientPhone-OpusMic");
        captureThread.setDaemon(true);
        captureThread.start();

        playbackThread = new Thread(this::runPlaybackLoop, "ClientPhone-OpusSpeaker");
        playbackThread.setDaemon(true);
        playbackThread.start();
    }

    public synchronized void stop() {
        if (!running.getAndSet(false)) {
            return;
        }
        if (captureThread != null) captureThread.interrupt();
        if (playbackThread != null) playbackThread.interrupt();
        peerStreams.clear();
    }

    public boolean isRunning() {
        return running.get();
    }

    public void setMuted(boolean muted) {
        this.muted = muted;
    }

    public void setDeafened(boolean deafened) {
        this.deafened = deafened;
    }

    public boolean isLocalTalking() {
        return !muted && System.currentTimeMillis() < localTalkingUntilMs;
    }

    public boolean isPeerTalking(String friendCode) {
        if (friendCode == null) return false;
        PeerStream ps = peerStreams.get(friendCode.toUpperCase());
        return ps != null && System.currentTimeMillis() < ps.talkingUntilMs;
    }

    public void pushInboundOpusFrame(String senderFriendCode, byte[] opusBytes) {
        if (!running.get() || deafened || senderFriendCode == null || opusBytes == null || opusBytes.length == 0) {
            return;
        }
        String key = senderFriendCode.toUpperCase();
        PeerStream stream = peerStreams.computeIfAbsent(key, k -> new PeerStream());
        stream.enqueue(opusBytes);
    }

    /**
     * Stateless helper used by unit tests and codec self-checks to encode a single 20 ms PCM frame.
     */
    public static OpusEncoder createVoipEncoder() throws OpusException {
        OpusEncoder enc = new OpusEncoder(SAMPLE_RATE, 1, OpusApplication.OPUS_APPLICATION_VOIP);
        enc.setBitrate(24_000);
        enc.setComplexity(2);
        enc.setSignalType(OpusSignal.OPUS_SIGNAL_VOICE);
        enc.setUseInbandFEC(true);
        enc.setPacketLossPercent(10);
        return enc;
    }

    public static OpusDecoder createVoipDecoder() throws OpusException {
        return new OpusDecoder(SAMPLE_RATE, 1);
    }

    private void runCaptureLoop(Consumer<byte[]> outboundOpusConsumer) {
        AudioFormat format = new AudioFormat(SAMPLE_RATE, 16, 1, true, false);
        TargetDataLine micLine = null;
        try {
            OpusEncoder encoder = createVoipEncoder();
            DataLine.Info info = new DataLine.Info(TargetDataLine.class, format);
            if (!AudioSystem.isLineSupported(info)) {
                LOGGER.warn("No 48kHz mono microphone line available; Mode B call running in listen-only mode");
                return;
            }
            micLine = (TargetDataLine) AudioSystem.getLine(info);
            micLine.open(format, PCM_FRAME_BYTES * 4);
            micLine.start();

            byte[] rawBytes = new byte[PCM_FRAME_BYTES];
            short[] pcm = new short[FRAME_SAMPLES];
            byte[] opusOut = new byte[MAX_OPUS_BYTES];

            while (running.get() && !Thread.currentThread().isInterrupted()) {
                int read = readFully(micLine, rawBytes);
                if (read < PCM_FRAME_BYTES) {
                    continue;
                }
                if (muted || deafened) {
                    continue;
                }

                float gain = configManager.get().micGain;
                double sumSq = 0.0;
                for (int i = 0; i < FRAME_SAMPLES; i++) {
                    int lo = rawBytes[i * 2] & 0xFF;
                    int hi = rawBytes[i * 2 + 1]; // sign-extended
                    int sample = (short) ((hi << 8) | lo);
                    int boosted = Math.clamp(Math.round(sample * gain), Short.MIN_VALUE, Short.MAX_VALUE);
                    pcm[i] = (short) boosted;
                    sumSq += (double) boosted * boosted;
                }

                double rms = Math.sqrt(sumSq / FRAME_SAMPLES);
                if (rms >= TALK_RMS_THRESHOLD) {
                    localTalkingUntilMs = System.currentTimeMillis() + 260L;
                } else if (System.currentTimeMillis() >= localTalkingUntilMs) {
                    // Noise gate: skip silent frames to save relay bandwidth
                    continue;
                }

                int encodedLen = encoder.encode(pcm, 0, FRAME_SAMPLES, opusOut, 0, opusOut.length);
                if (encodedLen > 0) {
                    byte[] packet = new byte[encodedLen];
                    System.arraycopy(opusOut, 0, packet, 0, encodedLen);
                    outboundOpusConsumer.accept(packet);
                }
            }
        } catch (Exception e) {
            if (running.get()) {
                LOGGER.warn("Mode B microphone capture stopped: {}", e.getMessage());
            }
        } finally {
            if (micLine != null) {
                try {
                    micLine.stop();
                    micLine.close();
                } catch (Exception ignored) {
                }
            }
        }
    }

    private void runPlaybackLoop() {
        AudioFormat format = new AudioFormat(SAMPLE_RATE, 16, 1, true, false);
        SourceDataLine speakerLine = null;
        try {
            DataLine.Info info = new DataLine.Info(SourceDataLine.class, format);
            if (!AudioSystem.isLineSupported(info)) {
                LOGGER.warn("No 48kHz mono speaker line available; Mode B audio output muted");
                return;
            }
            speakerLine = (SourceDataLine) AudioSystem.getLine(info);
            speakerLine.open(format, PCM_FRAME_BYTES * 6);
            speakerLine.start();

            int[] mixAccum = new int[FRAME_SAMPLES];
            short[] peerPcm = new short[FRAME_SAMPLES];
            byte[] outBytes = new byte[PCM_FRAME_BYTES];

            long nextFrameNs = System.nanoTime();
            while (running.get() && !Thread.currentThread().isInterrupted()) {
                nextFrameNs += 20_000_000L; // 20 ms cadence
                boolean anyAudio = false;
                for (int i = 0; i < FRAME_SAMPLES; i++) {
                    mixAccum[i] = 0;
                }

                if (!deafened) {
                    float masterVol = configManager.get().speakerVolume;
                    for (Map.Entry<String, PeerStream> entry : peerStreams.entrySet()) {
                        PeerStream ps = entry.getValue();
                        if (ps.decodeNext(peerPcm)) {
                            float callerVol = configManager.get().getCallerVolume(entry.getKey()) * masterVol;
                            double sumSq = 0.0;
                            for (int i = 0; i < FRAME_SAMPLES; i++) {
                                int scaled = Math.round(peerPcm[i] * callerVol);
                                mixAccum[i] += scaled;
                                sumSq += (double) peerPcm[i] * peerPcm[i];
                            }
                            if (Math.sqrt(sumSq / FRAME_SAMPLES) >= TALK_RMS_THRESHOLD * 0.65) {
                                ps.talkingUntilMs = System.currentTimeMillis() + 260L;
                            }
                            anyAudio = true;
                        }
                    }
                }

                if (anyAudio) {
                    for (int i = 0; i < FRAME_SAMPLES; i++) {
                        short clamped = (short) Math.clamp(mixAccum[i], Short.MIN_VALUE, Short.MAX_VALUE);
                        outBytes[i * 2] = (byte) (clamped & 0xFF);
                        outBytes[i * 2 + 1] = (byte) ((clamped >> 8) & 0xFF);
                    }
                    speakerLine.write(outBytes, 0, PCM_FRAME_BYTES);
                }

                long sleepNs = nextFrameNs - System.nanoTime();
                if (sleepNs > 1_000_000L) {
                    Thread.sleep(sleepNs / 1_000_000L);
                } else if (sleepNs < -80_000_000L) {
                    nextFrameNs = System.nanoTime();
                }
            }
        } catch (InterruptedException ignored) {
            Thread.currentThread().interrupt();
        } catch (Exception e) {
            if (running.get()) {
                LOGGER.warn("Mode B speaker playback stopped: {}", e.getMessage());
            }
        } finally {
            if (speakerLine != null) {
                try {
                    speakerLine.stop();
                    speakerLine.close();
                } catch (Exception ignored) {
                }
            }
        }
    }

    private static int readFully(TargetDataLine line, byte[] buf) {
        int offset = 0;
        while (offset < buf.length) {
            int n = line.read(buf, offset, buf.length - offset);
            if (n <= 0) break;
            offset += n;
        }
        return offset;
    }

    private static final class PeerStream {
        private final ArrayBlockingQueue<byte[]> queue = new ArrayBlockingQueue<>(JITTER_QUEUE_CAPACITY);
        private OpusDecoder decoder;
        private volatile long talkingUntilMs = 0L;

        PeerStream() {
            try {
                this.decoder = createVoipDecoder();
            } catch (OpusException e) {
                this.decoder = null;
            }
        }

        void enqueue(byte[] packet) {
            if (!queue.offer(packet)) {
                queue.poll();
                queue.offer(packet);
            }
        }

        boolean decodeNext(short[] outPcm) {
            byte[] packet = queue.poll();
            if (packet == null || decoder == null) {
                return false;
            }
            try {
                int decoded = decoder.decode(packet, 0, packet.length, outPcm, 0, FRAME_SAMPLES, false);
                return decoded > 0;
            } catch (OpusException e) {
                return false;
            }
        }
    }
}
