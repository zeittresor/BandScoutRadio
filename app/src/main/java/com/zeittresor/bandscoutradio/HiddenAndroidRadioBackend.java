package com.zeittresor.bandscoutradio;

import android.content.Context;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

public class HiddenAndroidRadioBackend implements RadioBackend {
    private final Context context;
    private Object radioManager;

    public HiddenAndroidRadioBackend(Context context) { this.context = context.getApplicationContext(); }

    @Override public String name() { return "Android hidden Broadcast Radio API"; }

    @Override public String toString() { return name(); }

    @Override public BackendStatus probe() {
        try {
            Object svc = context.getSystemService("broadcastradio");
            if (svc == null) svc = context.getSystemService("radio");
            if (svc == null) {
                Class<?> rm = Class.forName("android.hardware.radio.RadioManager");
                Object maybe = context.getSystemService((Class) rm);
                svc = maybe;
            }
            radioManager = svc;
            if (radioManager == null) return new BackendStatus(false, "No broadcast-radio system service exposed to this app.");
            return new BackendStatus(false, "Radio service object found, but Android marks RadioManager/RadioTuner as hidden/SystemApi. Third-party apps normally cannot open a tuner without privileged/system permission.");
        } catch (Throwable t) {
            return new BackendStatus(false, "Hidden Android radio API unavailable: " + t.getClass().getSimpleName() + ": " + t.getMessage());
        }
    }

    @Override public boolean tune(Band band, int frequencyKhz, AntennaMode antenna) throws Exception {
        throw new UnsupportedOperationException("Android Broadcast Radio API is hidden/SystemApi on normal phones. Install as a privileged/system app or use the V4L2/root backend.");
    }

    @Override public int readSignal() throws Exception { throw new UnsupportedOperationException("Not available in unprivileged app."); }

    @Override public List<Station> scan(Band band, AntennaMode antenna, int threshold, ScanCallback callback) throws Exception {
        throw new UnsupportedOperationException("Not available in unprivileged app.");
    }

    @Override public void stop() {}
}
