package com.zeittresor.bandscoutradio;

import java.io.BufferedReader;
import java.io.File;
import java.io.InputStreamReader;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public class NativeV4L2Backend implements RadioBackend {
    private boolean nativeLoaded = false;
    private String currentDevice = null;

    public NativeV4L2Backend() {
        try {
            System.loadLibrary("bandscoutnative");
            nativeLoaded = true;
        } catch (Throwable ignored) {
            nativeLoaded = false;
        }
    }

    @Override public String name() { return "Linux V4L2 radio backend"; }

    @Override public String toString() { return name(); }

    @Override public BackendStatus probe() {
        if (!nativeLoaded) return new BackendStatus(false, "Native library not loaded. Build probably lacks NDK/CMake output.");
        String[] devices = listRadioDevicesNative();
        if (devices == null || devices.length == 0) {
            return new BackendStatus(false, "No /dev/radio* device found. Most phones do not expose FM tuners as V4L2 nodes.");
        }
        currentDevice = devices[0];
        String rootNote = canSu() ? " Root appears available; device-node permissions may be fixable." : " No root detected.";
        return new BackendStatus(true, "Found radio device " + currentDevice + "." + rootNote);
    }

    public String[] listDevices() {
        if (!nativeLoaded) return new String[0];
        String[] d = listRadioDevicesNative();
        return d == null ? new String[0] : d;
    }

    public boolean tryRelaxPermissionsWithRoot() {
        if (!canSu()) return false;
        try {
            Process p = new ProcessBuilder("su", "-c", "chmod 666 /dev/radio* /dev/v4l/* 2>/dev/null || true").redirectErrorStream(true).start();
            p.waitFor();
            return true;
        } catch (Exception e) { return false; }
    }

    private boolean canSu() {
        try {
            Process p = new ProcessBuilder("su", "-c", "id").redirectErrorStream(true).start();
            BufferedReader br = new BufferedReader(new InputStreamReader(p.getInputStream()));
            String out = br.readLine();
            p.waitFor();
            return out != null && out.contains("uid=0");
        } catch (Exception e) { return false; }
    }

    @Override public boolean tune(Band band, int frequencyKhz, AntennaMode antenna) throws Exception {
        ensureDevice();
        int rc = tuneNative(currentDevice, frequencyKhz);
        if (rc != 0) throw new Exception(errorStringNative(rc));
        return true;
    }

    @Override public int readSignal() throws Exception {
        ensureDevice();
        int v = signalNative(currentDevice);
        if (v < 0) throw new Exception(errorStringNative(v));
        return v;
    }

    @Override public List<Station> scan(Band band, AntennaMode antenna, int threshold, ScanCallback callback) throws Exception {
        ensureDevice();
        List<Station> result = new ArrayList<>();
        for (int khz = band.minKhz; khz <= band.maxKhz; khz += band.stepKhz) {
            if (callback != null && callback.isCancelled()) break;
            int rc = tuneNative(currentDevice, khz);
            if (rc != 0) {
                if (callback != null) callback.onProgress(khz, 0, errorStringNative(rc));
                continue;
            }
            Thread.sleep(khz >= 30000 ? 120 : 180);
            int sig = signalNative(currentDevice);
            if (sig < 0) sig = 0;
            if (callback != null) callback.onProgress(khz, sig, "scan");
            if (sig >= threshold) {
                String name = String.format(Locale.US, "%s %s", band.label, band.format(khz));
                result.add(new Station(name, band, khz, antenna, sig, false));
            }
        }
        return result;
    }

    private void ensureDevice() throws Exception {
        if (!nativeLoaded) throw new Exception("Native library not available.");
        if (currentDevice == null) {
            String[] devices = listRadioDevicesNative();
            if (devices == null || devices.length == 0) throw new Exception("No V4L2 radio device found.");
            currentDevice = devices[0];
        }
        if (!new File(currentDevice).exists()) throw new Exception("Device vanished: " + currentDevice);
    }

    @Override public void stop() {}

    private static native String[] listRadioDevicesNative();
    private static native int tuneNative(String device, int frequencyKhz);
    private static native int signalNative(String device);
    private static native String errorStringNative(int code);
}
