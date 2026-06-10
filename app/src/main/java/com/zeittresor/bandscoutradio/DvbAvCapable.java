package com.zeittresor.bandscoutradio;

import java.io.File;

public interface DvbAvCapable {
    BackendStatus probeAvPipe();
    BackendStatus prepareAvPipe();
    DvbAvProbe inspectAvPipe(int timeoutMs) throws Exception;
    String captureTransportStreamSample(File outputFile, int durationMs, int maxBytes) throws Exception;
    String preferredTransportStreamPath();
    void stopAvPipe();
}
