package com.zeittresor.bandscoutradio;

import android.content.Context;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioRecord;
import android.media.AudioTrack;
import android.media.MediaRecorder;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public class MicrophoneAcousticBackend implements RadioBackend, SourcePlaybackBackend {
    private final Context context;
    private volatile boolean running = false;
    private Thread monitorThread;
    private AudioRecord recorder;
    private AudioTrack audioTrack;
    private int lastSignal = 0;
    private int sampleRate = 48000;

    public MicrophoneAcousticBackend(Context context) {
        this.context = context.getApplicationContext();
    }

    @Override public String name() { return "Acoustic microphone source"; }
    @Override public String toString() { return name(); }

    @Override public BackendStatus probe() {
        int min = AudioRecord.getMinBufferSize(sampleRate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
        if (min <= 0) return new BackendStatus(false, "No usable microphone input reported by Android.");
        return new BackendStatus(true, "Android microphone path available. This is an acoustic source, not RF. It can monitor audio picked up by the device microphone; waterproof phones may pick up muffled underwater sound through their sealed acoustic path.");
    }

    @Override public boolean tune(Band band, int frequencyKhz, AntennaMode antenna) throws Exception {
        if (band == null || !band.isAcoustic()) throw new Exception("Select the Acoustic microphone band for this backend.");
        return true;
    }

    @Override public int readSignal() { return lastSignal; }

    @Override public List<Station> scan(Band band, AntennaMode antenna, int threshold, ScanCallback callback) throws Exception {
        if (band == null || !band.isAcoustic()) throw new Exception("Acoustic scan only supports the Acoustic microphone band.");
        final int ms = 3600;
        final int bufferSamples = Math.max(4096, AudioRecord.getMinBufferSize(sampleRate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT) / 2);
        AudioRecord ar = createRecorder(bufferSamples * 2);
        short[] buf = new short[bufferSamples];
        long end = System.currentTimeMillis() + ms;
        int peak = 0;
        int avg = 0;
        int reads = 0;
        try {
            ar.startRecording();
            while (System.currentTimeMillis() < end) {
                if (callback != null && callback.isCancelled()) break;
                int n = ar.read(buf, 0, buf.length);
                if (n <= 0) continue;
                int sig = estimateSignal(buf, n);
                peak = Math.max(peak, sig);
                avg += sig;
                reads++;
                lastSignal = sig;
                if (callback != null) callback.onProgress(1, sig, "microphone acoustic level");
            }
        } finally {
            try { ar.stop(); } catch (Exception ignored) {}
            try { ar.release(); } catch (Exception ignored) {}
        }
        List<Station> out = new ArrayList<>();
        int mean = reads == 0 ? 0 : avg / reads;
        if (peak >= threshold) out.add(new Station("Acoustic input peak " + peak + " mean " + mean, band, 1, antenna, peak, false));
        return out;
    }

    @Override public boolean supportsSourcePlayback(Band band, SdrMode mode) {
        if (band == null || !band.isAcoustic()) return false;
        SdrMode m = mode == null ? SdrMode.ACOUSTIC_LEVEL : mode;
        return m == SdrMode.AUTO || m == SdrMode.ACOUSTIC_LEVEL || m == SdrMode.ACOUSTIC_MONITOR;
    }

    @Override public void startSourcePlayback(Band band, int frequencyKhz, AntennaMode antenna, SdrMode mode, SourceStatusCallback callback) throws Exception {
        stopSourcePlayback();
        if (!supportsSourcePlayback(band, mode)) throw new Exception("Acoustic backend supports only acoustic level or acoustic passthrough mode.");
        SdrMode effective = mode == SdrMode.AUTO || mode == null ? SdrMode.ACOUSTIC_LEVEL : mode;
        running = true;
        monitorThread = new Thread(() -> runMonitor(effective, callback), "BandScout-acoustic-monitor");
        monitorThread.start();
    }

    @Override public void stopSourcePlayback() {
        running = false;
        Thread t = monitorThread;
        monitorThread = null;
        if (t != null) {
            try { t.join(700); } catch (Exception ignored) {}
        }
        try { if (recorder != null) { recorder.stop(); recorder.release(); } } catch (Exception ignored) {}
        recorder = null;
        try { if (audioTrack != null) { audioTrack.stop(); audioTrack.release(); } } catch (Exception ignored) {}
        audioTrack = null;
    }

    @Override public void stop() { stopSourcePlayback(); }

    private void runMonitor(SdrMode mode, SourceStatusCallback cb) {
        int min = Math.max(4096, AudioRecord.getMinBufferSize(sampleRate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT));
        short[] buf = new short[min / 2];
        try {
            recorder = createRecorder(min * 2);
            if (mode == SdrMode.ACOUSTIC_MONITOR) {
                int outMin = Math.max(4096, AudioTrack.getMinBufferSize(sampleRate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT));
                audioTrack = new AudioTrack(AudioManager.STREAM_MUSIC, sampleRate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT, outMin * 2, AudioTrack.MODE_STREAM);
                audioTrack.play();
            }
            recorder.startRecording();
            if (cb != null) cb.onStatus(mode == SdrMode.ACOUSTIC_MONITOR ? "Acoustic passthrough started. Keep speaker volume low to avoid feedback." : "Acoustic level monitor started.");
            long lastReport = 0;
            int peak = 0;
            double low = 0, mid = 0, high = 0;
            int frames = 0;
            while (running) {
                int n = recorder.read(buf, 0, buf.length);
                if (n <= 0) continue;
                if (audioTrack != null) audioTrack.write(buf, 0, n);
                int sig = estimateSignal(buf, n);
                lastSignal = sig;
                peak = Math.max(peak, sig);
                BandEnergy e = estimateBandEnergy(buf, n);
                low += e.low;
                mid += e.mid;
                high += e.high;
                frames++;
                long now = System.currentTimeMillis();
                if (cb != null && now - lastReport > 1400) {
                    double denom = Math.max(1, frames);
                    cb.onStatus(String.format(Locale.US, "Acoustic monitor: level %d, peak %d, energy low/mid/high %.1f/%.1f/%.1f", sig, peak, low / denom, mid / denom, high / denom));
                    lastReport = now;
                    peak = 0;
                    low = mid = high = 0;
                    frames = 0;
                }
            }
        } catch (SecurityException se) {
            if (cb != null) cb.onStatus("Microphone permission is missing. Grant RECORD_AUDIO and start again.");
        } catch (Exception e) {
            if (cb != null) cb.onStatus("Acoustic monitor stopped: " + e.getMessage());
        } finally {
            try { if (recorder != null) recorder.stop(); } catch (Exception ignored) {}
            try { if (audioTrack != null) audioTrack.pause(); } catch (Exception ignored) {}
        }
    }

    private AudioRecord createRecorder(int bufferBytes) {
        return new AudioRecord(MediaRecorder.AudioSource.DEFAULT, sampleRate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, bufferBytes);
    }

    private int estimateSignal(short[] buf, int n) {
        if (buf == null || n <= 0) return 0;
        double sum = 0;
        double peak = 0;
        for (int i = 0; i < n; i++) {
            double v = Math.abs(buf[i]);
            sum += v * v;
            if (v > peak) peak = v;
        }
        double rms = Math.sqrt(sum / Math.max(1, n));
        double mixed = rms * 0.75 + peak * 0.25;
        return (int) Math.max(0, Math.min(100, Math.round(20.0 * Math.log10(1.0 + mixed) - 48.0)));
    }

    private BandEnergy estimateBandEnergy(short[] buf, int n) {
        double slow = 0, low = 0, mid = 0, high = 0;
        double prev = 0, prev2 = 0;
        for (int i = 0; i < n; i++) {
            double x = buf[i] / 32768.0;
            slow = slow * 0.995 + x * 0.005;
            double hp1 = x - prev;
            double hp2 = x - 2 * prev + prev2;
            low += Math.abs(slow);
            mid += Math.abs(hp1);
            high += Math.abs(hp2);
            prev2 = prev;
            prev = x;
        }
        double scale = 100.0 / Math.max(1, n);
        return new BandEnergy(low * scale, mid * scale, high * scale);
    }

    private static class BandEnergy {
        final double low, mid, high;
        BandEnergy(double low, double mid, double high) { this.low = low; this.mid = mid; this.high = high; }
    }
}
