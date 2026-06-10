package com.zeittresor.bandscoutradio;

import android.Manifest;
import android.app.Activity;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.graphics.Color;
import android.media.AudioManager;
import android.media.MediaPlayer;
import android.os.Build;
import android.os.Bundle;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.SurfaceView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;

import java.io.File;
import java.io.FileDescriptor;
import java.util.ArrayList;
import java.util.List;

public class MainActivity extends Activity {
    private static final int REQ_RECORD_AUDIO = 4207;
    private static final int REQ_LOCATION = 4208;
    private static final int REQ_CAMERA = 4209;
    private static final int REQ_BODY_SENSORS = 4210;
    private Spinner backendSpinner;
    private Spinner bandSpinner;
    private Spinner antennaSpinner;
    private EditText frequencyEdit;
    private EditText thresholdEdit;
    private CheckBox showDvbVideoCheck;
    private TextView statusText;
    private TextView progressText;
    private TextView avText;
    private SurfaceView videoSurface;
    private EditText bridgeHostEdit;
    private EditText bridgePortEdit;
    private EditText bridgeAuxEdit;
    private Spinner sdrModeSpinner;
    private ListView stationList;
    private ArrayAdapter<String> stationAdapter;
    private MediaPlayer mediaPlayer;
    private DvbLivePipePlayer livePipePlayer;

    private final List<RadioBackend> backends = new ArrayList<>();
    private final List<Station> stations = new ArrayList<>();
    private volatile boolean scanCancel = false;
    private volatile boolean sampleFallbackRunning = false;
    private RadioBackend currentBackend;

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        backends.add(new NativeV4L2Backend());
        backends.add(new NativeDvbBackend());
        backends.add(new RtlTcpSdrBackend());
        backends.add(new PacketBridgeBackend(this));
        backends.add(new MicrophoneAcousticBackend(this));
        backends.add(new SensorSonificationBackend(this));
        backends.add(new CameraPpgPulseBackend(this));
        backends.add(new FingerprintBiometricDiagnosticBackend(this));
        backends.add(new HiddenAndroidRadioBackend(this));
        backends.add(new DiagnosticBackend(this));
        currentBackend = backends.get(0);
        loadStations();
        buildUi();
        refreshStations();
        probeSelectedBackend();
    }

    private void buildUi() {
        boolean wide = isWideLayout();
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(12), dp(10), dp(12), dp(10));
        root.setBackgroundColor(Color.rgb(245, 247, 250));

        TextView title = new TextView(this);
        title.setText("BandScout Radio");
        title.setTextSize(wide ? 26 : 23);
        title.setTextColor(Color.rgb(20, 30, 45));
        title.setGravity(Gravity.CENTER_HORIZONTAL);
        title.setPadding(0, 0, 0, dp(6));
        root.addView(title, matchWrap());

        TextView subtitle = new TextView(this);
        subtitle.setText("Offline RF/acoustic/sensor source scanner/player for Android phones and tablets. It only enables real sources through exposed tuners, device nodes, USB accessories, local bridges, the microphone path or Android sensors.");
        subtitle.setTextColor(Color.DKGRAY);
        subtitle.setPadding(0, 0, 0, dp(8));
        root.addView(subtitle, matchWrap());

        LinearLayout body = new LinearLayout(this);
        body.setOrientation(wide ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
        root.addView(body, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1));

        ScrollView controlsScroll = new ScrollView(this);
        LinearLayout controls = new LinearLayout(this);
        controls.setOrientation(LinearLayout.VERTICAL);
        controls.setPadding(0, 0, wide ? dp(10) : 0, 0);

        LinearLayout results = new LinearLayout(this);
        results.setOrientation(LinearLayout.VERTICAL);
        results.setPadding(wide ? dp(10) : 0, 0, 0, 0);

        if (wide) {
            controlsScroll.addView(controls);
            body.addView(controlsScroll, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1.05f));
            body.addView(results, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 0.95f));
        } else {
            ScrollView allScroll = new ScrollView(this);
            LinearLayout stack = new LinearLayout(this);
            stack.setOrientation(LinearLayout.VERTICAL);
            stack.addView(controls, matchWrap());
            stack.addView(results, matchWrap());
            allScroll.addView(stack);
            body.addView(allScroll, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.MATCH_PARENT));
        }

        buildControls(controls);
        buildResults(results, wide);
        setContentView(root);
    }

    private void buildControls(LinearLayout panel) {
        backendSpinner = spinner(backends.toArray(new RadioBackend[0]));
        backendSpinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                stopPlayback();
                currentBackend = backends.get(position);
                applyBackendDefaultsIfEmpty();
                configureSelectedBackend();
                probeSelectedBackend();
            }
            @Override public void onNothingSelected(AdapterView<?> parent) {}
        });
        panel.addView(label("Backend"));
        panel.addView(backendSpinner, matchWrap());

        LinearLayout backendRow = row();
        Button probeButton = new Button(this);
        probeButton.setText("Probe");
        probeButton.setOnClickListener(v -> probeSelectedBackend());
        backendRow.addView(probeButton, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        Button rootFixButton = new Button(this);
        rootFixButton.setText("Try root chmod");
        rootFixButton.setOnClickListener(v -> tryRootFix());
        backendRow.addView(rootFixButton, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        panel.addView(backendRow, matchWrap());

        bandSpinner = spinner(Band.values());
        bandSpinner.setSelection(0);
        bandSpinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                if (frequencyEdit != null) {
                    Band b = selectedBand();
                    frequencyEdit.setText(String.valueOf((b.minKhz + b.maxKhz) / 2));
                }
            }
            @Override public void onNothingSelected(AdapterView<?> parent) {}
        });
        panel.addView(label("Band / region"));
        panel.addView(bandSpinner, matchWrap());

        antennaSpinner = spinner(AntennaMode.values());
        panel.addView(label("Antenna / input hint"));
        panel.addView(antennaSpinner, matchWrap());

        LinearLayout freqRow = row();
        frequencyEdit = new EditText(this);
        frequencyEdit.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        frequencyEdit.setSingleLine(true);
        frequencyEdit.setHint("kHz, e.g. 101700 FM or 482000 DVB-T2");
        frequencyEdit.setText("97700");
        freqRow.addView(frequencyEdit, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        Button tuneButton = new Button(this);
        tuneButton.setText("Tune / Lock");
        tuneButton.setOnClickListener(v -> tuneNow(false));
        freqRow.addView(tuneButton);
        panel.addView(label("Manual tuning"));
        panel.addView(freqRow, matchWrap());

        LinearLayout scanRow = row();
        thresholdEdit = new EditText(this);
        thresholdEdit.setInputType(InputType.TYPE_CLASS_NUMBER);
        thresholdEdit.setSingleLine(true);
        thresholdEdit.setText("18");
        thresholdEdit.setHint("Signal threshold");
        scanRow.addView(thresholdEdit, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        Button scanButton = new Button(this);
        scanButton.setText("Scan");
        scanButton.setOnClickListener(v -> startScan());
        scanRow.addView(scanButton);
        Button cancelButton = new Button(this);
        cancelButton.setText("Stop");
        cancelButton.setOnClickListener(v -> scanCancel = true);
        scanRow.addView(cancelButton);
        panel.addView(label("Station / multiplex scanner"));
        panel.addView(scanRow, matchWrap());

        showDvbVideoCheck = new CheckBox(this);
        showDvbVideoCheck.setText("Show DVB/ISDB/ATSC video when available");
        showDvbVideoCheck.setChecked(false);
        showDvbVideoCheck.setOnCheckedChangeListener((buttonView, isChecked) -> {
            if (videoSurface != null) videoSurface.setVisibility(isChecked ? View.VISIBLE : View.GONE);
            if (!isChecked && mediaPlayer != null) stopPlayback();
        });
        panel.addView(label("Digital-TV A/V source"));
        panel.addView(showDvbVideoCheck, matchWrap());

        LinearLayout avRow = row();
        Button avProbeButton = new Button(this);
        avProbeButton.setText("Probe TS");
        avProbeButton.setOnClickListener(v -> probeDvbTransportStream());
        avRow.addView(avProbeButton, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        Button avLiveButton = new Button(this);
        avLiveButton.setText("Play live A/V");
        avLiveButton.setOnClickListener(v -> startDvbLivePlayback());
        avRow.addView(avLiveButton, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        Button stopAvButton = new Button(this);
        stopAvButton.setText("Stop A/V");
        stopAvButton.setOnClickListener(v -> stopPlayback());
        avRow.addView(stopAvButton, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        panel.addView(avRow, matchWrap());

        panel.addView(label("External SDR / packet source"));
        LinearLayout bridgeRow1 = row();
        bridgeHostEdit = new EditText(this);
        bridgeHostEdit.setSingleLine(true);
        bridgeHostEdit.setHint("host, e.g. 127.0.0.1");
        bridgeHostEdit.setText("127.0.0.1");
        bridgeRow1.addView(bridgeHostEdit, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        bridgePortEdit = new EditText(this);
        bridgePortEdit.setInputType(InputType.TYPE_CLASS_NUMBER);
        bridgePortEdit.setSingleLine(true);
        bridgePortEdit.setHint("port");
        bridgePortEdit.setText("1234");
        bridgeRow1.addView(bridgePortEdit, new LinearLayout.LayoutParams(dp(100), LinearLayout.LayoutParams.WRAP_CONTENT));
        panel.addView(bridgeRow1, matchWrap());

        LinearLayout bridgeRow2 = row();
        sdrModeSpinner = spinner(SdrMode.values());
        bridgeRow2.addView(sdrModeSpinner, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        bridgeAuxEdit = new EditText(this);
        bridgeAuxEdit.setSingleLine(true);
        bridgeAuxEdit.setHint("optional device/service note");
        bridgeRow2.addView(bridgeAuxEdit, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        panel.addView(bridgeRow2, matchWrap());

        LinearLayout sourceRow = row();
        Button playSourceButton = new Button(this);
        playSourceButton.setText("Play/monitor source");
        playSourceButton.setOnClickListener(v -> startSourcePlayback());
        sourceRow.addView(playSourceButton, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        Button stopSourceButton = new Button(this);
        stopSourceButton.setText("Stop source");
        stopSourceButton.setOnClickListener(v -> stopSourcePlaybackOnly());
        sourceRow.addView(stopSourceButton, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        panel.addView(sourceRow, matchWrap());

        LinearLayout storageRow = row();
        Button saveManual = new Button(this);
        saveManual.setText("Save current");
        saveManual.setOnClickListener(v -> saveManualStation());
        storageRow.addView(saveManual, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        Button clearButton = new Button(this);
        clearButton.setText("Clear memory");
        clearButton.setOnClickListener(v -> { stations.clear(); saveStations(); refreshStations(); });
        storageRow.addView(clearButton, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        panel.addView(label("Program memory"));
        panel.addView(storageRow, matchWrap());
    }

    private void buildResults(LinearLayout panel, boolean wide) {
        statusText = new TextView(this);
        statusText.setTextColor(Color.rgb(30, 35, 40));
        statusText.setPadding(dp(6), dp(6), dp(6), dp(8));
        panel.addView(label("Status"));
        panel.addView(statusText, matchWrap());

        progressText = new TextView(this);
        progressText.setTextColor(Color.rgb(60, 70, 80));
        progressText.setPadding(dp(6), dp(2), dp(6), dp(8));
        panel.addView(progressText, matchWrap());

        videoSurface = new SurfaceView(this);
        videoSurface.setBackgroundColor(Color.BLACK);
        videoSurface.setVisibility(View.GONE);
        panel.addView(videoSurface, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(wide ? 260 : 190)));

        avText = new TextView(this);
        avText.setTextColor(Color.rgb(60, 70, 80));
        avText.setPadding(dp(6), dp(2), dp(6), dp(8));
        avText.setText("DVB A/V: select a digital-TV band and Linux DVB backend, tune or scan to a multiplex, Probe TS, then Play live A/V. The app first tries a live pipe from /dev/dvb/.../dvr* and falls back to a short .ts sample if Android refuses the live source.");
        panel.addView(avText, matchWrap());

        stationList = new ListView(this);
        stationAdapter = new ArrayAdapter<>(this, android.R.layout.simple_list_item_1, new ArrayList<>());
        stationList.setAdapter(stationAdapter);
        stationList.setOnItemClickListener((parent, view, position, id) -> {
            Station s = stations.get(position);
            bandSpinner.setSelection(s.band.ordinal());
            antennaSpinner.setSelection(s.antenna.ordinal());
            frequencyEdit.setText(String.valueOf(s.frequencyKhz));
            tuneNow(s.band.isDigitalTvAudio());
        });
        stationList.setOnItemLongClickListener((parent, view, position, id) -> {
            stations.get(position).favorite = !stations.get(position).favorite;
            saveStations();
            refreshStations();
            return true;
        });
        panel.addView(label("Stored stations / multiplexes — tap to tune, long tap to star"));
        panel.addView(stationList, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(wide ? 320 : 260)));

        TextView note = new TextView(this);
        note.setText("Antenna/source choices are hardware hints. Headset/USB/internal paths only work if routed to a tuner. SDR needs a local rtl_tcp-compatible bridge. Packet modes need an exposed serial/TCP/gateway device. DVB playback needs frontend+demux+dvr nodes or an equivalent vendor pipe. Acoustic, camera-PPG and sensor modes use local Android input paths; they are not RF antenna modes. Fingerprint/biometric support is diagnostic-only unless a real vendor API is added.");
        note.setTextColor(Color.GRAY);
        note.setPadding(0, dp(10), 0, 0);
        panel.addView(note, matchWrap());

        TextView source = new TextView(this);
        source.setText("Original source / updates: github.com/zeittresor");
        source.setTextColor(Color.GRAY);
        source.setPadding(0, dp(8), 0, dp(8));
        panel.addView(source, matchWrap());
    }

    private void probeSelectedBackend() {
        if (statusText == null || currentBackend == null) return;
        configureSelectedBackend();
        new Thread(() -> {
            BackendStatus s = currentBackend.probe();
            String av = "";
            if (currentBackend instanceof DvbAvCapable) {
                BackendStatus aps = ((DvbAvCapable) currentBackend).probeAvPipe();
                av = "\nA/V pipe: " + (aps.usable ? "candidate: " : "not usable: ") + aps.message;
            }
            final String avTextLocal = av;
            runOnUiThread(() -> {
                if (statusText != null) statusText.setText(currentBackend.name() + "\n" + (s.usable ? "Usable/probed: " : "Not usable: ") + s.message + avTextLocal);
            });
        }).start();
    }

    private void tryRootFix() {
        new Thread(() -> {
            boolean ok = false;
            if (currentBackend instanceof NativeV4L2Backend) ok = ((NativeV4L2Backend) currentBackend).tryRelaxPermissionsWithRoot();
            if (currentBackend instanceof NativeDvbBackend) ok = ((NativeDvbBackend) currentBackend).tryRelaxPermissionsWithRoot();
            final boolean done = ok;
            runOnUiThread(() -> {
                Toast.makeText(this, done ? "Root chmod attempted." : "Root not available or backend does not support chmod.", Toast.LENGTH_LONG).show();
                probeSelectedBackend();
            });
        }).start();
    }

    private void tuneNow(boolean autoProbeAv) {
        configureSelectedBackend();
        final Band b = selectedBand();
        final AntennaMode a = selectedAntenna();
        final int khz = readFrequencyKhz();
        new Thread(() -> {
            try {
                currentBackend.tune(b, khz, a);
                int signal = 0;
                try { signal = currentBackend.readSignal(); } catch (Exception ignored) {}
                String extra = "";
                if (autoProbeAv && currentBackend instanceof DvbAvCapable) {
                    try { extra = "\n" + ((DvbAvCapable) currentBackend).inspectAvPipe(1200).display(); }
                    catch (Exception e) { extra = "\nA/V probe after tuning failed: " + e.getMessage(); }
                }
                final int sig = signal;
                final String extraFinal = extra;
                runOnUiThread(() -> progressText.setText("Tuned/locked " + b.format(khz) + " via " + a.label + ", signal " + sig + extraFinal));
            } catch (Exception e) {
                runOnUiThread(() -> showError(e.getMessage()));
            }
        }).start();
    }

    private void probeDvbTransportStream() {
        if (!(currentBackend instanceof DvbAvCapable)) {
            showError("Selected backend has no DVB A/V pipe support.");
            return;
        }
        avText.setText("Probing transport stream...");
        new Thread(() -> {
            try {
                DvbAvCapable av = (DvbAvCapable) currentBackend;
                BackendStatus prep = av.prepareAvPipe();
                DvbAvProbe p = av.inspectAvPipe(2400);
                runOnUiThread(() -> avText.setText("Feed prepare: " + (prep.usable ? "ok" : prep.message) + "\n" + p.display()));
            } catch (Exception e) {
                runOnUiThread(() -> avText.setText("DVB A/V probe failed: " + e.getMessage()));
            }
        }).start();
    }

    private void startDvbLivePlayback() {
        if (!(currentBackend instanceof DvbAvCapable)) {
            showError("Selected backend has no DVB A/V pipe support.");
            return;
        }
        configureSelectedBackend();
        final Band b = selectedBand();
        final AntennaMode a = selectedAntenna();
        final int khz = readFrequencyKhz();
        if (!b.isDigitalTvAudio()) {
            showError("A/V playback is for DVB-T/T2, ISDB-T or ATSC bands. Select a digital-TV band first.");
            return;
        }
        stopPlayback();
        sampleFallbackRunning = false;
        avText.setText("Tuning, preparing demux/DVR feed and starting live TS pipe...");
        new Thread(() -> {
            try {
                currentBackend.tune(b, khz, a);
                Thread.sleep(1200);
                DvbAvCapable av = (DvbAvCapable) currentBackend;
                BackendStatus prep = av.prepareAvPipe();
                DvbAvProbe p = av.inspectAvPipe(1800);
                String dvr = av.preferredTransportStreamPath();
                if (dvr == null || dvr.trim().isEmpty()) throw new Exception("No /dev/dvb/.../dvr* source path available.");
                final String report = "Feed prepare: " + (prep.usable ? "ok" : prep.message) + "\n" + p.display() + "\nStarting live source: " + dvr;
                runOnUiThread(() -> {
                    avText.setText(report);
                    playLiveTransportStream(dvr);
                });
            } catch (Exception e) {
                runOnUiThread(() -> avText.setText("Live DVB A/V failed before playback: " + e.getMessage()));
            }
        }).start();
    }

    private void playLiveTransportStream(String dvrPath) {
        try {
            stopPlaybackOnly();
            livePipePlayer = new DvbLivePipePlayer();
            FileDescriptor fd = livePipePlayer.start(dvrPath);
            mediaPlayer = new MediaPlayer();
            mediaPlayer.setAudioStreamType(AudioManager.STREAM_MUSIC);
            mediaPlayer.setDataSource(fd);
            if (showDvbVideoCheck != null && showDvbVideoCheck.isChecked()) {
                videoSurface.setVisibility(View.VISIBLE);
                mediaPlayer.setDisplay(videoSurface.getHolder());
            }
            mediaPlayer.setOnPreparedListener(mp -> {
                avText.setText(avText.getText() + "\nLive playback started from DVR pipe. Forwarded bytes will increase only if the tuner/demux produces TS data.");
                mp.start();
            });
            mediaPlayer.setOnCompletionListener(mp -> avText.setText(avText.getText() + "\nLive stream ended."));
            mediaPlayer.setOnErrorListener((mp, what, extra) -> {
                avText.setText(avText.getText() + "\nLive MediaPlayer error what=" + what + " extra=" + extra + ". Trying short sample fallback...");
                stopPlaybackOnly();
                startDvbSampleFallback("Live pipe rejected or codec/container unsupported.");
                return true;
            });
            mediaPlayer.prepareAsync();
        } catch (Exception e) {
            avText.setText("Could not start live DVB pipe: " + e.getMessage() + "\nTrying short sample fallback...");
            startDvbSampleFallback("Live pipe could not be opened.");
        }
    }

    private void startDvbSampleFallback(String reason) {
        if (sampleFallbackRunning || !(currentBackend instanceof DvbAvCapable)) return;
        sampleFallbackRunning = true;
        new Thread(() -> {
            try {
                File out = new File(getCacheDir(), "bandscout_dvb_preview.ts");
                String cap = ((DvbAvCapable) currentBackend).captureTransportStreamSample(out, 7000, 48 * 1024 * 1024);
                runOnUiThread(() -> {
                    avText.setText(avText.getText() + "\nFallback reason: " + reason + "\n" + cap + "\nOpening captured sample...");
                    playCapturedTransportStream(out);
                });
            } catch (Exception e) {
                runOnUiThread(() -> avText.setText(avText.getText() + "\nSample fallback failed: " + e.getMessage()));
            } finally {
                sampleFallbackRunning = false;
            }
        }).start();
    }

    private void playCapturedTransportStream(File tsFile) {
        try {
            stopPlaybackOnly();
            mediaPlayer = new MediaPlayer();
            mediaPlayer.setAudioStreamType(AudioManager.STREAM_MUSIC);
            mediaPlayer.setDataSource(tsFile.getAbsolutePath());
            if (showDvbVideoCheck != null && showDvbVideoCheck.isChecked()) {
                videoSurface.setVisibility(View.VISIBLE);
                mediaPlayer.setDisplay(videoSurface.getHolder());
            }
            mediaPlayer.setOnPreparedListener(mp -> {
                avText.setText(avText.getText() + "\nSample playback started.");
                mp.start();
            });
            mediaPlayer.setOnCompletionListener(mp -> avText.setText(avText.getText() + "\nPreview sample finished."));
            mediaPlayer.setOnErrorListener((mp, what, extra) -> {
                avText.setText(avText.getText() + "\nSample MediaPlayer error what=" + what + " extra=" + extra + ". Codec/container may be unsupported or the TS may lack complete A/V packets.");
                return true;
            });
            mediaPlayer.prepareAsync();
        } catch (Exception e) {
            avText.setText("Could not play captured TS sample: " + e.getMessage());
        }
    }

    private void stopPlayback() {
        stopSourcePlaybackOnly();
        stopPlaybackOnly();
        try { if (currentBackend instanceof DvbAvCapable) ((DvbAvCapable) currentBackend).stopAvPipe(); } catch (Exception ignored) {}
    }

    private void stopPlaybackOnly() {
        try {
            if (mediaPlayer != null) {
                mediaPlayer.stop();
                mediaPlayer.release();
            }
        } catch (Exception ignored) {
        } finally {
            mediaPlayer = null;
        }
        try {
            if (livePipePlayer != null) livePipePlayer.close();
        } catch (Exception ignored) {
        } finally {
            livePipePlayer = null;
        }
    }

    private void startScan() {
        configureSelectedBackend();
        final Band b = selectedBand();
        final AntennaMode a = selectedAntenna();
        final int threshold = readThreshold();
        scanCancel = false;
        progressText.setText("Starting scan...");
        new Thread(() -> {
            try {
                List<Station> found = currentBackend.scan(b, a, threshold, new RadioBackend.ScanCallback() {
                    @Override public void onProgress(int frequencyKhz, int signal, String note) {
                        runOnUiThread(() -> progressText.setText("Scanning " + b.format(frequencyKhz) + " — signal " + signal + " — " + note));
                    }
                    @Override public boolean isCancelled() { return scanCancel; }
                });
                runOnUiThread(() -> {
                    mergeStations(found);
                    saveStations();
                    refreshStations();
                    progressText.setText("Scan finished. Found " + found.size() + " candidate(s). Threshold " + threshold + ".");
                });
            } catch (Exception e) {
                runOnUiThread(() -> showError(e.getMessage()));
            }
        }).start();
    }

    private void mergeStations(List<Station> found) {
        for (Station f : found) {
            boolean exists = false;
            for (Station s : stations) {
                if (s.band == f.band && Math.abs(s.frequencyKhz - f.frequencyKhz) <= Math.max(1, f.band.stepKhz / 2)) {
                    s.signal = Math.max(s.signal, f.signal);
                    s.antenna = f.antenna;
                    if (f.favorite) s.favorite = true;
                    exists = true;
                    break;
                }
            }
            if (!exists) stations.add(f);
        }
    }

    private void startSourcePlayback() {
        configureSelectedBackend();
        final Band b = selectedBand();
        final AntennaMode a = selectedAntenna();
        final int khz = readFrequencyKhz();
        final SdrMode mode = selectedSdrMode();
        if (!(currentBackend instanceof SourcePlaybackBackend)) {
            showError("Selected backend has no direct source playback/monitor support. Use V4L2/DVB buttons or choose RTL_TCP/Packet/Acoustic backend.");
            return;
        }
        SourcePlaybackBackend sp = (SourcePlaybackBackend) currentBackend;
        if (!sp.supportsSourcePlayback(b, mode)) {
            showError("This backend cannot play/monitor the selected band/mode. Unsupported placeholders are deliberately not implemented.");
            return;
        }
        if ((currentBackend instanceof MicrophoneAcousticBackend || (currentBackend instanceof SensorSonificationBackend && b == Band.SENSOR_GEIGER_AUDIO)) && Build.VERSION.SDK_INT >= 23 && checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, REQ_RECORD_AUDIO);
            showError("Microphone permission requested. Start acoustic/geiger monitoring again after granting it.");
            return;
        }
        if (currentBackend instanceof CameraPpgPulseBackend && Build.VERSION.SDK_INT >= 23 && checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.CAMERA}, REQ_CAMERA);
            showError("Camera permission requested. Start camera PPG again after granting it.");
            return;
        }
        if (currentBackend instanceof SensorSonificationBackend && (b == Band.SENSOR_HEART_RATE || b == Band.SENSOR_HEART_BEAT) && Build.VERSION.SDK_INT >= 23 && checkSelfPermission(Manifest.permission.BODY_SENSORS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.BODY_SENSORS}, REQ_BODY_SENSORS);
            showError("Body sensors permission requested. Start heart-rate/heart-beat sonification again after granting it.");
            return;
        }
        if (currentBackend instanceof SensorSonificationBackend && b == Band.SENSOR_GPS_MOTION && Build.VERSION.SDK_INT >= 23 && checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED && checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION}, REQ_LOCATION);
            showError("Location permission requested. Start GPS/location sonification again after granting it.");
            return;
        }
        stopPlaybackOnly();
        progressText.setText("Starting source playback/monitor...");
        new Thread(() -> {
            try {
                sp.startSourcePlayback(b, khz, a, mode, message -> runOnUiThread(() -> {
                    progressText.setText(message);
                    if (avText != null) avText.setText(message);
                }));
            } catch (Exception e) {
                runOnUiThread(() -> showError("Source playback failed: " + e.getMessage()));
            }
        }).start();
    }

    private void stopSourcePlaybackOnly() {
        try {
            if (currentBackend instanceof SourcePlaybackBackend) ((SourcePlaybackBackend) currentBackend).stopSourcePlayback();
        } catch (Exception ignored) {}
        if (progressText != null) progressText.setText("Source playback/monitor stopped.");
    }

    private void configureSelectedBackend() {
        if (!(currentBackend instanceof ConfigurableBackend)) return;
        String host = bridgeHostEdit == null ? "127.0.0.1" : bridgeHostEdit.getText().toString().trim();
        int port = 0;
        try { port = bridgePortEdit == null ? 0 : Integer.parseInt(bridgePortEdit.getText().toString().trim()); } catch (Exception ignored) {}
        String aux = bridgeAuxEdit == null ? "" : bridgeAuxEdit.getText().toString().trim();
        ((ConfigurableBackend) currentBackend).configure(host, port, aux, selectedSdrMode());
    }

    private void applyBackendDefaultsIfEmpty() {
        if (bridgeHostEdit == null || bridgePortEdit == null || currentBackend == null) return;
        String host = bridgeHostEdit.getText().toString().trim();
        String port = bridgePortEdit.getText().toString().trim();
        if (host.isEmpty()) bridgeHostEdit.setText("127.0.0.1");
        if (currentBackend instanceof PacketBridgeBackend && (port.isEmpty() || "1234".equals(port))) bridgePortEdit.setText("4403");
        if (currentBackend instanceof RtlTcpSdrBackend && (port.isEmpty() || "4403".equals(port))) bridgePortEdit.setText("1234");
        if (currentBackend instanceof MicrophoneAcousticBackend && bandSpinner != null) bandSpinner.setSelection(Band.ACOUSTIC_MIC.ordinal());
        if (currentBackend instanceof SensorSonificationBackend && bandSpinner != null) bandSpinner.setSelection(Band.SENSOR_ORIENTATION.ordinal());
        if (currentBackend instanceof CameraPpgPulseBackend && bandSpinner != null) bandSpinner.setSelection(Band.SENSOR_CAMERA_PPG.ordinal());
        if (currentBackend instanceof FingerprintBiometricDiagnosticBackend && bandSpinner != null) bandSpinner.setSelection(Band.SENSOR_FINGERPRINT_DIAG.ordinal());
    }

    private SdrMode selectedSdrMode() {
        if (sdrModeSpinner == null) return SdrMode.AUTO;
        Object o = sdrModeSpinner.getSelectedItem();
        return o instanceof SdrMode ? (SdrMode) o : SdrMode.AUTO;
    }

    private void saveManualStation() {
        Band b = selectedBand();
        int khz = readFrequencyKhz();
        AntennaMode a = selectedAntenna();
        String name = b.label + " " + b.format(khz);
        stations.add(new Station(name, b, khz, a, 0, false));
        saveStations();
        refreshStations();
        Toast.makeText(this, "Saved " + name, Toast.LENGTH_SHORT).show();
    }

    private Band selectedBand() { return (Band) bandSpinner.getSelectedItem(); }
    private AntennaMode selectedAntenna() { return (AntennaMode) antennaSpinner.getSelectedItem(); }

    private int readFrequencyKhz() {
        try { return (int) Math.round(Double.parseDouble(frequencyEdit.getText().toString().trim())); }
        catch (Exception e) { return selectedBand().minKhz; }
    }
    private int readThreshold() {
        try { return Integer.parseInt(thresholdEdit.getText().toString().trim()); }
        catch (Exception e) { return 18; }
    }

    private void refreshStations() {
        if (stationAdapter == null) return;
        stationAdapter.clear();
        for (Station s : stations) stationAdapter.add(s.display());
        stationAdapter.notifyDataSetChanged();
    }

    private void loadStations() {
        stations.clear();
        try {
            SharedPreferences sp = getSharedPreferences("stations", MODE_PRIVATE);
            JSONArray arr = new JSONArray(sp.getString("list", "[]"));
            for (int i = 0; i < arr.length(); i++) stations.add(Station.fromJson(arr.getJSONObject(i)));
        } catch (Exception ignored) {}
    }

    private void saveStations() {
        try {
            JSONArray arr = new JSONArray();
            for (Station s : stations) arr.put(s.toJson());
            getSharedPreferences("stations", MODE_PRIVATE).edit().putString("list", arr.toString()).apply();
        } catch (Exception e) { showError("Could not save stations: " + e.getMessage()); }
    }

    private void showError(String msg) {
        if (msg == null || msg.trim().isEmpty()) msg = "Unknown error";
        Toast.makeText(this, msg, Toast.LENGTH_LONG).show();
        if (progressText != null) progressText.setText("Error: " + msg);
    }

    @Override protected void onDestroy() {
        stopPlayback();
        try { if (currentBackend != null) currentBackend.stop(); } catch (Exception ignored) {}
        super.onDestroy();
    }

    private TextView label(String s) {
        TextView v = new TextView(this);
        v.setText(s);
        v.setTextColor(Color.rgb(20, 30, 45));
        v.setTextSize(14);
        v.setPadding(0, dp(10), 0, dp(3));
        return v;
    }

    private LinearLayout row() {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.HORIZONTAL);
        l.setGravity(Gravity.CENTER_VERTICAL);
        return l;
    }

    private <T> Spinner spinner(T[] values) {
        Spinner sp = new Spinner(this);
        ArrayAdapter<T> ad = new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, values);
        ad.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        sp.setAdapter(ad);
        return sp;
    }

    private boolean isWideLayout() {
        Configuration c = getResources().getConfiguration();
        return c.screenWidthDp >= 700 || c.orientation == Configuration.ORIENTATION_LANDSCAPE;
    }

    private LinearLayout.LayoutParams matchWrap() { return new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT); }
    private int dp(int v) { return (int) (v * getResources().getDisplayMetrics().density + 0.5f); }
}
