package com.zeittresor.bandscoutradio;

import java.io.BufferedReader;
import java.io.File;
import java.io.InputStreamReader;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public class NativeDvbBackend implements RadioBackend, DvbAvCapable {
    private boolean nativeLoaded = false;
    private String currentFrontend = null;
    private String currentDvr = null;

    public NativeDvbBackend() {
        try {
            System.loadLibrary("bandscoutnative");
            nativeLoaded = true;
        } catch (Throwable ignored) {
            nativeLoaded = false;
        }
    }

    @Override public String name() { return "Linux DVB digital-TV A/V backend"; }
    @Override public String toString() { return name(); }

    @Override public BackendStatus probe() {
        if (!nativeLoaded) return new BackendStatus(false, "Native library not loaded. Build probably lacks NDK/CMake output.");
        String[] frontends = listDvbFrontendsNative();
        String[] nodes = listDvbNodesNative();
        if (frontends == null || frontends.length == 0) {
            String extra = (nodes != null && nodes.length > 0) ? " DVB directory exists but no frontend node was found." : " No /dev/dvb/adapter*/frontend* nodes were found.";
            return new BackendStatus(false, extra + " Stock phones usually do not expose internal DVB hardware to apps.");
        }
        currentFrontend = frontends[0];
        currentDvr = chooseDvrForFrontend(currentFrontend);
        String rootNote = canSu() ? " Root appears available; /dev/dvb permissions may be fixable." : " No root detected.";
        String avNote = currentDvr == null ? " No /dev/dvb/.../dvr* transport-stream node found." : " Transport-stream candidate: " + currentDvr + ".";
        return new BackendStatus(true, "Found DVB frontend " + currentFrontend + ". " + describeNodes(nodes) + avNote + rootNote + " Audio/video requires TS bytes plus Android codec support.");
    }

    private String describeNodes(String[] nodes) {
        if (nodes == null || nodes.length == 0) return "No companion DVB nodes listed.";
        int n = Math.min(nodes.length, 8);
        StringBuilder sb = new StringBuilder("DVB nodes: ");
        for (int i = 0; i < n; i++) {
            if (i > 0) sb.append(", ");
            sb.append(nodes[i]);
        }
        if (nodes.length > n) sb.append(" ...");
        sb.append('.');
        return sb.toString();
    }

    public boolean tryRelaxPermissionsWithRoot() {
        if (!canSu()) return false;
        try {
            Process p = new ProcessBuilder("su", "-c", "chmod 666 /dev/dvb/adapter*/* 2>/dev/null || true").redirectErrorStream(true).start();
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
        ensureFrontend();
        if (!band.isDigitalTvAudio()) {
            throw new UnsupportedOperationException("Linux DVB backend is for digital-TV bands such as DVB-T/T2, ISDB-T or ATSC. Use V4L2/Radio backend for FM/AM.");
        }
        int rc = tuneDvbNative(currentFrontend, band.name(), frequencyKhz);
        if (rc != 0) throw new Exception(errorStringNative(rc));
        currentDvr = chooseDvrForFrontend(currentFrontend);
        return true;
    }

    @Override public int readSignal() throws Exception {
        ensureFrontend();
        int v = signalDvbNative(currentFrontend);
        if (v < 0) throw new Exception(errorStringNative(v));
        return v;
    }

    @Override public List<Station> scan(Band band, AntennaMode antenna, int threshold, ScanCallback callback) throws Exception {
        ensureFrontend();
        if (!band.isDigitalTvAudio()) {
            throw new UnsupportedOperationException("Select a DVB/ISDB/ATSC audio/video band for this backend.");
        }
        List<Station> result = new ArrayList<>();
        for (int khz = band.minKhz; khz <= band.maxKhz; khz += band.stepKhz) {
            if (callback != null && callback.isCancelled()) break;
            int rc = tuneDvbNative(currentFrontend, band.name(), khz);
            if (rc != 0) {
                if (callback != null) callback.onProgress(khz, 0, errorStringNative(rc));
                continue;
            }
            Thread.sleep(900);
            int sig = signalDvbNative(currentFrontend);
            if (sig < 0) sig = 0;
            int lock = lockDvbNative(currentFrontend);
            String note = lock == 1 ? "digital lock" : "no lock";
            String serviceHint = "";
            if (lock == 1) {
                currentDvr = chooseDvrForFrontend(currentFrontend);
                if (currentDvr != null) {
                    try {
                        prepareAvPipe();
                        DvbAvProbe p = DvbAvProbe.fromNativeReport(currentDvr, inspectDvbTransportStreamNative(currentDvr, 900, 256 * 1024));
                        if (p.hasAudio || p.hasVideo) serviceHint = p.hasAudio && p.hasVideo ? " A/V" : (p.hasAudio ? " audio" : " video");
                        note += p.hasTransportStream ? " TS" + serviceHint : " no TS";
                    } catch (Exception ignored) {
                        note += " TS probe failed";
                    }
                }
            }
            if (callback != null) callback.onProgress(khz, sig, note);
            if (lock == 1 || sig >= threshold) {
                String name = String.format(Locale.US, "%s%s candidate %s", band.label, serviceHint, band.format(khz));
                result.add(new Station(name, band, khz, antenna, sig, lock == 1));
            }
        }
        currentDvr = chooseDvrForFrontend(currentFrontend);
        return result;
    }

    @Override public BackendStatus probeAvPipe() {
        if (!nativeLoaded) return new BackendStatus(false, "Native library not loaded.");
        try {
            ensureFrontend();
            currentDvr = chooseDvrForFrontend(currentFrontend);
            if (currentDvr == null) return new BackendStatus(false, "No /dev/dvb/.../dvr* node found. A frontend alone can tune, but playback needs a TS/DVR pipe or vendor playback pipe.");
            BackendStatus prep = prepareAvPipe();
            String prepNote = prep.usable ? " DVR feed prepared." : " DVR feed preparation failed/unsupported: " + prep.message;
            return new BackendStatus(true, "Found transport-stream node " + currentDvr + ". Use 'Probe TS' after a DVB lock to see whether readable TS packets, PAT/PMT and audio/video PIDs are present." + prepNote);
        } catch (Exception e) {
            return new BackendStatus(false, e.getMessage());
        }
    }

    @Override public BackendStatus prepareAvPipe() {
        if (!nativeLoaded) return new BackendStatus(false, "Native library not loaded.");
        try {
            ensureFrontend();
            int rc = prepareDvbDvrFeedNative(currentFrontend);
            if (rc != 0) return new BackendStatus(false, errorStringNative(rc));
            currentDvr = chooseDvrForFrontend(currentFrontend);
            return new BackendStatus(true, "DVB demux/DVR feed prepared for " + currentFrontend + ".");
        } catch (Exception e) {
            return new BackendStatus(false, e.getMessage());
        }
    }

    @Override public DvbAvProbe inspectAvPipe(int timeoutMs) throws Exception {
        if (!nativeLoaded) throw new Exception("Native library not available.");
        ensureFrontend();
        currentDvr = chooseDvrForFrontend(currentFrontend);
        if (currentDvr == null) throw new Exception("No /dev/dvb/.../dvr* transport-stream node found.");
        prepareAvPipe();
        String report = inspectDvbTransportStreamNative(currentDvr, timeoutMs <= 0 ? 1800 : timeoutMs, 512 * 1024);
        return DvbAvProbe.fromNativeReport(currentDvr, report);
    }

    @Override public String captureTransportStreamSample(File outputFile, int durationMs, int maxBytes) throws Exception {
        if (!nativeLoaded) throw new Exception("Native library not available.");
        ensureFrontend();
        currentDvr = chooseDvrForFrontend(currentFrontend);
        if (currentDvr == null) throw new Exception("No /dev/dvb/.../dvr* transport-stream node found.");
        if (outputFile == null) throw new Exception("No output file supplied.");
        prepareAvPipe();
        int rc = captureDvbTransportStreamNative(currentDvr, outputFile.getAbsolutePath(), durationMs <= 0 ? 6000 : durationMs, maxBytes <= 0 ? 32 * 1024 * 1024 : maxBytes);
        if (rc < 0) throw new Exception(errorStringNative(rc));
        return "Captured " + rc + " bytes from " + currentDvr + " to " + outputFile.getAbsolutePath();
    }

    @Override public String preferredTransportStreamPath() {
        if (currentDvr == null && currentFrontend != null) currentDvr = chooseDvrForFrontend(currentFrontend);
        return currentDvr == null ? "" : currentDvr;
    }

    @Override public void stopAvPipe() {
        if (nativeLoaded) stopDvbDvrFeedNative();
    }

    private String chooseDvrForFrontend(String frontend) {
        if (frontend != null) {
            String candidate = frontend.replaceAll("frontend[0-9]+$", "dvr0");
            if (new File(candidate).exists()) return candidate;
        }
        String[] dvr = listDvbDvrNodesNative();
        if (dvr != null && dvr.length > 0) return dvr[0];
        return null;
    }

    private void ensureFrontend() throws Exception {
        if (!nativeLoaded) throw new Exception("Native library not available.");
        if (currentFrontend == null) {
            String[] devices = listDvbFrontendsNative();
            if (devices == null || devices.length == 0) throw new Exception("No Linux DVB frontend found under /dev/dvb/adapter*/frontend*.");
            currentFrontend = devices[0];
        }
        if (!new File(currentFrontend).exists()) throw new Exception("DVB frontend vanished: " + currentFrontend);
    }

    @Override public void stop() { stopAvPipe(); }

    private static native String[] listDvbFrontendsNative();
    private static native String[] listDvbNodesNative();
    private static native String[] listDvbDvrNodesNative();
    private static native int tuneDvbNative(String frontend, String bandName, int frequencyKhz);
    private static native int signalDvbNative(String frontend);
    private static native int lockDvbNative(String frontend);
    private static native int prepareDvbDvrFeedNative(String frontend);
    private static native void stopDvbDvrFeedNative();
    private static native String inspectDvbTransportStreamNative(String dvr, int timeoutMs, int maxBytes);
    private static native int captureDvbTransportStreamNative(String dvr, String outPath, int durationMs, int maxBytes);
    private static native String errorStringNative(int code);
}
