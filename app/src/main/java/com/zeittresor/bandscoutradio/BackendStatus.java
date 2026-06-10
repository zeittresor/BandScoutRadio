package com.zeittresor.bandscoutradio;

public class BackendStatus {
    public final boolean usable;
    public final String message;

    public BackendStatus(boolean usable, String message) {
        this.usable = usable;
        this.message = message;
    }
}
