package com.zeittresor.bandscoutradio;

import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Build;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

public class FingerprintBiometricDiagnosticBackend implements RadioBackend {
    private final Context context;
    private String last = "fingerprint diagnostic idle";

    public FingerprintBiometricDiagnosticBackend(Context context) {
        this.context = context.getApplicationContext();
    }

    @Override public String name() { return "Fingerprint/biometric diagnostic"; }
    @Override public String toString() { return name(); }

    @Override public BackendStatus probe() {
        StringBuilder sb = new StringBuilder();
        boolean hasFeature = context.getPackageManager().hasSystemFeature(PackageManager.FEATURE_FINGERPRINT);
        sb.append("FEATURE_FINGERPRINT: ").append(hasFeature ? "yes" : "no");
        sb.append(". Android API: ").append(Build.VERSION.SDK_INT);
        boolean anyUsable = hasFeature;
        if (Build.VERSION.SDK_INT >= 23) {
            try {
                Object fm = context.getSystemService(Context.FINGERPRINT_SERVICE);
                if (fm != null) {
                    Method hw = fm.getClass().getMethod("isHardwareDetected");
                    Method enrolled = fm.getClass().getMethod("hasEnrolledFingerprints");
                    Object hwRes = hw.invoke(fm);
                    Object enrRes = enrolled.invoke(fm);
                    sb.append(". FingerprintManager hardwareDetected=").append(hwRes);
                    sb.append(", enrolled=").append(enrRes);
                    anyUsable = anyUsable || Boolean.TRUE.equals(hwRes);
                } else {
                    sb.append(". FingerprintManager service: not returned.");
                }
            } catch (SecurityException se) {
                sb.append(". FingerprintManager exists but permission is missing: ").append(se.getMessage());
                anyUsable = true;
            } catch (Throwable t) {
                sb.append(". FingerprintManager reflection failed: ").append(t.getClass().getSimpleName()).append(": ").append(t.getMessage());
            }
        } else {
            sb.append(". Public Android fingerprint API starts at API 23; older raw/vendor sensors, if any, are non-standard and not safely generic.");
        }
        if (Build.VERSION.SDK_INT >= 28) {
            sb.append(". BiometricPrompt era: public access is authentication-only.");
        }
        sb.append(". Raw fingerprint images/PPG are not exposed through the normal Android SDK, so this backend is diagnostic only and does not fake heartbeat capture.");
        last = sb.toString();
        return new BackendStatus(anyUsable, last);
    }

    @Override public boolean tune(Band band, int frequencyKhz, AntennaMode antenna) throws Exception {
        ensureBand(band);
        probe();
        return true;
    }

    @Override public int readSignal() { return probe().usable ? 50 : 0; }

    @Override public List<Station> scan(Band band, AntennaMode antenna, int threshold, ScanCallback callback) throws Exception {
        ensureBand(band);
        BackendStatus p = probe();
        if (callback != null) callback.onProgress(1, p.usable ? 50 : 0, p.message);
        List<Station> out = new ArrayList<>();
        if (p.usable && 50 >= Math.max(0, threshold)) {
            out.add(new Station("Fingerprint/biometric diagnostic", band, 1, antenna, 50, false));
        }
        return out;
    }

    @Override public void stop() {}

    private void ensureBand(Band band) throws Exception {
        if (band != Band.SENSOR_FINGERPRINT_DIAG) {
            throw new Exception("Select Fingerprint/biometric capability diagnostic for this backend.");
        }
    }
}
