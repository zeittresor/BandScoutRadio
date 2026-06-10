package com.zeittresor.bandscoutradio;

public enum SdrMode {
    AUTO("Auto by band"),
    WFM_MONO("Wide FM mono"),
    NBFM("Narrow FM"),
    AM("AM envelope"),
    RAW_IQ_LEVEL("Raw I/Q level only"),
    PACKET_MONITOR("Packet/device monitor"),
    ACOUSTIC_LEVEL("Acoustic level/spectrum monitor"),
    ACOUSTIC_MONITOR("Acoustic passthrough monitor"),
    SENSOR_TONE("Sensor sonification tone"),
    SENSOR_LEVEL("Sensor level/status only"),
    GEIGER_CLICK("Geiger audio click detector");

    public final String label;
    SdrMode(String label) { this.label = label; }
    @Override public String toString() { return label; }

    public static SdrMode effective(SdrMode requested, Band band) {
        if (requested != null && requested != AUTO) return requested;
        if (band == null) return RAW_IQ_LEVEL;
        if (band == Band.FM_EU || band == Band.FM_US || band == Band.FM_JP) return WFM_MONO;
        if (band == Band.AIR_VHF) return AM;
        if (band == Band.MW_AM || band == Band.LW_AM || band == Band.SW_31M || band == Band.SW_49M) return AM;
        if (band.isPacketData()) return PACKET_MONITOR;
        if (band.isAcoustic()) return ACOUSTIC_LEVEL;
        if (band.isSensor()) return band == Band.SENSOR_GEIGER_AUDIO ? GEIGER_CLICK : SENSOR_TONE;
        return NBFM;
    }
}
