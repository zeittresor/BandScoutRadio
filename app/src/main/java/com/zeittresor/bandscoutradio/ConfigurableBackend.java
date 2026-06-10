package com.zeittresor.bandscoutradio;

public interface ConfigurableBackend {
    void configure(String host, int port, String aux, SdrMode mode);
}
