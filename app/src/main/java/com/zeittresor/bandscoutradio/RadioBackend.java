package com.zeittresor.bandscoutradio;

import java.util.List;

public interface RadioBackend {
    String name();
    BackendStatus probe();
    boolean tune(Band band, int frequencyKhz, AntennaMode antenna) throws Exception;
    int readSignal() throws Exception;
    List<Station> scan(Band band, AntennaMode antenna, int threshold, ScanCallback callback) throws Exception;
    void stop();

    interface ScanCallback {
        void onProgress(int frequencyKhz, int signal, String note);
        boolean isCancelled();
    }
}
