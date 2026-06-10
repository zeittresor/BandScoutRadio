package com.zeittresor.bandscoutradio;

import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioRecord;
import android.media.AudioTrack;
import android.media.MediaRecorder;
import android.os.Bundle;
import android.os.Looper;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public class SensorSonificationBackend implements RadioBackend, SourcePlaybackBackend, SensorEventListener, LocationListener {
    private final Context context;
    private final SensorManager sensorManager;
    private final LocationManager locationManager;
    private volatile boolean running = false;
    private volatile Band activeBand = Band.SENSOR_ORIENTATION;
    private volatile double toneHz = 440.0;
    private volatile double amplitude = 0.08;
    private volatile int lastSignal = 0;
    private volatile String lastStatus = "sensor idle";
    private Thread toneThread;
    private AudioTrack audioTrack;
    private AudioRecord geigerRecorder;
    private float[] lastAccel;
    private float[] lastMag;
    private Location originLocation;

    public SensorSonificationBackend(Context context) {
        this.context = context.getApplicationContext();
        this.sensorManager = (SensorManager) this.context.getSystemService(Context.SENSOR_SERVICE);
        this.locationManager = (LocationManager) this.context.getSystemService(Context.LOCATION_SERVICE);
    }

    @Override public String name() { return "Sensor sonification source"; }
    @Override public String toString() { return name(); }

    @Override public BackendStatus probe() {
        if (sensorManager == null) return new BackendStatus(false, "Android SensorManager is not available on this device.");
        List<Sensor> sensors = sensorManager.getSensorList(Sensor.TYPE_ALL);
        StringBuilder sb = new StringBuilder();
        sb.append("Android SensorManager available. Sensors: ").append(sensors.size());
        appendSensorFlag(sb, "rotation", Sensor.TYPE_ROTATION_VECTOR);
        appendSensorFlag(sb, "accelerometer", Sensor.TYPE_ACCELEROMETER);
        appendSensorFlag(sb, "gyroscope", Sensor.TYPE_GYROSCOPE);
        appendSensorFlag(sb, "magnetic", Sensor.TYPE_MAGNETIC_FIELD);
        appendSensorFlag(sb, "proximity/ToF", Sensor.TYPE_PROXIMITY);
        appendSensorFlag(sb, "light", Sensor.TYPE_LIGHT);
        appendSensorFlag(sb, "pressure", Sensor.TYPE_PRESSURE);
        appendSensorFlag(sb, "ambient-temp", Sensor.TYPE_AMBIENT_TEMPERATURE);
        appendSensorFlag(sb, "heart-rate", Sensor.TYPE_HEART_RATE);
        appendSensorFlag(sb, "heart-beat", Sensor.TYPE_HEART_BEAT);
        sb.append(". Battery temperature telemetry: ").append(readBatteryTemperatureCelsius() == null ? "not readable" : "readable");
        sb.append(". GPS/network location tone requires Android location permission and an enabled provider.");
        sb.append(". Heart-rate/heart-beat modes use Android body sensors only when the device exposes them and BODY_SENSORS permission is granted.");
        sb.append(". Geiger mode uses microphone click detection from an external Geiger audio source; it is not an ionizing-radiation sensor.");
        return new BackendStatus(!sensors.isEmpty(), sb.toString());
    }

    private void appendSensorFlag(StringBuilder sb, String label, int type) {
        sb.append("; ").append(label).append(availableSensor(type) == null ? " no" : " yes");
    }

    @Override public boolean tune(Band band, int frequencyKhz, AntennaMode antenna) throws Exception {
        if (band == null || !band.isSensor()) throw new Exception("Select a Sensor band for this backend.");
        ensureBandUsable(band);
        activeBand = band;
        return true;
    }

    @Override public int readSignal() { return lastSignal; }

    @Override public List<Station> scan(Band band, AntennaMode antenna, int threshold, ScanCallback callback) throws Exception {
        if (band == null || !band.isSensor()) throw new Exception("Sensor scan only supports Sensor bands.");
        List<Station> out = new ArrayList<>();
        boolean ok;
        String note;
        try {
            ensureBandUsable(band);
            ok = true;
            note = capabilityDescription(band);
        } catch (Exception e) {
            ok = false;
            note = e.getMessage();
        }
        int signal = ok ? Math.max(50, lastSignal) : 0;
        if (callback != null) callback.onProgress(1, signal, note);
        if (ok && signal >= Math.max(0, threshold)) {
            out.add(new Station(band.label + " source", band, 1, antenna, signal, false));
        }
        return out;
    }

    @Override public boolean supportsSourcePlayback(Band band, SdrMode mode) {
        return band != null && band.isSensor() && band != Band.SENSOR_CAMERA_PPG && band != Band.SENSOR_FINGERPRINT_DIAG;
    }

    @Override public void startSourcePlayback(Band band, int frequencyKhz, AntennaMode antenna, SdrMode mode, SourceStatusCallback callback) throws Exception {
        stopSourcePlayback();
        if (!supportsSourcePlayback(band, mode)) throw new Exception("Sensor backend supports only Sensor bands.");
        ensureBandUsable(band);
        activeBand = band;
        running = true;
        if (band == Band.SENSOR_CAMERA_PPG || band == Band.SENSOR_FINGERPRINT_DIAG) {
            throw new Exception("This sensor band is handled by a different backend: " + band.label);
        }
        if (band == Band.SENSOR_GEIGER_AUDIO) {
            toneThread = new Thread(() -> runGeigerAudioMonitor(callback), "BandScout-geiger-audio");
        } else {
            registerForBand(band);
            toneThread = new Thread(() -> runToneLoop(callback), "BandScout-sensor-tone");
        }
        toneThread.start();
    }

    @Override public void stopSourcePlayback() {
        running = false;
        try { if (sensorManager != null) sensorManager.unregisterListener(this); } catch (Exception ignored) {}
        try { if (locationManager != null) locationManager.removeUpdates(this); } catch (Exception ignored) {}
        Thread t = toneThread;
        toneThread = null;
        if (t != null) {
            try { t.join(800); } catch (Exception ignored) {}
        }
        try { if (audioTrack != null) { audioTrack.stop(); audioTrack.release(); } } catch (Exception ignored) {}
        audioTrack = null;
        try { if (geigerRecorder != null) { geigerRecorder.stop(); geigerRecorder.release(); } } catch (Exception ignored) {}
        geigerRecorder = null;
    }

    @Override public void stop() { stopSourcePlayback(); }

    private void registerForBand(Band band) throws Exception {
        if (band == Band.SENSOR_GPS_MOTION) {
            if (locationManager == null) throw new Exception("LocationManager not available.");
            boolean requested = false;
            try {
                if (locationManager.isProviderEnabled(LocationManager.GPS_PROVIDER)) {
                    locationManager.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000L, 0.0f, this, Looper.getMainLooper());
                    requested = true;
                }
            } catch (SecurityException se) { throw new Exception("Location permission missing."); }
            try {
                if (locationManager.isProviderEnabled(LocationManager.NETWORK_PROVIDER)) {
                    locationManager.requestLocationUpdates(LocationManager.NETWORK_PROVIDER, 1500L, 0.0f, this, Looper.getMainLooper());
                    requested = true;
                }
            } catch (SecurityException se) { throw new Exception("Location permission missing."); }
            if (!requested) throw new Exception("No enabled GPS/network location provider.");
            setTone(180, 0.05, 5, "Waiting for location updates...");
            return;
        }
        if (band == Band.SENSOR_BATTERY_THERMAL) {
            Double temp = readBatteryTemperatureCelsius();
            if (temp == null) throw new Exception("Battery temperature telemetry is not readable.");
            applyTemperatureTone(temp, "battery/device temperature");
            return;
        }
        int type = sensorTypeForBand(band);
        Sensor s = availableSensor(type);
        if (band == Band.SENSOR_ORIENTATION && s == null) {
            Sensor a = availableSensor(Sensor.TYPE_ACCELEROMETER);
            Sensor m = availableSensor(Sensor.TYPE_MAGNETIC_FIELD);
            if (a != null && m != null) {
                sensorManager.registerListener(this, a, SensorManager.SENSOR_DELAY_GAME);
                sensorManager.registerListener(this, m, SensorManager.SENSOR_DELAY_GAME);
                return;
            }
        }
        if (s == null) throw new Exception("Required Android sensor is not exposed: " + band.label);
        sensorManager.registerListener(this, s, SensorManager.SENSOR_DELAY_GAME);
    }

    private void ensureBandUsable(Band band) throws Exception {
        if (sensorManager == null) throw new Exception("Android SensorManager is not available.");
        if (band == Band.SENSOR_GPS_MOTION) return;
        if (band == Band.SENSOR_BATTERY_THERMAL) {
            if (readBatteryTemperatureCelsius() == null) throw new Exception("Battery temperature telemetry is not readable.");
            return;
        }
        if (band == Band.SENSOR_CAMERA_PPG || band == Band.SENSOR_FINGERPRINT_DIAG) {
            throw new Exception("This band is not handled by Sensor sonification source. Select the dedicated Camera PPG or Fingerprint diagnostic backend.");
        }
        if (band == Band.SENSOR_GEIGER_AUDIO) {
            int min = AudioRecord.getMinBufferSize(44100, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
            if (min <= 0) throw new Exception("Microphone path is not usable for Geiger click detection.");
            return;
        }
        int type = sensorTypeForBand(band);
        if (availableSensor(type) != null) return;
        if (band == Band.SENSOR_ORIENTATION && availableSensor(Sensor.TYPE_ACCELEROMETER) != null && availableSensor(Sensor.TYPE_MAGNETIC_FIELD) != null) return;
        throw new Exception("Required Android sensor is not exposed: " + band.label);
    }

    private String capabilityDescription(Band band) {
        if (band == Band.SENSOR_GPS_MOTION) return "GPS/network position tone: requires location permission and enabled provider.";
        if (band == Band.SENSOR_BATTERY_THERMAL) return "Battery/device temperature telemetry tone.";
        if (band == Band.SENSOR_GEIGER_AUDIO) return "External Geiger audio click detector through microphone.";
        if (band == Band.SENSOR_HEART_RATE) return "Android heart-rate body sensor; requires BODY_SENSORS permission and actual heart-rate hardware.";
        if (band == Band.SENSOR_HEART_BEAT) return "Android heart-beat body sensor; requires BODY_SENSORS permission and actual heart-beat hardware.";
        Sensor s = availableSensor(sensorTypeForBand(band));
        if (s != null) return "Android sensor: " + s.getName() + ", vendor " + s.getVendor() + ", resolution " + s.getResolution();
        return "Orientation fallback via accelerometer + magnetic field sensors.";
    }

    private int sensorTypeForBand(Band band) {
        switch (band) {
            case SENSOR_ORIENTATION: return Sensor.TYPE_ROTATION_VECTOR;
            case SENSOR_MOTION_SHOCK: return Sensor.TYPE_ACCELEROMETER;
            case SENSOR_GYRO: return Sensor.TYPE_GYROSCOPE;
            case SENSOR_PROXIMITY_TOF: return Sensor.TYPE_PROXIMITY;
            case SENSOR_LIGHT: return Sensor.TYPE_LIGHT;
            case SENSOR_PRESSURE: return Sensor.TYPE_PRESSURE;
            case SENSOR_THERMAL_AMBIENT: return Sensor.TYPE_AMBIENT_TEMPERATURE;
            case SENSOR_HEART_RATE: return Sensor.TYPE_HEART_RATE;
            case SENSOR_HEART_BEAT: return Sensor.TYPE_HEART_BEAT;
            default: return Sensor.TYPE_ACCELEROMETER;
        }
    }

    private Sensor availableSensor(int type) {
        if (sensorManager == null) return null;
        try { return sensorManager.getDefaultSensor(type); }
        catch (Exception e) { return null; }
    }

    @Override public void onSensorChanged(SensorEvent event) {
        if (event == null || event.sensor == null || event.values == null) return;
        int type = event.sensor.getType();
        Band band = activeBand;
        if (band == Band.SENSOR_ORIENTATION) {
            if (type == Sensor.TYPE_ROTATION_VECTOR) {
                float[] rm = new float[9];
                float[] ori = new float[3];
                SensorManager.getRotationMatrixFromVector(rm, event.values);
                SensorManager.getOrientation(rm, ori);
                applyOrientationTone(ori[0], ori[1], ori[2]);
            } else if (type == Sensor.TYPE_ACCELEROMETER) {
                lastAccel = event.values.clone();
                computeFallbackOrientation();
            } else if (type == Sensor.TYPE_MAGNETIC_FIELD) {
                lastMag = event.values.clone();
                computeFallbackOrientation();
            }
            return;
        }
        if (band == Band.SENSOR_MOTION_SHOCK && type == Sensor.TYPE_ACCELEROMETER) {
            double mag = Math.sqrt(event.values[0] * event.values[0] + event.values[1] * event.values[1] + event.values[2] * event.values[2]);
            double shock = Math.abs(mag - 9.80665);
            int sig = clamp((int)Math.round(shock * 12.0), 0, 100);
            setTone(90 + sig * 18, 0.04 + sig / 600.0, sig, String.format(Locale.US, "Motion/shock: %.2f m/s² delta", shock));
        } else if (band == Band.SENSOR_GYRO && type == Sensor.TYPE_GYROSCOPE) {
            double mag = Math.sqrt(event.values[0] * event.values[0] + event.values[1] * event.values[1] + event.values[2] * event.values[2]);
            int sig = clamp((int)Math.round(mag * 28.0), 0, 100);
            setTone(140 + sig * 16, 0.05 + sig / 700.0, sig, String.format(Locale.US, "Gyro: %.3f rad/s", mag));
        } else if (band == Band.SENSOR_PROXIMITY_TOF && type == Sensor.TYPE_PROXIMITY) {
            float max = Math.max(1.0f, event.sensor.getMaximumRange());
            double near = 1.0 - Math.min(max, Math.max(0, event.values[0])) / max;
            int sig = clamp((int)Math.round(near * 100.0), 0, 100);
            setTone(220 + sig * 20, 0.04 + sig / 550.0, sig, String.format(Locale.US, "Proximity/ToF: %.2f of %.2f", event.values[0], max));
        } else if (band == Band.SENSOR_LIGHT && type == Sensor.TYPE_LIGHT) {
            double lux = Math.max(0.0, event.values[0]);
            int sig = clamp((int)Math.round(Math.log10(1.0 + lux) * 28.0), 0, 100);
            setTone(120 + sig * 22, 0.05 + sig / 800.0, sig, String.format(Locale.US, "Light: %.1f lux", lux));
        } else if (band == Band.SENSOR_PRESSURE && type == Sensor.TYPE_PRESSURE) {
            double hpa = event.values[0];
            int sig = clamp((int)Math.round(Math.abs(hpa - 1013.25) * 2.5), 0, 100);
            setTone(260 + (hpa - 950.0) * 5.0, 0.07, sig, String.format(Locale.US, "Pressure: %.2f hPa", hpa));
        } else if (band == Band.SENSOR_THERMAL_AMBIENT && type == Sensor.TYPE_AMBIENT_TEMPERATURE) {
            applyTemperatureTone(event.values[0], "ambient temperature");
        } else if (band == Band.SENSOR_HEART_RATE && type == Sensor.TYPE_HEART_RATE) {
            double bpm = event.values.length > 0 ? event.values[0] : 0.0;
            int sig = clamp((int)Math.round(Math.max(0.0, Math.min(220.0, bpm)) / 2.2), 0, 100);
            setTone(110 + bpm * 3.0, 0.06 + sig / 900.0, sig, String.format(Locale.US, "Heart rate sensor: %.1f bpm", bpm));
        } else if (band == Band.SENSOR_HEART_BEAT && type == Sensor.TYPE_HEART_BEAT) {
            double confidence = event.values.length > 0 ? event.values[0] : 0.0;
            int sig = clamp((int)Math.round(confidence * 100.0), 0, 100);
            setTone(880 + sig * 8, 0.08 + sig / 1000.0, sig, String.format(Locale.US, "Heart-beat event confidence: %.2f", confidence));
        }
    }

    private void computeFallbackOrientation() {
        if (lastAccel == null || lastMag == null) return;
        float[] rm = new float[9];
        float[] inc = new float[9];
        float[] ori = new float[3];
        if (SensorManager.getRotationMatrix(rm, inc, lastAccel, lastMag)) {
            SensorManager.getOrientation(rm, ori);
            applyOrientationTone(ori[0], ori[1], ori[2]);
        }
    }

    private void applyOrientationTone(double azRad, double pitchRad, double rollRad) {
        double heading = (Math.toDegrees(azRad) + 360.0) % 360.0;
        double pitch = Math.toDegrees(pitchRad);
        double roll = Math.toDegrees(rollRad);
        int sig = clamp((int)Math.round((Math.abs(pitch) + Math.abs(roll)) / 1.8), 0, 100);
        setTone(180 + heading * 4.0, 0.06 + sig / 800.0, sig, String.format(Locale.US, "Orientation: heading %.1f°, pitch %.1f°, roll %.1f°", heading, pitch, roll));
    }

    private void applyTemperatureTone(double tempC, String label) {
        int sig = clamp((int)Math.round((tempC + 20.0) * 1.4), 0, 100);
        setTone(120 + (tempC + 20.0) * 18.0, 0.07, sig, String.format(Locale.US, "%s: %.1f °C", label, tempC));
    }

    @Override public void onAccuracyChanged(Sensor sensor, int accuracy) {}

    @Override public void onLocationChanged(Location location) {
        if (location == null) return;
        if (originLocation == null) originLocation = location;
        float distance = originLocation.distanceTo(location);
        float speed = location.hasSpeed() ? location.getSpeed() : 0.0f;
        int sig = clamp((int)Math.round(speed * 18.0 + Math.min(50.0, distance / 4.0)), 0, 100);
        setTone(110 + speed * 80.0 + Math.min(900.0, distance * 3.0), 0.05 + sig / 850.0, sig, String.format(Locale.US, "GPS/location: %.1f m from start, speed %.2f m/s, accuracy %.1f m", distance, speed, location.hasAccuracy() ? location.getAccuracy() : -1.0f));
    }
    @Override public void onProviderEnabled(String provider) {}
    @Override public void onProviderDisabled(String provider) {}
    @Override public void onStatusChanged(String provider, int status, Bundle extras) {}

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
            if (cb != null) cb.onStatus("Sensor sonification started: " + activeBand.label + ". Move/change the device or sensor input to modulate the tone.");
            while (running) {
                if (activeBand == Band.SENSOR_BATTERY_THERMAL) {
                    Double temp = readBatteryTemperatureCelsius();
                    if (temp != null) applyTemperatureTone(temp, "battery/device temperature");
                }
                double f = Math.max(35.0, Math.min(3600.0, toneHz));
                double a = Math.max(0.0, Math.min(0.35, amplitude));
                double inc = 2.0 * Math.PI * f / sr;
                for (int i = 0; i < frames; i++) {
                    out[i] = (short)(Math.sin(phase) * a * 32767.0);
                    phase += inc;
                    if (phase > Math.PI * 2.0) phase -= Math.PI * 2.0;
                }
                if (audioTrack != null) audioTrack.write(out, 0, out.length);
                long now = System.currentTimeMillis();
                if (cb != null && now - lastReport > 1200) {
                    cb.onStatus(String.format(Locale.US, "Sensor sonification: %s — tone %.1f Hz, signal %d", lastStatus, f, lastSignal));
                    lastReport = now;
                }
            }
        } catch (Exception e) {
            if (cb != null) cb.onStatus("Sensor sonification stopped: " + e.getMessage());
        } finally {
            try { if (audioTrack != null) audioTrack.pause(); } catch (Exception ignored) {}
        }
    }

    private void runGeigerAudioMonitor(SourceStatusCallback cb) {
        final int sr = 44100;
        int min = Math.max(4096, AudioRecord.getMinBufferSize(sr, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT));
        short[] in = new short[min / 2];
        short[] click = makeClick(sr, 1200.0, 28);
        int clicks = 0;
        long windowStart = System.currentTimeMillis();
        long lastClick = 0;
        try {
            geigerRecorder = new AudioRecord(MediaRecorder.AudioSource.DEFAULT, sr, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, min * 2);
            int outMin = Math.max(4096, AudioTrack.getMinBufferSize(sr, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT));
            audioTrack = new AudioTrack(AudioManager.STREAM_MUSIC, sr, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT, outMin * 2, AudioTrack.MODE_STREAM);
            audioTrack.play();
            geigerRecorder.startRecording();
            if (cb != null) cb.onStatus("Geiger audio click detector started. Place an external Geiger counter/click source near the microphone. This is acoustic detection, not a radiation sensor.");
            while (running) {
                int n = geigerRecorder.read(in, 0, in.length);
                if (n <= 0) continue;
                int peak = 0;
                for (int i = 0; i < n; i++) peak = Math.max(peak, Math.abs((int)in[i]));
                long now = System.currentTimeMillis();
                if (peak > 11500 && now - lastClick > 65) {
                    clicks++;
                    lastClick = now;
                    if (audioTrack != null) audioTrack.write(click, 0, click.length);
                }
                if (now - windowStart >= 5000) {
                    double seconds = (now - windowStart) / 1000.0;
                    double cpm = clicks * 60.0 / Math.max(1.0, seconds);
                    int sig = clamp((int)Math.round(cpm / 3.0), 0, 100);
                    lastSignal = sig;
                    lastStatus = String.format(Locale.US, "Geiger audio: %.1f CPM estimate, peak %d", cpm, peak);
                    if (cb != null) cb.onStatus(lastStatus + " — acoustic estimate only");
                    clicks = 0;
                    windowStart = now;
                }
            }
        } catch (SecurityException se) {
            if (cb != null) cb.onStatus("Microphone permission missing for Geiger audio mode.");
        } catch (Exception e) {
            if (cb != null) cb.onStatus("Geiger audio detector stopped: " + e.getMessage());
        }
    }

    private short[] makeClick(int sr, double hz, int ms) {
        int n = Math.max(64, sr * ms / 1000);
        short[] out = new short[n];
        for (int i = 0; i < n; i++) {
            double env = 1.0 - (i / (double)n);
            out[i] = (short)(Math.sin(2.0 * Math.PI * hz * i / sr) * env * 0.22 * 32767.0);
        }
        return out;
    }

    private Double readBatteryTemperatureCelsius() {
        try {
            Intent i = context.registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
            if (i == null) return null;
            int tenths = i.getIntExtra("temperature", Integer.MIN_VALUE);
            if (tenths == Integer.MIN_VALUE) return null;
            return tenths / 10.0;
        } catch (Exception e) { return null; }
    }

    private void setTone(double hz, double amp, int signal, String status) {
        toneHz = hz;
        amplitude = amp;
        lastSignal = clamp(signal, 0, 100);
        lastStatus = status == null ? "sensor update" : status;
    }

    private int clamp(int v, int lo, int hi) { return Math.max(lo, Math.min(hi, v)); }
}
