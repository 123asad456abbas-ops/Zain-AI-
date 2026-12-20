package com.zainai.ai;

import com.zainai.config.ZainConfig;

import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioSystem;
import javax.sound.sampled.DataLine;
import javax.sound.sampled.FloatControl;
import javax.sound.sampled.LineUnavailableException;
import javax.sound.sampled.SourceDataLine;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

/**
 * Plays back 24 kHz, 16-bit signed little-endian mono PCM audio chunks streamed
 * from Gemini Live API on a dedicated daemon thread.
 * Supports instant flush/interruption, live volume control, and speaking-state callbacks.
 */
public final class AudioPlaybackService {
    public static final AudioFormat OUTPUT_FORMAT = new AudioFormat(24000.0F, 16, 1, true, false);

    private final LinkedBlockingQueue<byte[]> queue = new LinkedBlockingQueue<>(200);
    private final AtomicBoolean running = new AtomicBoolean(false);
    private final AtomicBoolean playing = new AtomicBoolean(false);
    private volatile double liveVolume = -1.0;
    private volatile Consumer<Boolean> onSpeakingChanged;
    private SourceDataLine speakerLine;
    private Thread playbackThread;

    public boolean isPlaying() { return playing.get(); }

    public void setOnSpeakingChanged(Consumer<Boolean> listener) {
        this.onSpeakingChanged = listener;
    }

    public double getLiveVolume() {
        if (liveVolume >= 0.0) return liveVolume;
        try {
            return ZainConfig.CLIENT.outputVolume.get();
        } catch (IllegalStateException ignored) {
            return 0.9;
        }
    }

    public void setLiveVolume(double volume) {
        this.liveVolume = Math.max(0.0, Math.min(1.0, volume));
        try {
            ZainConfig.CLIENT.outputVolume.set(this.liveVolume);
            ZainConfig.CLIENT.outputVolume.save();
        } catch (IllegalStateException ignored) {}
        applyVolume();
    }

    private void updatePlaying(boolean nowPlaying) {
        boolean prev = playing.getAndSet(nowPlaying);
        if (prev != nowPlaying && onSpeakingChanged != null) {
            onSpeakingChanged.accept(nowPlaying);
        }
    }

    public void start() {
        if (running.get()) return;
        try {
            DataLine.Info info = new DataLine.Info(SourceDataLine.class, OUTPUT_FORMAT);
            if (!AudioSystem.isLineSupported(info)) return;
            speakerLine = (SourceDataLine) AudioSystem.getLine(info);
            speakerLine.open(OUTPUT_FORMAT, 24000);
            applyVolume();
            speakerLine.start();
        } catch (LineUnavailableException | SecurityException e) {
            speakerLine = null;
            return;
        }

        running.set(true);
        playbackThread = new Thread(this::playbackLoop, "ZainAI-VoicePlayback");
        playbackThread.setDaemon(true);
        playbackThread.start();
    }

    public void enqueue(byte[] pcm24k) {
        if (pcm24k == null || pcm24k.length == 0) return;
        if (!running.get()) start();
        if (!running.get()) return;
        queue.offer(pcm24k);
    }

    /** Immediately halts current voice output for natural conversation interruption. */
    public void interruptAndClear() {
        queue.clear();
        updatePlaying(false);
        if (speakerLine != null) {
            try {
                speakerLine.flush();
            } catch (Exception ignored) {}
        }
    }

    private void playbackLoop() {
        while (running.get() && speakerLine != null) {
            try {
                byte[] chunk = queue.take();
                updatePlaying(true);
                applyVolume();
                speakerLine.write(chunk, 0, chunk.length);
                if (queue.isEmpty()) updatePlaying(false);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
        }
        updatePlaying(false);
    }

    private void applyVolume() {
        if (speakerLine == null || !speakerLine.isControlSupported(FloatControl.Type.MASTER_GAIN)) return;
        double vol = getLiveVolume();
        FloatControl gain = (FloatControl) speakerLine.getControl(FloatControl.Type.MASTER_GAIN);
        float dB = vol <= 0.01 ? gain.getMinimum() : (float) (20.0 * Math.log10(Math.min(1.0, vol)));
        gain.setValue(Math.max(gain.getMinimum(), Math.min(gain.getMaximum(), dB)));
    }

    public void stop() {
        running.set(false);
        interruptAndClear();
        if (playbackThread != null) {
            playbackThread.interrupt();
            playbackThread = null;
        }
        if (speakerLine != null) {
            try {
                speakerLine.stop();
                speakerLine.close();
            } catch (Exception ignored) {}
            speakerLine = null;
        }
    }
}
