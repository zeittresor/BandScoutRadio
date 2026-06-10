package com.zeittresor.bandscoutradio;

import android.content.Context;
import android.content.pm.PackageManager;
import android.graphics.ImageFormat;
import android.graphics.SurfaceTexture;
import android.hardware.Camera;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioTrack;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

@SuppressWarnings("deprecation")
public class CameraPpgPulseBackend implements RadioBackend, SourcePlaybackBackend, Camera.PreviewCallback {
    private final Context context;
    private volatile boolean running = false;
    private volatile int lastSignal = 0;
    private volatile String lastStatus = "camera PPG idle";
    private volatile double toneHz = 220.0;
    private volatile double amplitude = 0.05;
    private volatile long lastBeatMs = 0;
    private volatile double bpmEstimate = 0.0;
    private Thread toneThread;
    private AudioTrack audioTrack;
    private Camera camera;
    private SurfaceTexture dummyTexture;
    private double baseline = 0.0;
    private double previousHigh = 0.0;
    private long previousAcceptedBeatMs = 0;
    private int previewWidth = 320;
    private int previewHeight = 240;

    public CameraPpgPulseBackend(Context context) {
        this.context = context.getApplicationContext();
    }

    @Override public String name() { return "Camera/flash PPG pulse source"; }
    @Override public String toString() { return name(); }

    @Override public BackendStatus probe() {
        boolean camFeature = context.getPackageManager().hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY)
                || context.getPackageManager().hasSystemFeature(PackageManager.FEATURE_CAMERA)
                || context.getPackageManager().hasSystemFeature(PackageManager.FEATURE_CAMERA_FRONT);
        int count = 0;
        try { count = Camera.getNumberOfCameras(); } catch (Exception ignored) {}
        boolean flash = context.getPackageManager().hasSystemFeature(PackageManager.FEATURE_CAMERA_FLASH);
        boolean usable = camFeature && count > 0;
        String msg = "Cameras visible through legacy Camera API: " + count
                + ". Flash feature: " + (flash ? "yes" : "no")
                + ". PPG works best with rear camera + torch and a fingertip gently covering lens/flash."
                + " This is a camera-light pulse estimate, not raw fingerprint-sensor access.";
        return new BackendStatus(usable, msg);
    }

    @Override public boolean tune(Band band, int frequencyKhz, AntennaMode antenna) throws Exception {
        ensureBand(band);
        return true;
    }

    @Override public int readSignal() { return lastSignal; }

    @Override public List<Station> scan(Band band, AntennaMode antenna, int threshold, ScanCallback callback) throws Exception {
        ensureBand(band);
        BackendStatus p = probe();
        if (callback != null) callback.onProgress(1, p.usable ? 60 : 0, p.message);
        List<Station> out = new ArrayList<>();
        if (p.usable && 60 >= Math.max(0, threshold)) {
            out.add(new Station("Camera/flash PPG pulse source", band, 1, antenna, 60, false));
        }
        return out;
    }

    @Override public boolean supportsSourcePlayback(Band band, SdrMode mode) {
        return band == Band.SENSOR_CAMERA_PPG;
    }

    @Override public void startSourcePlayback(Band band, int frequencyKhz, AntennaMode antenna, SdrMode mode, SourceStatusCallback callback) throws Exception {
        stopSourcePlayback();
        ensureBand(band);
        startCamera();
        running = true;
        toneThread = new Thread(() -> runToneLoop(callback), "BandScout-camera-ppg");
        toneThread.start();
    }

    @Override public void stopSourcePlayback() {
        running = false;
        Thread t = toneThread;
        toneThread = null;
        if (t != null) {
            try { t.join(900); } catch (Exception ignored) {}
        }
        stopCamera();
        try { if (audioTrack != null) { audioTrack.stop(); audioTrack.release(); } } catch (Exception ignored) {}
        audioTrack = null;
    }

    @Override public void stop() { stopSourcePlayback(); }

    private void ensureBand(Band band) throws Exception {
        if (band != Band.SENSOR_CAMERA_PPG) throw new Exception("Select Camera/flash PPG pulse tone for this backend.");
        BackendStatus p = probe();
        if (!p.usable) throw new Exception(p.message);
    }

    private void startCamera() throws Exception {
        int cameraId = findBackCameraOrFirst();
        camera = Camera.open(cameraId);
        Camera.Parameters params = camera.getParameters();
        Camera.Size best = chooseSmallPreview(params.getSupportedPreviewSizes());
        if (best != null) {
            previewWidth = best.width;
            previewHeight = best.height;
            params.setPreviewSize(best.width, best.height);
        }
        params.setPreviewFormat(ImageFormat.NV21);
        try {
            List<String> flashes = params.getSupportedFlashModes();
            if (flashes != null && flashes.contains(Camera.Parameters.FLASH_MODE_TORCH)) {
                params.setFlashMode(Camera.Parameters.FLASH_MODE_TORCH);
            }
        } catch (Exception ignored) {}
        try { camera.setParameters(params); } catch (Exception ignored) {}
        dummyTexture = new SurfaceTexture(17);
        camera.setPreviewTexture(dummyTexture);
        int bufferSize = previewWidth * previewHeight * ImageFormat.getBitsPerPixel(ImageFormat.NV21) / 8;
        camera.addCallbackBuffer(new byte[Math.max(bufferSize, 320 * 240 * 3 / 2)]);
        camera.setPreviewCallbackWithBuffer(this);
        camera.startPreview();
    }

    private int findBackCameraOrFirst() {
        int n = 0;
        try { n = Camera.getNumberOfCameras(); } catch (Exception ignored) {}
        Camera.CameraInfo info = new Camera.CameraInfo();
        for (int i = 0; i < n; i++) {
            try {
                Camera.getCameraInfo(i, info);
                if (info.facing == Camera.CameraInfo.CAMERA_FACING_BACK) return i;
            } catch (Exception ignored) {}
        }
        return 0;
    }

    private Camera.Size chooseSmallPreview(List<Camera.Size> sizes) {
        if (sizes == null || sizes.isEmpty()) return null;
        Camera.Size best = sizes.get(0);
        int bestScore = Integer.MAX_VALUE;
        for (Camera.Size s : sizes) {
            int pixels = s.width * s.height;
            int score = Math.abs(pixels - 320 * 240) + Math.abs(s.width - 320) * 50;
            if (score < bestScore) { best = s; bestScore = score; }
        }
        return best;
    }

    private void stopCamera() {
        try {
            if (camera != null) {
                camera.setPreviewCallbackWithBuffer(null);
                camera.stopPreview();
                Camera.Parameters params = camera.getParameters();
                try {
                    List<String> flashes = params.getSupportedFlashModes();
                    if (flashes != null && flashes.contains(Camera.Parameters.FLASH_MODE_OFF)) {
                        params.setFlashMode(Camera.Parameters.FLASH_MODE_OFF);
                        camera.setParameters(params);
                    }
                } catch (Exception ignored) {}
                camera.release();
            }
        } catch (Exception ignored) {
        } finally {
            camera = null;
            dummyTexture = null;
        }
    }

    @Override public void onPreviewFrame(byte[] data, Camera cam) {
        if (!running || data == null || data.length == 0) return;
        int framePixels = Math.min(previewWidth * previewHeight, data.length);
        long sum = 0;
        int count = 0;
        int step = Math.max(1, framePixels / 5000);
        for (int i = 0; i < framePixels; i += step) {
            sum += data[i] & 0xff;
            count++;
        }
        double avg = count <= 0 ? 0.0 : sum / (double) count;
        if (baseline <= 0.0) baseline = avg;
        baseline = baseline * 0.985 + avg * 0.015;
        double high = avg - baseline;
        int sig = Math.max(0, Math.min(100, (int)Math.round(Math.abs(high) * 4.0)));
        long now = System.currentTimeMillis();
        boolean risingPeak = high > 1.8 && previousHigh <= 1.8;
        if (risingPeak && now - previousAcceptedBeatMs > 320 && now - previousAcceptedBeatMs < 2200) {
            double instantBpm = 60000.0 / (now - previousAcceptedBeatMs);
            if (instantBpm >= 35.0 && instantBpm <= 190.0) {
                bpmEstimate = bpmEstimate <= 0.0 ? instantBpm : bpmEstimate * 0.78 + instantBpm * 0.22;
                lastBeatMs = now;
            }
            previousAcceptedBeatMs = now;
        } else if (risingPeak && now - previousAcceptedBeatMs >= 2200) {
            previousAcceptedBeatMs = now;
        }
        previousHigh = high;
        lastSignal = Math.max(sig, bpmEstimate > 0.0 ? 55 : 10);
        toneHz = bpmEstimate > 0.0 ? 120.0 + bpmEstimate * 3.2 : 180.0 + sig * 12.0;
        amplitude = 0.04 + Math.min(0.18, lastSignal / 700.0);
        lastStatus = String.format(Locale.US, "Camera PPG: avg %.1f, delta %.2f, signal %d, bpm %s", avg, high, lastSignal, bpmEstimate > 0.0 ? String.format(Locale.US, "%.1f", bpmEstimate) : "detecting");
        try { if (cam != null) cam.addCallbackBuffer(data); } catch (Exception ignored) {}
    }

    private void runToneLoop(SourceStatusCallback cb) {
        final int sr = 44100;
        final int frames = 1024;
        short[] out = new short[frames];
        double phase = 0.0;
        long lastReport = 0;
        try {
            int min = Math.max(frames * 4, AudioTrack.getMinBufferSize(sr, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT));
            audioTrack = new AudioTrack(AudioManager.STREAM_MUSIC, sr, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT, min * 2, AudioTrack.MODE_STREAM);
            audioTrack.play();
            if (cb != null) cb.onStatus("Camera PPG started. Cover the rear lens/flash gently with a fingertip. The torch may warm the device; stop if it gets uncomfortable.");
            while (running) {
                double f = Math.max(60.0, Math.min(1600.0, toneHz));
                double a = Math.max(0.0, Math.min(0.30, amplitude));
                long age = System.currentTimeMillis() - lastBeatMs;
                double beatBoost = age < 90 ? (1.0 - age / 90.0) * 0.22 : 0.0;
                double inc = 2.0 * Math.PI * f / sr;
                for (int i = 0; i < frames; i++) {
                    out[i] = (short)(Math.sin(phase) * Math.min(0.35, a + beatBoost) * 32767.0);
                    phase += inc;
                    if (phase > Math.PI * 2.0) phase -= Math.PI * 2.0;
                }
                if (audioTrack != null) audioTrack.write(out, 0, out.length);
                long now = System.currentTimeMillis();
                if (cb != null && now - lastReport > 1100) {
                    cb.onStatus(lastStatus + " — camera PPG estimate only");
                    lastReport = now;
                }
            }
        } catch (Exception e) {
            if (cb != null) cb.onStatus("Camera PPG stopped: " + e.getMessage());
        }
    }
}
