package com.zeittresor.bandscoutradio;

public class DvbAvProbe {
    public final boolean usable;
    public final boolean hasTransportStream;
    public final boolean hasAudio;
    public final boolean hasVideo;
    public final String path;
    public final String report;

    public DvbAvProbe(boolean usable, boolean hasTransportStream, boolean hasAudio, boolean hasVideo, String path, String report) {
        this.usable = usable;
        this.hasTransportStream = hasTransportStream;
        this.hasAudio = hasAudio;
        this.hasVideo = hasVideo;
        this.path = path == null ? "" : path;
        this.report = report == null ? "" : report;
    }

    public static DvbAvProbe fromNativeReport(String path, String report) {
        String r = report == null ? "" : report;
        boolean ts = r.contains("TS_SYNC=1");
        boolean audio = r.contains("AUDIO=1");
        boolean video = r.contains("VIDEO=1");
        boolean ok = ts && (audio || video || r.contains("PAT=1") || r.contains("PMT=1"));
        return new DvbAvProbe(ok, ts, audio, video, path, r);
    }

    public String display() {
        StringBuilder sb = new StringBuilder();
        sb.append(usable ? "A/V pipe usable candidate" : "A/V pipe not usable yet");
        if (!path.isEmpty()) sb.append("\nPath: ").append(path);
        sb.append("\nTS: ").append(hasTransportStream ? "yes" : "no");
        sb.append("  Audio: ").append(hasAudio ? "yes" : "unknown/no");
        sb.append("  Video: ").append(hasVideo ? "yes" : "unknown/no");
        if (!report.isEmpty()) sb.append("\n").append(report);
        return sb.toString();
    }
}
