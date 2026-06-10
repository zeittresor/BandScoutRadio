package com.zeittresor.bandscoutradio;

import java.util.Locale;

public enum Band {
    FM_EU("FM / UKW Europe", 87500, 108000, 100, "MHz", BandKind.ANALOG_RADIO),
    FM_US("FM / US", 87900, 107900, 200, "MHz", BandKind.ANALOG_RADIO),
    FM_JP("FM / Japan", 76000, 95000, 100, "MHz", BandKind.ANALOG_RADIO),
    MW_AM("AM / MW", 522, 1710, 9, "kHz", BandKind.ANALOG_RADIO),
    LW_AM("AM / LW", 153, 279, 9, "kHz", BandKind.ANALOG_RADIO),
    SW_49M("SW 49 m", 5900, 6200, 5, "kHz", BandKind.ANALOG_RADIO),
    SW_31M("SW 31 m", 9400, 9900, 5, "kHz", BandKind.ANALOG_RADIO),
    AIR_VHF("Airband VHF AM", 118000, 137000, 25, "MHz", BandKind.ANALOG_SDR),
    CB_EU_DE("CB 11 m EU/DE", 26565, 27405, 10, "MHz", BandKind.ANALOG_SDR),
    CB_40_INTL("CB 11 m 40ch", 26965, 27405, 10, "MHz", BandKind.ANALOG_SDR),
    PMR446("PMR446 FM", 446006, 446194, 13, "MHz", BandKind.ANALOG_SDR),
    LPD433("LPD433 FM", 433075, 433775, 25, "MHz", BandKind.ANALOG_SDR),
    FREENET_149("FreeNet 149 MHz FM", 149025, 149113, 13, "MHz", BandKind.ANALOG_SDR),
    MARINE_VHF("Marine VHF FM", 156000, 162025, 25, "MHz", BandKind.ANALOG_SDR),
    NOAA_WEATHER("NOAA weather radio", 162400, 162550, 25, "MHz", BandKind.ANALOG_SDR),
    HAM_2M("2 m amateur FM/APRS", 144000, 146000, 13, "MHz", BandKind.ANALOG_SDR),
    HAM_70CM("70 cm amateur FM/NPR", 430000, 440000, 25, "MHz", BandKind.ANALOG_SDR),
    APRS_EU("APRS Europe 144.800", 144800, 144800, 1, "MHz", BandKind.PACKET_DATA),
    APRS_NA("APRS North America 144.390", 144390, 144390, 1, "MHz", BandKind.PACKET_DATA),
    LORA_EU433("LoRa EU433", 433000, 434000, 125, "MHz", BandKind.PACKET_DATA),
    LORA_EU868("LoRa / Meshtastic EU868", 869400, 869650, 125, "MHz", BandKind.PACKET_DATA),
    LORA_US915("LoRa / Meshtastic US915", 902000, 928000, 250, "MHz", BandKind.PACKET_DATA),
    LORA_24("LoRa 2.4 GHz", 2400000, 2483500, 1000, "MHz", BandKind.PACKET_DATA),
    NPR_70CM("NPR New Packet Radio 70 cm", 430000, 440000, 100, "MHz", BandKind.PACKET_DATA),
    SDR_GENERIC_VHF_UHF("Generic SDR VHF/UHF", 24000, 1766000, 100, "MHz", BandKind.ANALOG_SDR),
    DVB_T2_UHF_DE("DVB-T2 UHF Germany A/V", 470000, 694000, 8000, "MHz", BandKind.DIGITAL_TV_AUDIO),
    DVB_T_UHF_EU("DVB-T/T2 UHF Europe legacy A/V", 470000, 862000, 8000, "MHz", BandKind.DIGITAL_TV_AUDIO),
    DVB_T_VHF_EU("DVB-T/T2 VHF Band III A/V", 174000, 230000, 7000, "MHz", BandKind.DIGITAL_TV_AUDIO),
    DVB_C_EU("DVB-C/C2 cable A/V", 114000, 858000, 8000, "MHz", BandKind.DIGITAL_TV_AUDIO),
    DVB_S_IF("DVB-S/S2 tuner IF A/V", 950000, 2150000, 1000, "MHz", BandKind.DIGITAL_TV_AUDIO),
    ISDB_T_UHF("ISDB-T UHF A/V", 470000, 770000, 6000, "MHz", BandKind.DIGITAL_TV_AUDIO),
    ATSC_UHF("ATSC UHF A/V", 470000, 806000, 6000, "MHz", BandKind.DIGITAL_TV_AUDIO),
    ACOUSTIC_MIC("Acoustic microphone / waterproof-phone audio", 1, 1, 1, "Hz", BandKind.ACOUSTIC),
    SENSOR_ORIENTATION("Sensor: compass/orientation tone", 1, 1, 1, "sensor", BandKind.SENSOR),
    SENSOR_MOTION_SHOCK("Sensor: motion/shock hum", 1, 1, 1, "sensor", BandKind.SENSOR),
    SENSOR_GYRO("Sensor: gyroscope tone", 1, 1, 1, "sensor", BandKind.SENSOR),
    SENSOR_PROXIMITY_TOF("Sensor: proximity/ToF tone", 1, 1, 1, "sensor", BandKind.SENSOR),
    SENSOR_LIGHT("Sensor: light/lux tone", 1, 1, 1, "sensor", BandKind.SENSOR),
    SENSOR_PRESSURE("Sensor: pressure/barometer tone", 1, 1, 1, "sensor", BandKind.SENSOR),
    SENSOR_GPS_MOTION("Sensor: GPS position/speed tone", 1, 1, 1, "sensor", BandKind.SENSOR),
    SENSOR_THERMAL_AMBIENT("Sensor: ambient temperature tone", 1, 1, 1, "sensor", BandKind.SENSOR),
    SENSOR_BATTERY_THERMAL("Sensor: battery/device temperature tone", 1, 1, 1, "sensor", BandKind.SENSOR),
    SENSOR_HEART_RATE("Sensor: Android heart-rate tone", 1, 1, 1, "sensor", BandKind.SENSOR),
    SENSOR_HEART_BEAT("Sensor: Android heart-beat click", 1, 1, 1, "sensor", BandKind.SENSOR),
    SENSOR_CAMERA_PPG("Camera/flash PPG pulse tone", 1, 1, 1, "camera", BandKind.SENSOR),
    SENSOR_GEIGER_AUDIO("Sensor: Geiger audio click detector", 1, 1, 1, "sensor", BandKind.SENSOR),
    SENSOR_FINGERPRINT_DIAG("Fingerprint/biometric capability diagnostic", 1, 1, 1, "biometric", BandKind.SENSOR);

    public enum BandKind { ANALOG_RADIO, ANALOG_SDR, DIGITAL_RADIO, DIGITAL_TV_AUDIO, PACKET_DATA, ACOUSTIC, SENSOR }

    public final String label;
    public final int minKhz;
    public final int maxKhz;
    public final int stepKhz;
    public final String displayUnit;
    public final BandKind kind;

    Band(String label, int minKhz, int maxKhz, int stepKhz, String displayUnit, BandKind kind) {
        this.label = label;
        this.minKhz = minKhz;
        this.maxKhz = maxKhz;
        this.stepKhz = Math.max(1, stepKhz);
        this.displayUnit = displayUnit;
        this.kind = kind;
    }

    public boolean isDigitalTvAudio() { return kind == BandKind.DIGITAL_TV_AUDIO; }
    public boolean isDigitalRadio() { return kind == BandKind.DIGITAL_RADIO; }
    public boolean isAnalogRadio() { return kind == BandKind.ANALOG_RADIO || kind == BandKind.ANALOG_SDR; }
    public boolean isPacketData() { return kind == BandKind.PACKET_DATA; }
    public boolean isAcoustic() { return kind == BandKind.ACOUSTIC; }
    public boolean isSensor() { return kind == BandKind.SENSOR; }
    public boolean prefersSdr() { return kind == BandKind.ANALOG_SDR || kind == BandKind.PACKET_DATA; }

    public String format(int khz) {
        if (kind == BandKind.ACOUSTIC) return "microphone";
        if (kind == BandKind.SENSOR) return "sensor";
        if (khz >= 30000) return String.format(Locale.US, "%.3f MHz", khz / 1000.0);
        return khz + " kHz";
    }

    @Override public String toString() { return label; }
}
