package com.zeittresor.bandscoutradio;

import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioTrack;

import java.io.BufferedInputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public class RtlTcpSdrBackend implements RadioBackend, ConfigurableBackend, SourcePlaybackBackend {
    private String host = "127.0.0.1";
    private int port = 1234;
    private String aux = "";
    private SdrMode configuredMode = SdrMode.AUTO;

    private Socket socket;
    private BufferedInputStream input;
    private OutputStream output;
    private int lastSignal = 0;
    private long lastFrequencyHz = 0;
    private int sdrSampleRate = 240000;

    private volatile boolean playing = false;
    private Thread playThread;
    private AudioTrack audioTrack;

    @Override public String name() { return "RTL_TCP SDR bridge"; }

    @Override public void configure(String host, int port, String aux, SdrMode mode) {
        if (host != null && !host.trim().isEmpty()) this.host = host.trim();
        if (port > 0 && port < 65536) this.port = port;
        this.aux = aux == null ? "" : aux.trim();
        this.configuredMode = mode == null ? SdrMode.AUTO : mode;
    }

    @Override public BackendStatus probe() {
        try {
            closeSocket();
            connectSocket(1200);
            return new BackendStatus(true, "Connected to rtl_tcp at " + host + ":" + port + ". Use an external RTL-SDR driver/server on the phone or LAN. This backend can tune, scan by I/Q level and play mono AM/NFM/WFM audio.");
        } catch (Exception e) {
            closeSocket();
            return new BackendStatus(false, "No rtl_tcp server at " + host + ":" + port + " (" + e.getMessage() + "). Start rtl_tcp with an RTL-SDR, or enter the remote host/port.");
        }
    }

    @Override public boolean tune(Band band, int frequencyKhz, AntennaMode antenna) throws Exception {
        ensureSocket();
        sdrSampleRate = sampleRateFor(band, SdrMode.effective(configuredMode, band));
        sendCommand(0x02, sdrSampleRate); // sample rate
        sendCommand(0x03, 0); // auto gain mode where supported
        long hz = Math.max(1L, frequencyKhz) * 1000L;
        sendCommand(0x01, hz); // center frequency
        lastFrequencyHz = hz;
        Thread.sleep(180);
        return true;
    }

    @Override public int readSignal() throws Exception {
        ensureSocket();
        if (playing) return lastSignal;
        byte[] buf = new byte[16384];
        int n = input.read(buf);
        if (n <= 0) return 0;
        lastSignal = estimateSignal(buf, n);
        return lastSignal;
    }

    @Override public List<Station> scan(Band band, AntennaMode antenna, int threshold, ScanCallback callback) throws Exception {
        List<Station> out = new ArrayList<>();
        int span = Math.max(0, band.maxKhz - band.minKhz);
        int step = Math.max(band.stepKhz, span > 0 ? Math.max(1, span / 160) : band.stepKhz);
        if (band == Band.CB_EU_DE || band == Band.CB_40_INTL || band == Band.LPD433 || band == Band.PMR446) step = band.stepKhz;
        if (span == 0) step = 1;
        for (int khz = band.minKhz; khz <= band.maxKhz; khz += step) {
            if (callback != null && callback.isCancelled()) break;
            try {
                tune(band, khz, antenna);
                int sig = readSignal();
                if (callback != null) callback.onProgress(khz, sig, "rtl_tcp I/Q energy");
                if (sig >= threshold) out.add(new Station("SDR candidate " + band.format(khz), band, khz, antenna, sig, false));
            } catch (Exception e) {
                if (callback != null) callback.onProgress(khz, 0, "rtl_tcp error: " + e.getMessage());
            }
        }
        return out;
    }

    @Override public boolean supportsSourcePlayback(Band band, SdrMode mode) {
        SdrMode m = SdrMode.effective(mode, band);
        return m == SdrMode.WFM_MONO || m == SdrMode.NBFM || m == SdrMode.AM || m == SdrMode.RAW_IQ_LEVEL;
    }

    @Override public void startSourcePlayback(Band band, int frequencyKhz, AntennaMode antenna, SdrMode mode, SourceStatusCallback callback) throws Exception {
        stopSourcePlayback();
        final SdrMode effective = SdrMode.effective(mode, band);
        if (!supportsSourcePlayback(band, effective)) throw new Exception("This SDR mode has no audio demodulator. Use Packet monitor for LoRa/Meshtastic/NPR devices or Raw I/Q for signal level only.");
        tune(band, frequencyKhz, antenna);
        playing = true;
        playThread = new Thread(() -> runAudioLoop(band, frequencyKhz, effective, callback), "BandScout-rtl-tcp-audio");
        playThread.start();
    }

    @Override public void stopSourcePlayback() {
        playing = false;
        Thread t = playThread;
        playThread = null;
        if (t != null) {
            try { t.join(500); } catch (Exception ignored) {}
        }
        try {
            if (audioTrack != null) {
                audioTrack.stop();
                audioTrack.release();
            }
        } catch (Exception ignored) {
        } finally {
            audioTrack = null;
        }
    }

    @Override public void stop() {
        stopSourcePlayback();
        closeSocket();
    }

    private void runAudioLoop(Band band, int frequencyKhz, SdrMode mode, SourceStatusCallback cb) {
        final int audioRate = 48000;
        int min = AudioTrack.getMinBufferSize(audioRate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT);
        if (min < 4096) min = 4096;
        audioTrack = new AudioTrack(AudioManager.STREAM_MUSIC, audioRate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT, min * 2, AudioTrack.MODE_STREAM);
        audioTrack.play();
        if (cb != null) cb.onStatus("RTL_TCP playback started: " + band.format(frequencyKhz) + " / " + mode.label + " / " + host + ":" + port);

        byte[] iq = new byte[8192];
        short[] pcm = new short[8192];
        float prevI = 0f, prevQ = 0f, dc = 0f, agc = 1f;
        int decim = Math.max(1, sdrSampleRate / audioRate);
        long bytes = 0;
        long lastReport = System.currentTimeMillis();
        try {
            while (playing) {
                int n = input.read(iq);
                if (n <= 2) continue;
                bytes += n;
                lastSignal = estimateSignal(iq, n);
                int outCount = 0;
                float acc = 0f;
                int accN = 0;
                for (int i = 0; i + 1 < n; i += 2) {
                    float I = ((iq[i] & 0xff) - 127.5f) / 128f;
                    float Q = ((iq[i + 1] & 0xff) - 127.5f) / 128f;
                    float v;
                    if (mode == SdrMode.AM) {
                        float mag = (float) Math.sqrt(I * I + Q * Q);
                        dc = dc * 0.999f + mag * 0.001f;
                        v = (mag - dc) * 5.0f;
                    } else if (mode == SdrMode.RAW_IQ_LEVEL) {
                        v = (Math.abs(I) + Math.abs(Q) - 0.5f) * 0.2f;
                    } else {
                        float cross = prevI * Q - prevQ * I;
                        float dot = prevI * I + prevQ * Q + 1e-9f;
                        v = (float) Math.atan2(cross, dot);
                        if (mode == SdrMode.NBFM) v *= 8.0f;
                        else v *= 1.5f;
                        prevI = I;
                        prevQ = Q;
                    }
                    acc += v;
                    accN++;
                    if (accN >= decim) {
                        float sample = acc / accN;
                        agc = agc * 0.999f + Math.abs(sample) * 0.001f;
                        float scaled = sample / Math.max(0.02f, agc) * 9000f;
                        if (scaled > 32760f) scaled = 32760f;
                        if (scaled < -32760f) scaled = -32760f;
                        if (outCount < pcm.length) pcm[outCount++] = (short) scaled;
                        acc = 0f;
                        accN = 0;
                    }
                }
                if (outCount > 0 && audioTrack != null) audioTrack.write(pcm, 0, outCount);
                long now = System.currentTimeMillis();
                if (cb != null && now - lastReport > 1200) {
                    long kbps = bytes * 8L / Math.max(1L, now - lastReport);
                    cb.onStatus(String.format(Locale.US, "RTL_TCP %s: signal %d, stream approx %d kbit/s, mode %s", band.format(frequencyKhz), lastSignal, kbps, mode.label));
                    bytes = 0;
                    lastReport = now;
                }
            }
        } catch (Exception e) {
            if (cb != null) cb.onStatus("RTL_TCP playback stopped: " + e.getMessage());
        } finally {
            try { if (audioTrack != null) audioTrack.pause(); } catch (Exception ignored) {}
        }
    }

    private int sampleRateFor(Band band, SdrMode mode) {
        SdrMode m = SdrMode.effective(mode, band);
        if (m == SdrMode.WFM_MONO) return 240000;
        if (m == SdrMode.NBFM || m == SdrMode.AM) return 240000;
        return 240000;
    }

    private int estimateSignal(byte[] buf, int n) {
        if (buf == null || n < 2) return 0;
        double sum = 0;
        double sum2 = 0;
        int count = 0;
        for (int i = 0; i < n; i++) {
            double v = (buf[i] & 0xff) - 127.5;
            sum += Math.abs(v);
            sum2 += v * v;
            count++;
        }
        double meanAbs = sum / Math.max(1, count);
        double rms = Math.sqrt(sum2 / Math.max(1, count));
        int signal = (int) Math.round(Math.min(100.0, Math.max(0.0, (rms + meanAbs - 40.0) * 2.8)));
        return signal;
    }

    private synchronized void ensureSocket() throws Exception {
        if (socket == null || socket.isClosed() || !socket.isConnected()) connectSocket(2500);
    }

    private synchronized void connectSocket(int timeoutMs) throws Exception {
        closeSocket();
        socket = new Socket();
        socket.connect(new InetSocketAddress(host, port), timeoutMs);
        socket.setSoTimeout(1200);
        input = new BufferedInputStream(socket.getInputStream(), 64 * 1024);
        output = socket.getOutputStream();
        byte[] banner = new byte[12];
        try { input.read(banner); } catch (SocketTimeoutException ignored) {}
    }

    private synchronized void sendCommand(int command, long parameter) throws Exception {
        ensureSocket();
        byte[] b = new byte[5];
        b[0] = (byte) (command & 0xff);
        b[1] = (byte) ((parameter >> 24) & 0xff);
        b[2] = (byte) ((parameter >> 16) & 0xff);
        b[3] = (byte) ((parameter >> 8) & 0xff);
        b[4] = (byte) (parameter & 0xff);
        output.write(b);
        output.flush();
    }

    private synchronized void closeSocket() {
        try { if (socket != null) socket.close(); } catch (Exception ignored) {}
        socket = null;
        input = null;
        output = null;
        lastFrequencyHz = 0;
    }
}
