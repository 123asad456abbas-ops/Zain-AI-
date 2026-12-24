package com.zainai.ai;

import com.zainai.config.ZainConfig;

import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioSystem;
import javax.sound.sampled.DataLine;
import javax.sound.sampled.FloatControl;
import javax.sound.sampled.LineUnavailableException;
import javax.sound.sampled.Mixer;
import javax.sound.sampled.SourceDataLine;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

/**
 * Plays back 24 kHz, 16-bit signed little-endian mono PCM audio chunks streamed
 * from Gemini Live API on a dedicated daemon thread.
 * Falls back across common speaker formats (48 kHz / 44.1 kHz, mono / stereo)
 * so headsets and Windows sound cards always produce audible speech.
 */
public final class AudioPlaybackService {
    public static final AudioFormat OUTPUT_FORMAT = new AudioFormat(24000.0F, 16, 1, true, false);
    private static final AudioFormat[] FALLBACK_FORMATS = {
        OUTPUT_FORMAT,
        new AudioFormat(48000.0F, 16, 1, true, false),
        new AudioFormat(48000.0F, 16, 2, true, false),
        new AudioFormat(44100.0F, 16, 2, true, false),
        new AudioFormat(44100.0F, 16, 1, true, false),
        new AudioFormat(24000.0F, 16, 2, true, false)
    };

    private final LinkedBlockingQueue<byte[]> queue = new LinkedBlockingQueue<>(240);
    private final AtomicBoolean running = new AtomicBoolean(false);
    private final AtomicBoolean playing = new AtomicBoolean(false);
    private volatile double liveVolume = -1.0;
    private volatile String lastError = "";
    private volatile Consumer<Boolean> onSpeakingChanged;
    private volatile AudioFormat activeFormat = OUTPUT_FORMAT;
    private volatile SourceDataLine speakerLine;
    private volatile Thread playbackThread;

    public boolean isPlaying() { return playing.get(); }
    public boolean isRunning() { return running.get(); }
    public String getLastError() { return lastError; }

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

    public synchronized boolean start() {
        if (running.get()) return true;
        lastError = "";
        SourceDataLine opened = null;
        try {
            opened = openBestSupportedLine();
            if (opened == null) {
                lastError = "No compatible speaker/headphone output line found.";
                return false;
            }
            int bufSize = Math.max(24000, Math.round(activeFormat.getSampleRate()) * activeFormat.getFrameSize() / 2);
            opened.open(activeFormat, bufSize);
            speakerLine = opened;
            applyVolume();
            opened.start();
        } catch (LineUnavailableException | SecurityException | IllegalArgumentException e) {
            if (opened != null) {
                try {
                    opened.close();
                } catch (Exception ignored) {}
            }
            lastError = "Audio output error: " + (e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage());
            speakerLine = null;
            return false;
        }

        running.set(true);
        playbackThread = new Thread(this::playbackLoop, "ZainAI-VoicePlayback");
        playbackThread.setDaemon(true);
        playbackThread.start();
        return true;
    }

    private SourceDataLine openBestSupportedLine() throws LineUnavailableException {
        for (AudioFormat fmt : FALLBACK_FORMATS) {
            DataLine.Info info = new DataLine.Info(SourceDataLine.class, fmt);
            if (AudioSystem.isLineSupported(info)) {
                activeFormat = fmt;
                return (SourceDataLine) AudioSystem.getLine(info);
            }
        }
        for (Mixer.Info mixerInfo : AudioSystem.getMixerInfo()) {
            try {
                Mixer mixer = AudioSystem.getMixer(mixerInfo);
                for (AudioFormat fmt : FALLBACK_FORMATS) {
                    DataLine.Info info = new DataLine.Info(SourceDataLine.class, fmt);
                    if (mixer.isLineSupported(info)) {
                        activeFormat = fmt;
                        return (SourceDataLine) mixer.getLine(info);
                    }
                }
            } catch (Exception ignored) {}
        }
        return null;
    }

    public void enqueue(byte[] pcm24k) {
        if (pcm24k == null || pcm24k.length == 0) return;
        if (!running.get() && !start()) return;
        queue.offer(pcm24k);
    }

    /** Immediately halts current voice output for natural conversation interruption. */
    public void interruptAndClear() {
        queue.clear();
        updatePlaying(false);
        SourceDataLine line = this.speakerLine;
        if (line != null) {
            try {
                line.flush();
            } catch (Exception ignored) {}
        }
    }

    private void playbackLoop() {
        while (running.get()) {
            SourceDataLine line = this.speakerLine;
            if (line == null) break;
            try {
                byte[] chunk = queue.poll(120, java.util.concurrent.TimeUnit.MILLISECONDS);
                if (chunk == null) {
                    if (playing.get() && isHardwareBufferEmpty()) {
                        updatePlaying(false);
                    }
                    continue;
                }
                line = this.speakerLine;
                if (line == null || !running.get()) break;
                updatePlaying(true);
                applyVolume();
                byte[] converted = convertFrom24kMonoLE(chunk, this.activeFormat);
                line.write(converted, 0, converted.length);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            } catch (Exception e) {
                if (running.get()) {
                    lastError = "Playback write failed: " + e.getMessage();
                }
                break;
            }
        }
        updatePlaying(false);
    }

    private boolean isHardwareBufferEmpty() {
        SourceDataLine line = this.speakerLine;
        if (line == null) return true;
        try {
            int buffered = line.getBufferSize() - line.available();
            return buffered <= 1024;
        } catch (Exception ignored) {
            return true;
        }
    }

    /** Converts 24 kHz mono 16-bit LE PCM to the speaker's actual sample rate and channel count. */
    private static byte[] convertFrom24kMonoLE(byte[] pcm24k, AudioFormat dst) {
        int dstChannels = Math.max(1, dst.getChannels());
        float dstRate = dst.getSampleRate();
        if (dstChannels == 1 && Math.abs(dstRate - 24000.0F) < 1.0F) {
            return pcm24k;
        }
        int srcSamples = pcm24k.length / 2;
        if (srcSamples <= 0) return new byte[0];

        double ratio = dstRate / 24000.0;
        int outSamples = Math.max(1, (int) Math.round(srcSamples * ratio));
        byte[] out = new byte[outSamples * dstChannels * 2];

        for (int i = 0; i < outSamples; i++) {
            double srcPos = i / ratio;
            int idx = Math.min(srcSamples - 1, (int) srcPos);
            int next = Math.min(srcSamples - 1, idx + 1);
            double frac = srcPos - idx;

            short s0 = (short) (((pcm24k[idx * 2 + 1]) << 8) | (pcm24k[idx * 2] & 0xFF));
            short s1 = (short) (((pcm24k[next * 2 + 1]) << 8) | (pcm24k[next * 2] & 0xFF));
            short sample = (short) Math.round(s0 * (1.0 - frac) + s1 * frac);

            byte lo = (byte) (sample & 0xFF);
            byte hi = (byte) ((sample >> 8) & 0xFF);
            int base = i * dstChannels * 2;
            for (int c = 0; c < dstChannels; c++) {
                out[base + c * 2] = lo;
                out[base + c * 2 + 1] = hi;
            }
        }
        return out;
    }

    private void applyVolume() {
        SourceDataLine line = this.speakerLine;
        if (line == null) return;
        try {
            if (!line.isControlSupported(FloatControl.Type.MASTER_GAIN)) return;
            double vol = getLiveVolume();
            FloatControl gain = (FloatControl) line.getControl(FloatControl.Type.MASTER_GAIN);
            float dB = vol <= 0.01 ? gain.getMinimum() : (float) (20.0 * Math.log10(Math.min(1.0, vol)));
            gain.setValue(Math.max(gain.getMinimum(), Math.min(gain.getMaximum(), dB)));
        } catch (Exception ignored) {}
    }

    public synchronized void stop() {
        running.set(false);
        interruptAndClear();
        Thread t = playbackThread;
        playbackThread = null;
        if (t != null && t != Thread.currentThread()) {
            t.interrupt();
        }
        SourceDataLine line = speakerLine;
        speakerLine = null;
        if (line != null) {
            try {
                line.stop();
                line.close();
            } catch (Exception ignored) {}
        }
    }
}
