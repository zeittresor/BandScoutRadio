package com.zeittresor.bandscoutradio;

public enum AntennaMode {
    AUTO("Auto / backend decides"),
    HEADSET_35MM("3.5 mm headset cable"),
    USB_C("USB-C cable / accessory"),
    MICRO_USB("Micro-USB cable / accessory"),
    MINI_USB("Mini-USB cable / accessory"),
    INTERNAL("Internal / board antenna"),
    EXTERNAL_USB_TUNER("External USB radio tuner / SDR");

    public final String label;
    AntennaMode(String label) { this.label = label; }
    @Override public String toString() { return label; }
}
