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
 * Captures 16 kHz, 16-bit signed little-endian mono PCM audio from the user's microphone
 * on a dedicated daemon thread so Minecraft's render thread is never blocked.
 * Includes device enumeration/selection, live RMS meter, and natural barge-in callback.
 */
public final class AudioCaptureService {
    public static final AudioFormat INPUT_FORMAT = new AudioFormat(16000.0F, 16, 1, true, false);
    private static final int CHUNK_BYTES = 2048; // ~64ms frames

    private final AtomicBoolean running = new AtomicBoolean(false);
    private final AtomicBoolean muted = new AtomicBoolean(false);
    private final AtomicBoolean pttHeld = new AtomicBoolean(false);
    private final AtomicInteger levelPercent = new AtomicInteger(0);
    private volatile String selectedMixerName = "System Default";
    private Thread captureThread;
    private TargetDataLine micLine;

    public boolean isRunning() { return running.get(); }
    public boolean isMuted() { return muted.get(); }
    public int getLevelPercent() { return levelPercent.get(); }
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
        DataLine.Info info = new DataLine.Info(TargetDataLine.class, INPUT_FORMAT);
        for (Mixer.Info mixerInfo : AudioSystem.getMixerInfo()) {
            try {
                Mixer mixer = AudioSystem.getMixer(mixerInfo);
                if (mixer.isLineSupported(info)) {
                    devices.add(mixerInfo.getName());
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

    public boolean start(Consumer<byte[]> pcmConsumer, Runnable onSpeechStart, BooleanSupplier isSpeakerPlaying) {
        if (running.get()) return true;
        try {
            DataLine.Info info = new DataLine.Info(TargetDataLine.class, INPUT_FORMAT);
            micLine = openSelectedLine(info);
            if (micLine == null) return false;
            micLine.open(INPUT_FORMAT, CHUNK_BYTES * 4);
            micLine.start();
        } catch (LineUnavailableException | SecurityException e) {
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

    private TargetDataLine openSelectedLine(DataLine.Info info) throws LineUnavailableException {
        if (selectedMixerName != null && !"System Default".equals(selectedMixerName)) {
            for (Mixer.Info mixerInfo : AudioSystem.getMixerInfo()) {
                if (mixerInfo.getName().equals(selectedMixerName)) {
                    Mixer mixer = AudioSystem.getMixer(mixerInfo);
                    if (mixer.isLineSupported(info)) {
                        return (TargetDataLine) mixer.getLine(info);
                    }
                }
            }
        }
        if (!AudioSystem.isLineSupported(info)) return null;
        return (TargetDataLine) AudioSystem.getLine(info);
    }

    private void captureLoop(Consumer<byte[]> pcmConsumer, Runnable onSpeechStart, BooleanSupplier isSpeakerPlaying) {
        byte[] buffer = new byte[CHUNK_BYTES];
        boolean wasSpeaking = false;
        int loudStreak = 0;

        while (running.get() && micLine != null) {
            int read = micLine.read(buffer, 0, buffer.length);
            if (read <= 0) continue;

            if (muted.get() || (isPushToTalkMode() && !pttHeld.get())) {
                levelPercent.set(0);
                wasSpeaking = false;
                loudStreak = 0;
                continue;
            }

            int rms = computeRms16BitLE(buffer, read);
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
                onSpeechStart.run(); // Triggers barge-in interruption of Zain's voice playback
            }
            wasSpeaking = speakingNow;

            // Skip sending faint speaker echo back to Gemini Live while Zain is talking
            if (speakerActive && !speakingNow && !isPushToTalkMode()) {
                continue;
            }

            byte[] chunk = new byte[read];
            System.arraycopy(buffer, 0, chunk, 0, read);
            pcmConsumer.accept(chunk);
        }
    }

    public void stop() {
        running.set(false);
        levelPercent.set(0);
        if (micLine != null) {
            try {
                micLine.stop();
                micLine.close();
            } catch (Exception ignored) {}
            micLine = null;
        }
        captureThread = null;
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
