package com.zeittresor.bandscoutradio;

public interface SourcePlaybackBackend {
    boolean supportsSourcePlayback(Band band, SdrMode mode);
    void startSourcePlayback(Band band, int frequencyKhz, AntennaMode antenna, SdrMode mode, SourceStatusCallback callback) throws Exception;
    void stopSourcePlayback();

    interface SourceStatusCallback {
        void onStatus(String message);
    }
}
