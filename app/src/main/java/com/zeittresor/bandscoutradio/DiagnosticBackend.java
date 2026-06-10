package com.zeittresor.bandscoutradio;

import android.content.Context;
import android.hardware.usb.UsbDevice;
import android.hardware.usb.UsbManager;

import java.io.File;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;

public class DiagnosticBackend implements RadioBackend {
    private final Context context;

    public DiagnosticBackend(Context context) { this.context = context.getApplicationContext(); }
    @Override public String name() { return "Diagnostics only"; }

    @Override public String toString() { return name(); }

    @Override public BackendStatus probe() {
        StringBuilder sb = new StringBuilder();
        int radioCount = appendDevMatches(new File("/dev"), "radio", sb);
        if (radioCount == 0) sb.append("No /dev/radio* nodes. ");

        File dvb = new File("/dev/dvb");
        if (dvb.exists()) {
            List<String> nodes = new ArrayList<>();
            collectFiles(dvb, nodes, 16);
            sb.append("/dev/dvb exists; nodes visible: ").append(nodes.size()).append(". ");
            for (int i = 0; i < Math.min(6, nodes.size()); i++) sb.append(nodes.get(i)).append(' ');
        } else {
            sb.append("No /dev/dvb tree. ");
        }

        UsbManager um = (UsbManager) context.getSystemService(Context.USB_SERVICE);
        if (um != null) {
            HashMap<String, UsbDevice> devices = um.getDeviceList();
            sb.append("USB devices visible: ").append(devices.size()).append(". ");
            for (UsbDevice d : devices.values()) {
                sb.append(String.format(Locale.US, "%s vid=%04x pid=%04x", d.getDeviceName(), d.getVendorId(), d.getProductId()));
                if (looksLikeTvTuner(d)) sb.append(" likely-DVB/SDR-tuner");
                sb.append("; ");
            }
        }
        return new BackendStatus(true, sb.toString());
    }

    private int appendDevMatches(File dir, String prefix, StringBuilder sb) {
        File[] files = dir.listFiles();
        int count = 0;
        if (files != null) {
            for (File f : files) {
                if (f.getName().startsWith(prefix)) {
                    count++;
                    sb.append(f.getAbsolutePath()).append(' ');
                }
            }
        }
        return count;
    }

    private void collectFiles(File dir, List<String> out, int limit) {
        if (out.size() >= limit) return;
        File[] files = dir.listFiles();
        if (files == null) return;
        for (File f : files) {
            if (out.size() >= limit) return;
            if (f.isDirectory()) collectFiles(f, out, limit);
            else out.add(f.getAbsolutePath());
        }
    }

    private boolean looksLikeTvTuner(UsbDevice d) {
        int vid = d.getVendorId();
        int pid = d.getProductId();
        if (vid == 0x0bda && (pid == 0x2832 || pid == 0x2838 || pid == 0x2831)) return true; // Realtek RTL2832U family
        if (vid == 0x15a4) return true; // Afatech/IT913x family often used in DVB sticks
        if (vid == 0x1f4d) return true; // G-Tek / MyGica class devices
        if (vid == 0x2040) return true; // Hauppauge class devices
        if (vid == 0x07ca) return true; // AVerMedia class devices
        return false;
    }

    @Override public boolean tune(Band band, int frequencyKhz, AntennaMode antenna) throws Exception {
        throw new UnsupportedOperationException("Diagnostics backend does not tune hardware.");
    }

    @Override public int readSignal() throws Exception { return 0; }

    @Override public List<Station> scan(Band band, AntennaMode antenna, int threshold, ScanCallback callback) throws Exception {
        List<Station> empty = new ArrayList<>();
        for (int khz = band.minKhz; khz <= Math.min(band.maxKhz, band.minKhz + band.stepKhz * 10); khz += band.stepKhz) {
            if (callback != null) callback.onProgress(khz, 0, "diagnostic scan only");
        }
        return empty;
    }

    @Override public void stop() {}
}
