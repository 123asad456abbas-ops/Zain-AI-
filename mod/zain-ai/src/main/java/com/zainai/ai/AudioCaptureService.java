package com.zainai.ai;

import com.zainai.config.ZainConfig;

import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioSystem;
import javax.sound.sampled.DataLine;
import javax.sound.sampled.LineUnavailableException;
import javax.sound.sampled.Mixer;
import javax.sound.sampled.TargetDataLine;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/**
 * Captures microphone audio on a dedicated daemon thread and normalizes it to
 * 16 kHz, 16-bit signed little-endian mono PCM for Gemini Live API.
 * Falls back across common hardware formats (48 kHz / 44.1 kHz, mono / stereo)
 * so Windows, USB, and Bluetooth mics work reliably instead of failing silently.
 */
public final class AudioCaptureService {
    public static final AudioFormat INPUT_FORMAT = new AudioFormat(16000.0F, 16, 1, true, false);
    private static final AudioFormat[] FALLBACK_FORMATS = {
        INPUT_FORMAT,
        new AudioFormat(48000.0F, 16, 1, true, false),
        new AudioFormat(44100.0F, 16, 1, true, false),
        new AudioFormat(48000.0F, 16, 2, true, false),
        new AudioFormat(44100.0F, 16, 2, true, false)
    };
    private static final int CHUNK_FRAMES = 1024;

    private final AtomicBoolean running = new AtomicBoolean(false);
    private final AtomicBoolean muted = new AtomicBoolean(false);
    private final AtomicBoolean pttHeld = new AtomicBoolean(false);
    private final AtomicInteger levelPercent = new AtomicInteger(0);
    private volatile String selectedMixerName = "System Default";
    private volatile String lastError = "";
    private volatile AudioFormat activeFormat = INPUT_FORMAT;
    private volatile Thread captureThread;
    private volatile TargetDataLine micLine;

    public boolean isRunning() { return running.get(); }
    public boolean isMuted() { return muted.get(); }
    public int getLevelPercent() { return levelPercent.get(); }
    public String getLastError() { return lastError; }
    public void setPushToTalkHeld(boolean held) { pttHeld.set(held); }

    public boolean isPushToTalkMode() {
        try {
            return ZainConfig.CLIENT.pushToTalkMode.get();
        } catch (IllegalStateException ignored) {
            return false;
        }
    }

    public void setPushToTalkMode(boolean enabled) {
        try {
            ZainConfig.CLIENT.pushToTalkMode.set(enabled);
            ZainConfig.CLIENT.pushToTalkMode.save();
        } catch (IllegalStateException ignored) {}
    }

    public String getSelectedMixerName() {
        try {
            String cfg = ZainConfig.CLIENT.selectedMicDevice.get();
            if (cfg != null && !cfg.isBlank()) {
                selectedMixerName = cfg;
            }
        } catch (IllegalStateException ignored) {}
        return selectedMixerName;
    }

    public void setSelectedMixerName(String name) {
        this.selectedMixerName = (name == null || name.isBlank()) ? "System Default" : name;
        try {
            ZainConfig.CLIENT.selectedMicDevice.set(this.selectedMixerName);
            ZainConfig.CLIENT.selectedMicDevice.save();
        } catch (IllegalStateException ignored) {}
    }

    public static List<String> listInputDevices() {
        List<String> devices = new ArrayList<>();
        devices.add("System Default");
        for (Mixer.Info mixerInfo : AudioSystem.getMixerInfo()) {
            try {
                Mixer mixer = AudioSystem.getMixer(mixerInfo);
                for (AudioFormat fmt : FALLBACK_FORMATS) {
                    if (mixer.isLineSupported(new DataLine.Info(TargetDataLine.class, fmt))) {
                        devices.add(mixerInfo.getName());
                        break;
                    }
                }
            } catch (Exception ignored) {}
        }
        return devices;
    }

    public void setMuted(boolean mute) {
        muted.set(mute);
        if (mute) levelPercent.set(0);
    }

    public boolean start(Consumer<byte[]> pcmConsumer, Runnable onSpeechStart) {
        return start(pcmConsumer, onSpeechStart, () -> false);
    }

    public synchronized boolean start(Consumer<byte[]> pcmConsumer, Runnable onSpeechStart, BooleanSupplier isSpeakerPlaying) {
        if (running.get()) return true;
        lastError = "";
        TargetDataLine opened = null;
        try {
            opened = openBestSupportedLine();
            if (opened == null) {
                lastError = "No compatible microphone found (checked 16kHz/44.1kHz/48kHz PCM).";
                return false;
            }
            int frameSize = Math.max(2, activeFormat.getFrameSize());
            opened.open(activeFormat, CHUNK_FRAMES * frameSize * 4);
            opened.start();
            micLine = opened;
        } catch (LineUnavailableException | SecurityException | IllegalArgumentException e) {
            if (opened != null) {
                try {
                    opened.close();
                } catch (Exception ignored) {}
            }
            lastError = "Mic error: " + (e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage());
            micLine = null;
            return false;
        }

        running.set(true);
        captureThread = new Thread(
            () -> captureLoop(pcmConsumer, onSpeechStart, isSpeakerPlaying == null ? () -> false : isSpeakerPlaying),
            "ZainAI-MicCapture"
        );
        captureThread.setDaemon(true);
        captureThread.start();
        return true;
    }

    private TargetDataLine openBestSupportedLine() throws LineUnavailableException {
        String desired = getSelectedMixerName();
        if (desired != null && !"System Default".equals(desired)) {
            for (Mixer.Info mixerInfo : AudioSystem.getMixerInfo()) {
                if (mixerInfo.getName().equals(desired)) {
                    Mixer mixer = AudioSystem.getMixer(mixerInfo);
                    TargetDataLine found = tryFormatsOnMixer(mixer);
                    if (found != null) return found;
                }
            }
        }
        // Try system default first across common sample rates
        for (AudioFormat fmt : FALLBACK_FORMATS) {
            DataLine.Info info = new DataLine.Info(TargetDataLine.class, fmt);
            if (AudioSystem.isLineSupported(info)) {
                activeFormat = fmt;
                return (TargetDataLine) AudioSystem.getLine(info);
            }
        }
        // Last resort: scan all installed mixers
        for (Mixer.Info mixerInfo : AudioSystem.getMixerInfo()) {
            try {
                TargetDataLine found = tryFormatsOnMixer(AudioSystem.getMixer(mixerInfo));
                if (found != null) return found;
            } catch (Exception ignored) {}
        }
        return null;
    }

    private TargetDataLine tryFormatsOnMixer(Mixer mixer) throws LineUnavailableException {
        for (AudioFormat fmt : FALLBACK_FORMATS) {
            DataLine.Info info = new DataLine.Info(TargetDataLine.class, fmt);
            if (mixer.isLineSupported(info)) {
                activeFormat = fmt;
                return (TargetDataLine) mixer.getLine(info);
            }
        }
        return null;
    }

    private void captureLoop(Consumer<byte[]> pcmConsumer, Runnable onSpeechStart, BooleanSupplier isSpeakerPlaying) {
        AudioFormat fmt = this.activeFormat;
        int frameSize = Math.max(2, fmt.getFrameSize());
        byte[] buffer = new byte[CHUNK_FRAMES * frameSize];
        boolean wasSpeaking = false;
        int loudStreak = 0;
        int hangoverChunks = 0;

        while (running.get()) {
            TargetDataLine line = this.micLine;
            if (line == null) break;
            int read;
            try {
                read = line.read(buffer, 0, buffer.length);
            } catch (Exception e) {
                if (running.get()) {
                    lastError = "Mic read stopped: " + e.getMessage();
                }
                break;
            }
            if (read <= 0) continue;

            if (muted.get() || (isPushToTalkMode() && !pttHeld.get())) {
                levelPercent.set(0);
                wasSpeaking = false;
                loudStreak = 0;
                hangoverChunks = 0;
                continue;
            }

            byte[] pcm16k = convertTo16kMonoLE(buffer, read, fmt);
            if (pcm16k.length == 0) continue;

            int rms = computeRms16BitLE(pcm16k, pcm16k.length);
            int pct = Math.min(100, (rms * 100) / 3500);
            levelPercent.set(pct);

            int baseThreshold = 180;
            try {
                baseThreshold = ZainConfig.CLIENT.voiceInputThresholdRms.get();
            } catch (IllegalStateException ignored) {}

            // Echo guard: while Zain's own voice plays on speakers, require louder sustained speech
            boolean speakerActive = isSpeakerPlaying.getAsBoolean();
            int effectiveThreshold = speakerActive ? Math.max(580, (int) (baseThreshold * 3.2)) : baseThreshold;
            boolean aboveThreshold = rms >= effectiveThreshold;
            loudStreak = aboveThreshold ? loudStreak + 1 : 0;

            boolean speakingNow = speakerActive ? loudStreak >= 2 : aboveThreshold;
            if (speakingNow && !wasSpeaking && onSpeechStart != null) {
                onSpeechStart.run();
            }
            if (speakingNow) {
                hangoverChunks = 16; // Keep streaming ~1s tail for crisp Gemini VAD turn-end
            } else if (hangoverChunks > 0) {
                hangoverChunks--;
            }
            wasSpeaking = speakingNow;

            if (!isPushToTalkMode()) {
                if (speakerActive && !speakingNow) {
                    continue;
                }
                if (!speakerActive && !speakingNow && hangoverChunks == 0) {
                    continue; // Don't stream pure background silence continuously
                }
            }

            if (pcmConsumer != null) {
                pcmConsumer.accept(pcm16k);
            }
        }
    }

    public synchronized void stop() {
        running.set(false);
        levelPercent.set(0);
        TargetDataLine line = micLine;
        micLine = null;
        if (line != null) {
            try {
                line.stop();
                line.close();
            } catch (Exception ignored) {}
        }
        Thread t = captureThread;
        captureThread = null;
        if (t != null && t != Thread.currentThread()) {
            t.interrupt();
        }
    }

    /** Downmixes stereo to mono and resamples any 16-bit LE PCM format down to 16 kHz mono LE. */
    private static byte[] convertTo16kMonoLE(byte[] raw, int length, AudioFormat src) {
        int channels = Math.max(1, src.getChannels());
        int frameBytes = channels * 2;
        int srcFrames = length / frameBytes;
        if (srcFrames <= 0) return new byte[0];

        if (channels == 1 && Math.abs(src.getSampleRate() - 16000.0F) < 1.0F) {
            byte[] copy = new byte[srcFrames * 2];
            System.arraycopy(raw, 0, copy, 0, copy.length);
            return copy;
        }

        short[] mono = new short[srcFrames];
        for (int i = 0; i < srcFrames; i++) {
            int offset = i * frameBytes;
            int sum = 0;
            for (int c = 0; c < channels; c++) {
                int lo = raw[offset + c * 2] & 0xFF;
                int hi = raw[offset + c * 2 + 1];
                sum += (short) ((hi << 8) | lo);
            }
            mono[i] = (short) (sum / channels);
        }

        double ratio = src.getSampleRate() / 16000.0;
        int outFrames = Math.max(1, (int) Math.floor(srcFrames / ratio));
        byte[] out = new byte[outFrames * 2];
        for (int i = 0; i < outFrames; i++) {
            double srcPos = i * ratio;
            int idx = Math.min(srcFrames - 1, (int) srcPos);
            int next = Math.min(srcFrames - 1, idx + 1);
            double frac = srcPos - idx;
            short sample = (short) Math.round(mono[idx] * (1.0 - frac) + mono[next] * frac);
            out[i * 2] = (byte) (sample & 0xFF);
            out[i * 2 + 1] = (byte) ((sample >> 8) & 0xFF);
        }
        return out;
    }

    private static int computeRms16BitLE(byte[] pcm, int length) {
        int samples = length / 2;
        if (samples == 0) return 0;
        long sum = 0;
        for (int i = 0; i < samples; i++) {
            int lo = pcm[i * 2] & 0xFF;
            int hi = pcm[i * 2 + 1];
            short sample = (short) ((hi << 8) | lo);
            sum += (long) sample * sample;
        }
        return (int) Math.sqrt((double) sum / samples);
    }
}
