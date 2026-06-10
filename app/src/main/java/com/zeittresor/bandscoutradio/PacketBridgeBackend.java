package com.zeittresor.bandscoutradio;

import android.content.Context;
import android.content.pm.PackageManager;
import android.hardware.usb.UsbDevice;
import android.hardware.usb.UsbManager;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;

public class PacketBridgeBackend implements RadioBackend, ConfigurableBackend, SourcePlaybackBackend {
    private final Context context;
    private String host = "127.0.0.1";
    private int port = 4403;
    private String aux = "";
    private SdrMode mode = SdrMode.PACKET_MONITOR;
    private volatile boolean monitoring = false;
    private Thread monitorThread;
    private Socket socket;

    public PacketBridgeBackend(Context context) {
        this.context = context.getApplicationContext();
    }

    @Override public String name() { return "Packet radio / LoRa / Meshtastic / NPR bridge"; }

    @Override public void configure(String host, int port, String aux, SdrMode mode) {
        if (host != null && !host.trim().isEmpty()) this.host = host.trim();
        if (port > 0 && port < 65536) this.port = port;
        this.aux = aux == null ? "" : aux.trim();
        this.mode = mode == null ? SdrMode.PACKET_MONITOR : mode;
    }

    @Override public BackendStatus probe() {
        StringBuilder sb = new StringBuilder();
        int usb = appendUsbCandidates(sb);
        boolean meshtasticInstalled = isPackageInstalled("com.geeksville.mesh");
        if (meshtasticInstalled) sb.append("Meshtastic Android app installed; ");
        boolean tcp = false;
        try {
            Socket s = new Socket();
            s.connect(new InetSocketAddress(host, port), 600);
            s.close();
            tcp = true;
            sb.append("TCP packet bridge reachable at ").append(host).append(':').append(port).append("; ");
        } catch (Exception e) {
            sb.append("No TCP packet bridge at ").append(host).append(':').append(port).append("; ");
        }
        if (usb > 0 || tcp || meshtasticInstalled) return new BackendStatus(true, sb.toString());
        return new BackendStatus(false, "No obvious packet-radio device/app/bridge found. Use a Meshtastic/LoRa/NPR/APRS device exposed through USB serial, companion app, or a local TCP bridge and enter host/port.");
    }

    @Override public boolean tune(Band band, int frequencyKhz, AntennaMode antenna) {
        return true;
    }

    @Override public int readSignal() {
        int n = 0;
        try { n += countUsbCandidates(); } catch (Exception ignored) {}
        try {
            Socket s = new Socket();
            s.connect(new InetSocketAddress(host, port), 500);
            s.close();
            n += 5;
        } catch (Exception ignored) {}
        return Math.min(100, n * 15);
    }

    @Override public List<Station> scan(Band band, AntennaMode antenna, int threshold, ScanCallback callback) {
        List<Station> out = new ArrayList<>();
        int signal = readSignal();
        if (callback != null) callback.onProgress(band.minKhz, signal, "packet bridge/device probe");
        if (signal >= threshold || band.isPacketData()) {
            out.add(new Station("Packet source " + band.label, band, band.minKhz, antenna, signal, false));
        }
        return out;
    }

    @Override public boolean supportsSourcePlayback(Band band, SdrMode mode) {
        return band != null && band.isPacketData();
    }

    @Override public void startSourcePlayback(Band band, int frequencyKhz, AntennaMode antenna, SdrMode mode, SourceStatusCallback callback) throws Exception {
        stopSourcePlayback();
        monitoring = true;
        monitorThread = new Thread(() -> runPacketMonitor(band, callback), "BandScout-packet-monitor");
        monitorThread.start();
    }

    @Override public void stopSourcePlayback() {
        monitoring = false;
        try { if (socket != null) socket.close(); } catch (Exception ignored) {}
        socket = null;
        Thread t = monitorThread;
        monitorThread = null;
        if (t != null) {
            try { t.join(500); } catch (Exception ignored) {}
        }
    }

    @Override public void stop() { stopSourcePlayback(); }

    private void runPacketMonitor(Band band, SourceStatusCallback cb) {
        try {
            socket = new Socket();
            socket.connect(new InetSocketAddress(host, port), 1800);
            socket.setSoTimeout(1200);
            BufferedInputStream in = new BufferedInputStream(socket.getInputStream());
            if (cb != null) cb.onStatus("Packet monitor connected to " + host + ":" + port + " for " + band.label + ". Showing ASCII when possible, otherwise hex preview.");
            byte[] buf = new byte[512];
            ByteArrayOutputStream line = new ByteArrayOutputStream();
            long last = System.currentTimeMillis();
            int bytes = 0;
            while (monitoring) {
                int n;
                try { n = in.read(buf); } catch (java.net.SocketTimeoutException e) { n = 0; }
                if (n < 0) break;
                if (n > 0) {
                    bytes += n;
                    for (int i = 0; i < n; i++) {
                        int b = buf[i] & 0xff;
                        if (b == '\n' || line.size() > 180) {
                            if (cb != null) cb.onStatus("Packet bridge: " + printableOrHex(line.toByteArray()));
                            line.reset();
                        } else if (b != '\r') {
                            line.write(b);
                        }
                    }
                }
                long now = System.currentTimeMillis();
                if (cb != null && now - last > 2500) {
                    cb.onStatus(String.format(Locale.US, "Packet monitor alive: %d bytes in last window from %s:%d", bytes, host, port));
                    bytes = 0;
                    last = now;
                }
            }
        } catch (Exception e) {
            if (cb != null) cb.onStatus("Packet monitor stopped: " + e.getMessage() + ". For USB serial Meshtastic/NPR, run a serial-to-TCP bridge or add a vendor serial driver backend.");
        } finally {
            try { if (socket != null) socket.close(); } catch (Exception ignored) {}
            socket = null;
        }
    }

    private String printableOrHex(byte[] data) {
        if (data == null || data.length == 0) return "<empty>";
        int printable = 0;
        for (byte datum : data) {
            int b = datum & 0xff;
            if (b == 9 || (b >= 32 && b <= 126)) printable++;
        }
        if (printable >= data.length * 0.75) return new String(data).trim();
        StringBuilder sb = new StringBuilder();
        int max = Math.min(data.length, 72);
        for (int i = 0; i < max; i++) {
            if (i > 0) sb.append(' ');
            sb.append(String.format(Locale.US, "%02X", data[i] & 0xff));
        }
        if (data.length > max) sb.append(" ...");
        return sb.toString();
    }

    private boolean isPackageInstalled(String packageName) {
        try {
            PackageManager pm = context.getPackageManager();
            pm.getPackageInfo(packageName, 0);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    private int appendUsbCandidates(StringBuilder sb) {
        int count = 0;
        try {
            UsbManager usb = (UsbManager) context.getSystemService(Context.USB_SERVICE);
            if (usb == null) return 0;
            HashMap<String, UsbDevice> map = usb.getDeviceList();
            for (UsbDevice d : map.values()) {
                boolean candidate = looksLikeSerialOrRadio(d);
                if (candidate) count++;
                sb.append("USB ").append(String.format(Locale.US, "%04x:%04x", d.getVendorId(), d.getProductId()));
                if (candidate) sb.append(" packet/serial-candidate");
                sb.append("; ");
            }
        } catch (Exception e) {
            sb.append("USB probe failed: ").append(e.getMessage()).append("; ");
        }
        return count;
    }

    private int countUsbCandidates() {
        UsbManager usb = (UsbManager) context.getSystemService(Context.USB_SERVICE);
        if (usb == null) return 0;
        int count = 0;
        for (UsbDevice d : usb.getDeviceList().values()) if (looksLikeSerialOrRadio(d)) count++;
        return count;
    }

    private boolean looksLikeSerialOrRadio(UsbDevice d) {
        int vid = d.getVendorId();
        if (vid == 0x10c4) return true; // Silicon Labs CP210x, common ESP32/Meshtastic USB serial
        if (vid == 0x1a86) return true; // WCH CH340/CH9102 class
        if (vid == 0x0403) return true; // FTDI serial
        if (vid == 0x239a) return true; // Adafruit nRF/LoRa boards
        if (vid == 0x2e8a) return true; // Raspberry Pi RP2040 boards often used as USB serial bridges
        if (vid == 0x0483) return true; // STM32 CDC devices, possible NPR/modem bridge
        return false;
    }
}
