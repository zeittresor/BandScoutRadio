package com.zeittresor.bandscoutradio;

import org.json.JSONException;
import org.json.JSONObject;

public class Station {
    public String name;
    public Band band;
    public int frequencyKhz;
    public AntennaMode antenna;
    public int signal;
    public boolean favorite;

    public Station(String name, Band band, int frequencyKhz, AntennaMode antenna, int signal, boolean favorite) {
        this.name = name;
        this.band = band;
        this.frequencyKhz = frequencyKhz;
        this.antenna = antenna;
        this.signal = signal;
        this.favorite = favorite;
    }

    public JSONObject toJson() throws JSONException {
        JSONObject o = new JSONObject();
        o.put("name", name);
        o.put("band", band.name());
        o.put("frequencyKhz", frequencyKhz);
        o.put("antenna", antenna.name());
        o.put("signal", signal);
        o.put("favorite", favorite);
        return o;
    }

    public static Station fromJson(JSONObject o) throws JSONException {
        return new Station(
                o.optString("name", "Station"),
                Band.valueOf(o.optString("band", Band.FM_EU.name())),
                o.getInt("frequencyKhz"),
                AntennaMode.valueOf(o.optString("antenna", AntennaMode.AUTO.name())),
                o.optInt("signal", 0),
                o.optBoolean("favorite", false)
        );
    }

    public String display() {
        return (favorite ? "★ " : "") + name + " — " + band.format(frequencyKhz) + "  [" + antenna.label + "]  signal " + signal;
    }
}
