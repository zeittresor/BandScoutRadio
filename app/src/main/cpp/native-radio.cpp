#include <jni.h>
#include <android/log.h>
#include <cerrno>
#include <cstring>
#include <fcntl.h>
#include <dirent.h>
#include <linux/videodev2.h>
#include <string>
#include <vector>
#include <cstdint>
#include <unistd.h>
#include <poll.h>
#include <fstream>
#include <map>
#include <set>
#include <algorithm>
#include <sys/ioctl.h>
#include <sys/stat.h>

#if __has_include(<linux/dvb/frontend.h>)
#include <linux/dvb/frontend.h>
#define BANDSCOUT_HAS_DVB 1
#else
#define BANDSCOUT_HAS_DVB 0
#endif

#if __has_include(<linux/dvb/dmx.h>)
#include <linux/dvb/dmx.h>
#define BANDSCOUT_HAS_DVB_DEMUX 1
#else
#define BANDSCOUT_HAS_DVB_DEMUX 0
#endif

#define LOG_TAG "BandScoutNative"
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

static int lastErr = 0;
static std::vector<int> gDemuxFeedFds;
static std::string sharedErrorString(int code);

static bool startsWith(const char *s, const char *prefix) {
    return strncmp(s, prefix, strlen(prefix)) == 0;
}

static bool containsText(const std::string &s, const std::string &needle) {
    return s.find(needle) != std::string::npos;
}

static void addRadioDevicesFromDir(const char *dirPath, std::vector<std::string> &out) {
    DIR *d = opendir(dirPath);
    if (!d) return;
    struct dirent *ent;
    while ((ent = readdir(d)) != nullptr) {
        if (startsWith(ent->d_name, "radio")) {
            std::string path = std::string(dirPath) + "/" + ent->d_name;
            struct stat st{};
            if (stat(path.c_str(), &st) == 0) out.push_back(path);
        }
    }
    closedir(d);
}

static int openRadio(const char *device) {
    int fd = open(device, O_RDWR | O_CLOEXEC);
    if (fd < 0) {
        lastErr = errno;
        LOGE("open failed %s: %s", device, strerror(errno));
    }
    return fd;
}

static int getTuner(int fd, struct v4l2_tuner *tuner) {
    memset(tuner, 0, sizeof(*tuner));
    tuner->index = 0;
    if (ioctl(fd, VIDIOC_G_TUNER, tuner) < 0) {
        lastErr = errno;
        return -1000 - errno;
    }
    return 0;
}

// V4L2 radio frequency units are normally 62.5 Hz when V4L2_TUNER_CAP_LOW is set,
// otherwise 62.5 kHz. See linux/videodev2 API convention.
static unsigned int khzToV4L2Units(int khz, const struct v4l2_tuner &tuner) {
    if (tuner.capability & V4L2_TUNER_CAP_LOW) {
        double hz = khz * 1000.0;
        return static_cast<unsigned int>(hz / 62.5 + 0.5);
    }
    return static_cast<unsigned int>(khz / 62.5 + 0.5);
}

static jobjectArray stringVectorToJArray(JNIEnv *env, const std::vector<std::string> &values) {
    jclass strClass = env->FindClass("java/lang/String");
    jobjectArray arr = env->NewObjectArray(static_cast<jsize>(values.size()), strClass, nullptr);
    for (size_t i = 0; i < values.size(); ++i) {
        env->SetObjectArrayElement(arr, static_cast<jsize>(i), env->NewStringUTF(values[i].c_str()));
    }
    return arr;
}

extern "C" JNIEXPORT jobjectArray JNICALL
Java_com_zeittresor_bandscoutradio_NativeV4L2Backend_listRadioDevicesNative(JNIEnv *env, jclass) {
    std::vector<std::string> devices;
    addRadioDevicesFromDir("/dev", devices);
    addRadioDevicesFromDir("/dev/v4l", devices);

    // Keep inaccessible nodes too because root/chmod may make them usable later.
    return stringVectorToJArray(env, devices);
}

extern "C" JNIEXPORT jint JNICALL
Java_com_zeittresor_bandscoutradio_NativeV4L2Backend_tuneNative(JNIEnv *env, jclass, jstring device, jint frequencyKhz) {
    const char *dev = env->GetStringUTFChars(device, nullptr);
    int fd = openRadio(dev);
    env->ReleaseStringUTFChars(device, dev);
    if (fd < 0) return -errno;

    struct v4l2_capability cap{};
    if (ioctl(fd, VIDIOC_QUERYCAP, &cap) < 0) {
        int e = errno;
        close(fd);
        lastErr = e;
        return -2000 - e;
    }

    struct v4l2_tuner tuner{};
    int tr = getTuner(fd, &tuner);
    if (tr != 0) { close(fd); return tr; }

    if (tuner.type != V4L2_TUNER_RADIO && tuner.type != 0) {
        close(fd);
        lastErr = EINVAL;
        return -3001;
    }

    struct v4l2_frequency f{};
    f.tuner = 0;
    f.type = V4L2_TUNER_RADIO;
    f.frequency = khzToV4L2Units(frequencyKhz, tuner);
    if (ioctl(fd, VIDIOC_S_FREQUENCY, &f) < 0) {
        int e = errno;
        close(fd);
        lastErr = e;
        return -4000 - e;
    }
    close(fd);
    return 0;
}

extern "C" JNIEXPORT jint JNICALL
Java_com_zeittresor_bandscoutradio_NativeV4L2Backend_signalNative(JNIEnv *env, jclass, jstring device) {
    const char *dev = env->GetStringUTFChars(device, nullptr);
    int fd = openRadio(dev);
    env->ReleaseStringUTFChars(device, dev);
    if (fd < 0) return -errno;

    struct v4l2_tuner tuner{};
    int tr = getTuner(fd, &tuner);
    close(fd);
    if (tr != 0) return tr;

    // v4l2_tuner.signal is 0..65535 by convention. Map to 0..100.
    unsigned int raw = tuner.signal;
    int pct = static_cast<int>((raw * 100u) / 65535u);
    if (pct < 0) pct = 0;
    if (pct > 100) pct = 100;
    return pct;
}

static void collectDvbNodesByPrefix(const std::string &dirPath, std::vector<std::string> &nodes, const char *prefix) {
    DIR *d = opendir(dirPath.c_str());
    if (!d) return;
    struct dirent *ent;
    while ((ent = readdir(d)) != nullptr) {
        if (strcmp(ent->d_name, ".") == 0 || strcmp(ent->d_name, "..") == 0) continue;
        std::string path = dirPath + "/" + ent->d_name;
        struct stat st{};
        if (stat(path.c_str(), &st) != 0) continue;
        if (S_ISDIR(st.st_mode)) {
            collectDvbNodesByPrefix(path, nodes, prefix);
        } else if (prefix == nullptr || startsWith(ent->d_name, prefix)) {
            nodes.push_back(path);
        }
    }
    closedir(d);
}

static void collectDvbNodes(const std::string &dirPath, std::vector<std::string> &nodes, bool frontendsOnly) {
    DIR *d = opendir(dirPath.c_str());
    if (!d) return;
    struct dirent *ent;
    while ((ent = readdir(d)) != nullptr) {
        if (strcmp(ent->d_name, ".") == 0 || strcmp(ent->d_name, "..") == 0) continue;
        std::string path = dirPath + "/" + ent->d_name;
        struct stat st{};
        if (stat(path.c_str(), &st) != 0) continue;
        if (S_ISDIR(st.st_mode)) {
            collectDvbNodes(path, nodes, frontendsOnly);
        } else if (!frontendsOnly || startsWith(ent->d_name, "frontend")) {
            nodes.push_back(path);
        }
    }
    closedir(d);
}

extern "C" JNIEXPORT jobjectArray JNICALL
Java_com_zeittresor_bandscoutradio_NativeDvbBackend_listDvbFrontendsNative(JNIEnv *env, jclass) {
    std::vector<std::string> nodes;
    collectDvbNodes("/dev/dvb", nodes, true);
    return stringVectorToJArray(env, nodes);
}

extern "C" JNIEXPORT jobjectArray JNICALL
Java_com_zeittresor_bandscoutradio_NativeDvbBackend_listDvbNodesNative(JNIEnv *env, jclass) {
    std::vector<std::string> nodes;
    collectDvbNodes("/dev/dvb", nodes, false);
    return stringVectorToJArray(env, nodes);
}

extern "C" JNIEXPORT jobjectArray JNICALL
Java_com_zeittresor_bandscoutradio_NativeDvbBackend_listDvbDvrNodesNative(JNIEnv *env, jclass) {
    std::vector<std::string> nodes;
    collectDvbNodesByPrefix("/dev/dvb", nodes, "dvr");
    return stringVectorToJArray(env, nodes);
}

#if BANDSCOUT_HAS_DVB
static int openDvbFrontend(const char *device) {
    int fd = open(device, O_RDWR | O_CLOEXEC);
    if (fd < 0) {
        lastErr = errno;
        LOGE("open DVB frontend failed %s: %s", device, strerror(errno));
    }
    return fd;
}

static unsigned int chooseBandwidthHz(const std::string &bandName) {
    if (containsText(bandName, "VHF")) return 7000000u;
    if (containsText(bandName, "ISDB") || containsText(bandName, "ATSC")) return 6000000u;
    return 8000000u;
}

static int chooseDeliverySystem(const std::string &bandName) {
    if (containsText(bandName, "DVB_T2")) return SYS_DVBT2;
    if (containsText(bandName, "DVB_T_UHF") || containsText(bandName, "DVB_T_VHF")) return SYS_DVBT;
    if (containsText(bandName, "DVB_C")) return SYS_DVBC_ANNEX_A;
    if (containsText(bandName, "DVB_S")) return SYS_DVBS2;
    if (containsText(bandName, "DVB")) return SYS_DVBT;
    if (containsText(bandName, "ISDB")) return SYS_ISDBT;
    if (containsText(bandName, "ATSC")) return SYS_ATSC;
    return -1;
}
#endif

extern "C" JNIEXPORT jint JNICALL
Java_com_zeittresor_bandscoutradio_NativeDvbBackend_tuneDvbNative(JNIEnv *env, jclass, jstring frontend, jstring bandNameJ, jint frequencyKhz) {
#if !BANDSCOUT_HAS_DVB
    (void) env; (void) frontend; (void) bandNameJ; (void) frequencyKhz;
    return -9000;
#else
    const char *dev = env->GetStringUTFChars(frontend, nullptr);
    const char *bn = env->GetStringUTFChars(bandNameJ, nullptr);
    std::string bandName(bn ? bn : "");
    int fd = openDvbFrontend(dev);
    env->ReleaseStringUTFChars(frontend, dev);
    env->ReleaseStringUTFChars(bandNameJ, bn);
    if (fd < 0) return -errno;

    int sys = chooseDeliverySystem(bandName);
    if (sys < 0) {
        close(fd);
        return -9103;
    }

    struct dtv_property props[10];
    memset(props, 0, sizeof(props));
    int n = 0;
    props[n++].cmd = DTV_CLEAR;
    props[n].cmd = DTV_DELIVERY_SYSTEM; props[n++].u.data = static_cast<unsigned int>(sys);
    props[n].cmd = DTV_FREQUENCY; props[n++].u.data = static_cast<unsigned int>(frequencyKhz * 1000);
    if (sys == SYS_DVBC_ANNEX_A) {
        props[n].cmd = DTV_SYMBOL_RATE; props[n++].u.data = 6900000u; // common EU DVB-C default; provider-specific in reality
        props[n].cmd = DTV_MODULATION; props[n++].u.data = QAM_256;
    } else if (sys == SYS_DVBS2) {
        props[n].cmd = DTV_SYMBOL_RATE; props[n++].u.data = 27500000u; // generic L-band/IF test default; real transponders vary
        props[n].cmd = DTV_MODULATION; props[n++].u.data = PSK_8;
    } else {
        props[n].cmd = DTV_BANDWIDTH_HZ; props[n++].u.data = chooseBandwidthHz(bandName);
    }
    props[n++].cmd = DTV_TUNE;

    struct dtv_properties cmdseq{};
    cmdseq.num = n;
    cmdseq.props = props;
    if (ioctl(fd, FE_SET_PROPERTY, &cmdseq) < 0) {
        int e = errno;
        close(fd);
        lastErr = e;
        return -9200 - e;
    }
    close(fd);
    return 0;
#endif
}

extern "C" JNIEXPORT jint JNICALL
Java_com_zeittresor_bandscoutradio_NativeDvbBackend_signalDvbNative(JNIEnv *env, jclass, jstring frontend) {
#if !BANDSCOUT_HAS_DVB
    (void) env; (void) frontend;
    return -9000;
#else
    const char *dev = env->GetStringUTFChars(frontend, nullptr);
    int fd = openDvbFrontend(dev);
    env->ReleaseStringUTFChars(frontend, dev);
    if (fd < 0) return -errno;
    uint16_t raw = 0;
    if (ioctl(fd, FE_READ_SIGNAL_STRENGTH, &raw) < 0) {
        int e = errno;
        close(fd);
        lastErr = e;
        return -9300 - e;
    }
    close(fd);
    int pct = static_cast<int>((static_cast<unsigned int>(raw) * 100u) / 65535u);
    if (pct < 0) pct = 0;
    if (pct > 100) pct = 100;
    return pct;
#endif
}

extern "C" JNIEXPORT jint JNICALL
Java_com_zeittresor_bandscoutradio_NativeDvbBackend_lockDvbNative(JNIEnv *env, jclass, jstring frontend) {
#if !BANDSCOUT_HAS_DVB
    (void) env; (void) frontend;
    return -9000;
#else
    const char *dev = env->GetStringUTFChars(frontend, nullptr);
    int fd = openDvbFrontend(dev);
    env->ReleaseStringUTFChars(frontend, dev);
    if (fd < 0) return -errno;
    fe_status_t status;
    memset(&status, 0, sizeof(status));
    if (ioctl(fd, FE_READ_STATUS, &status) < 0) {
        int e = errno;
        close(fd);
        lastErr = e;
        return -9400 - e;
    }
    close(fd);
    return (status & FE_HAS_LOCK) ? 1 : 0;
#endif
}


static int readDvrBytes(const char *dvrPath, int timeoutMs, int maxBytes, std::vector<uint8_t> &buffer) {
    int fd = open(dvrPath, O_RDONLY | O_NONBLOCK | O_CLOEXEC);
    if (fd < 0) {
        lastErr = errno;
        return -9500 - errno;
    }
    int remainingMs = std::max(100, timeoutMs);
    const int chunk = 188 * 64;
    std::vector<uint8_t> tmp(chunk);
    while (remainingMs > 0 && static_cast<int>(buffer.size()) < maxBytes) {
        struct pollfd pfd{};
        pfd.fd = fd;
        pfd.events = POLLIN;
        int waitMs = std::min(250, remainingMs);
        int pr = poll(&pfd, 1, waitMs);
        remainingMs -= waitMs;
        if (pr < 0) {
            if (errno == EINTR) continue;
            int e = errno;
            close(fd);
            lastErr = e;
            return -9600 - e;
        }
        if (pr == 0) continue;
        ssize_t r = read(fd, tmp.data(), std::min(chunk, maxBytes - static_cast<int>(buffer.size())));
        if (r > 0) {
            buffer.insert(buffer.end(), tmp.begin(), tmp.begin() + r);
        } else if (r == 0) {
            break;
        } else if (errno != EAGAIN && errno != EINTR) {
            int e = errno;
            close(fd);
            lastErr = e;
            return -9700 - e;
        }
    }
    close(fd);
    return static_cast<int>(buffer.size());
}

static int findTsOffset(const std::vector<uint8_t> &buf) {
    if (buf.size() < 188 * 5) return -1;
    for (int off = 0; off < 188; ++off) {
        int hits = 0;
        for (int n = 0; n < 5; ++n) {
            size_t pos = static_cast<size_t>(off + n * 188);
            if (pos < buf.size() && buf[pos] == 0x47) hits++;
        }
        if (hits >= 4) return off;
    }
    return -1;
}

static bool isAudioStreamType(int st) {
    switch (st) {
        case 0x03: // MPEG-1 audio
        case 0x04: // MPEG-2 audio
        case 0x0f: // AAC ADTS
        case 0x11: // LATM AAC
        case 0x81: // AC-3 common private mapping
        case 0x87: // E-AC-3 common private mapping
            return true;
        default: return false;
    }
}

static bool isVideoStreamType(int st) {
    switch (st) {
        case 0x01: // MPEG-1 video
        case 0x02: // MPEG-2 video
        case 0x10: // MPEG-4 Part 2
        case 0x1b: // H.264/AVC
        case 0x24: // H.265/HEVC
        case 0x42: // AVS class
            return true;
        default: return false;
    }
}

static uint16_t read16(const uint8_t *p) { return static_cast<uint16_t>((p[0] << 8) | p[1]); }

static std::string inspectTsBuffer(const std::vector<uint8_t> &buf) {
    std::map<int, int> pidCounts;
    std::set<int> pmtPids;
    std::set<int> audioPids;
    std::set<int> videoPids;
    bool pat = false;
    bool pmt = false;
    int off = findTsOffset(buf);
    if (off < 0) {
        return std::string("TS_SYNC=0 BYTES=") + std::to_string(buf.size()) + " No 188-byte MPEG-TS sync pattern found. The DVR node may need demux filters, permissions, a locked multiplex, or a vendor pipe.";
    }

    for (size_t pos = static_cast<size_t>(off); pos + 188 <= buf.size(); pos += 188) {
        const uint8_t *pkt = &buf[pos];
        if (pkt[0] != 0x47) continue;
        bool payloadStart = (pkt[1] & 0x40) != 0;
        int pid = ((pkt[1] & 0x1f) << 8) | pkt[2];
        pidCounts[pid]++;
        int afc = (pkt[3] >> 4) & 0x03;
        int payload = 4;
        if (afc == 0 || afc == 2) continue;
        if (afc == 3) {
            payload += 1 + pkt[4];
            if (payload >= 188) continue;
        }
        if (!payloadStart) continue;
        int pointer = pkt[payload];
        int sec = payload + 1 + pointer;
        if (sec + 8 >= 188) continue;
        int tableId = pkt[sec];
        int sectionLen = ((pkt[sec + 1] & 0x0f) << 8) | pkt[sec + 2];
        if (sectionLen <= 0 || sec + 3 + sectionLen > static_cast<int>(pos + 188 - pos)) {
            // Continue; a minimal single-packet parser cannot assemble sections spanning packets.
        }
        if (pid == 0 && tableId == 0x00 && sec + 12 < 188) {
            pat = true;
            int end = std::min(188 - 4, sec + 3 + sectionLen - 4); // minus CRC
            for (int i = sec + 8; i + 4 <= end; i += 4) {
                int program = read16(pkt + i);
                int pmtPid = ((pkt[i + 2] & 0x1f) << 8) | pkt[i + 3];
                if (program != 0 && pmtPid > 0) pmtPids.insert(pmtPid);
            }
        } else if (pmtPids.count(pid) && tableId == 0x02 && sec + 12 < 188) {
            pmt = true;
            int programInfoLen = ((pkt[sec + 10] & 0x0f) << 8) | pkt[sec + 11];
            int i = sec + 12 + programInfoLen;
            int end = std::min(188 - 4, sec + 3 + sectionLen - 4); // minus CRC
            while (i + 5 <= end) {
                int st = pkt[i];
                int elemPid = ((pkt[i + 1] & 0x1f) << 8) | pkt[i + 2];
                int esInfoLen = ((pkt[i + 3] & 0x0f) << 8) | pkt[i + 4];
                if (isAudioStreamType(st)) audioPids.insert(elemPid);
                if (isVideoStreamType(st)) videoPids.insert(elemPid);
                i += 5 + esInfoLen;
            }
        }
    }

    std::vector<std::pair<int,int>> top(pidCounts.begin(), pidCounts.end());
    std::sort(top.begin(), top.end(), [](const auto &a, const auto &b){ return a.second > b.second; });
    std::string report;
    report += "TS_SYNC=1";
    report += " BYTES=" + std::to_string(buf.size());
    report += " PACKETS=" + std::to_string((buf.size() - off) / 188);
    report += " PAT=" + std::string(pat ? "1" : "0");
    report += " PMT=" + std::string(pmt ? "1" : "0");
    report += " AUDIO=" + std::string(!audioPids.empty() ? "1" : "0");
    report += " VIDEO=" + std::string(!videoPids.empty() ? "1" : "0");
    report += " PMT_PIDS=";
    int c = 0;
    for (int p : pmtPids) { if (c++ > 0) report += ","; report += std::to_string(p); }
    report += " AUDIO_PIDS=";
    c = 0;
    for (int p : audioPids) { if (c++ > 0) report += ","; report += std::to_string(p); }
    report += " VIDEO_PIDS=";
    c = 0;
    for (int p : videoPids) { if (c++ > 0) report += ","; report += std::to_string(p); }
    report += " TOP_PIDS=";
    for (size_t i = 0; i < std::min<size_t>(top.size(), 10); ++i) {
        if (i > 0) report += ",";
        report += std::to_string(top[i].first) + ":" + std::to_string(top[i].second);
    }
    if (!pat || !pmt) report += " NOTE=Minimal parser only sees complete sections present in the sampled TS. Some drivers require demux filters before dvr0 produces PAT/PMT/AV packets.";
    return report;
}


static std::string replaceLastComponent(const std::string &path, const std::string &replacement) {
    size_t slash = path.find_last_of('/');
    if (slash == std::string::npos) return replacement;
    return path.substr(0, slash + 1) + replacement;
}

extern "C" JNIEXPORT jint JNICALL
Java_com_zeittresor_bandscoutradio_NativeDvbBackend_prepareDvbDvrFeedNative(JNIEnv *env, jclass, jstring frontend) {
#if !BANDSCOUT_HAS_DVB_DEMUX
    (void) env; (void) frontend;
    return -9001;
#else
    const char *dev = env->GetStringUTFChars(frontend, nullptr);
    std::string frontendPath(dev ? dev : "");
    env->ReleaseStringUTFChars(frontend, dev);
    if (frontendPath.empty()) return -9104;

    // Keep existing demux filters alive; some drivers need an active TS_TAP filter
    // before /dev/dvb/.../dvr0 starts producing bytes. PID 0x2000 is commonly
    // used by DVB drivers as the whole-transport-stream PID. Not every driver
    // supports it; if it fails, direct DVR reading may still work on other drivers.
    std::string demuxPath = replaceLastComponent(frontendPath, "demux0");
    int fd = open(demuxPath.c_str(), O_RDWR | O_CLOEXEC);
    if (fd < 0) {
        lastErr = errno;
        return -10000 - errno;
    }

    struct dmx_pes_filter_params pes{};
    pes.pid = 0x2000;
    pes.input = DMX_IN_FRONTEND;
    pes.output = DMX_OUT_TS_TAP;
    pes.pes_type = DMX_PES_OTHER;
    pes.flags = DMX_IMMEDIATE_START;

    if (ioctl(fd, DMX_SET_PES_FILTER, &pes) < 0) {
        int e = errno;
        close(fd);
        lastErr = e;
        return -10100 - e;
    }
    gDemuxFeedFds.push_back(fd);
    return 0;
#endif
}

extern "C" JNIEXPORT void JNICALL
Java_com_zeittresor_bandscoutradio_NativeDvbBackend_stopDvbDvrFeedNative(JNIEnv *, jclass) {
    for (int fd : gDemuxFeedFds) {
        if (fd >= 0) close(fd);
    }
    gDemuxFeedFds.clear();
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_zeittresor_bandscoutradio_NativeDvbBackend_inspectDvbTransportStreamNative(JNIEnv *env, jclass, jstring dvr, jint timeoutMs, jint maxBytes) {
    const char *path = env->GetStringUTFChars(dvr, nullptr);
    std::vector<uint8_t> buffer;
    int rc = readDvrBytes(path, timeoutMs, maxBytes, buffer);
    env->ReleaseStringUTFChars(dvr, path);
    if (rc < 0) return env->NewStringUTF(sharedErrorString(rc).c_str());
    return env->NewStringUTF(inspectTsBuffer(buffer).c_str());
}

extern "C" JNIEXPORT jint JNICALL
Java_com_zeittresor_bandscoutradio_NativeDvbBackend_captureDvbTransportStreamNative(JNIEnv *env, jclass, jstring dvr, jstring outPath, jint durationMs, jint maxBytes) {
    const char *dvrPath = env->GetStringUTFChars(dvr, nullptr);
    const char *out = env->GetStringUTFChars(outPath, nullptr);
    int inFd = open(dvrPath, O_RDONLY | O_NONBLOCK | O_CLOEXEC);
    if (inFd < 0) {
        int e = errno;
        env->ReleaseStringUTFChars(dvr, dvrPath);
        env->ReleaseStringUTFChars(outPath, out);
        lastErr = e;
        return -9500 - e;
    }
    int outFd = open(out, O_CREAT | O_TRUNC | O_WRONLY | O_CLOEXEC, 0644);
    if (outFd < 0) {
        int e = errno;
        close(inFd);
        env->ReleaseStringUTFChars(dvr, dvrPath);
        env->ReleaseStringUTFChars(outPath, out);
        lastErr = e;
        return -9800 - e;
    }
    int remainingMs = std::max(500, static_cast<int>(durationMs));
    int total = 0;
    const int chunk = 188 * 256;
    std::vector<uint8_t> tmp(chunk);
    while (remainingMs > 0 && total < maxBytes) {
        struct pollfd pfd{};
        pfd.fd = inFd;
        pfd.events = POLLIN;
        int waitMs = std::min(250, remainingMs);
        int pr = poll(&pfd, 1, waitMs);
        remainingMs -= waitMs;
        if (pr < 0) {
            if (errno == EINTR) continue;
            int e = errno;
            close(inFd); close(outFd);
            env->ReleaseStringUTFChars(dvr, dvrPath);
            env->ReleaseStringUTFChars(outPath, out);
            lastErr = e;
            return -9600 - e;
        }
        if (pr == 0) continue;
        ssize_t r = read(inFd, tmp.data(), std::min(chunk, maxBytes - total));
        if (r > 0) {
            ssize_t wr = write(outFd, tmp.data(), static_cast<size_t>(r));
            if (wr < 0) {
                int e = errno;
                close(inFd); close(outFd);
                env->ReleaseStringUTFChars(dvr, dvrPath);
                env->ReleaseStringUTFChars(outPath, out);
                lastErr = e;
                return -9900 - e;
            }
            total += static_cast<int>(wr);
        } else if (r == 0) {
            break;
        } else if (errno != EAGAIN && errno != EINTR) {
            int e = errno;
            close(inFd); close(outFd);
            env->ReleaseStringUTFChars(dvr, dvrPath);
            env->ReleaseStringUTFChars(outPath, out);
            lastErr = e;
            return -9700 - e;
        }
    }
    close(inFd);
    close(outFd);
    env->ReleaseStringUTFChars(dvr, dvrPath);
    env->ReleaseStringUTFChars(outPath, out);
    return total;
}

static std::string sharedErrorString(int code) {
    std::string s;
    if (code == 0) s = "OK";
    else if (code == -3001) s = "V4L2 device exists but is not a radio tuner.";
    else if (code == -9000) s = "This NDK/Linux header set does not expose the Linux DVB frontend API. Build with an NDK/kernel header set that includes linux/dvb/frontend.h.";
    else if (code == -9001) s = "This NDK/Linux header set does not expose the Linux DVB demux API. DVR feed preparation is unavailable, but direct DVR reads may still work on some devices.";
    else if (code == -9103) s = "Selected band is not supported by this minimal Linux DVB tuning backend.";
    else if (code == -9104) s = "No DVB frontend path was supplied.";
    else {
        int e = 0;
        if (code < 0 && code > -1000) e = -code;
        else if (code <= -1000 && code > -2000) e = -code - 1000;
        else if (code <= -2000 && code > -3000) e = -code - 2000;
        else if (code <= -4000 && code > -5000) e = -code - 4000;
        else if (code <= -9200 && code > -9300) e = -code - 9200;
        else if (code <= -9300 && code > -9400) e = -code - 9300;
        else if (code <= -9400 && code > -9500) e = -code - 9400;
        else if (code <= -9500 && code > -9600) e = -code - 9500;
        else if (code <= -9600 && code > -9700) e = -code - 9600;
        else if (code <= -9700 && code > -9800) e = -code - 9700;
        else if (code <= -9800 && code > -9900) e = -code - 9800;
        else if (code <= -9900 && code > -10000) e = -code - 9900;
        else if (code <= -10000 && code > -10100) e = -code - 10000;
        else if (code <= -10100 && code > -10200) e = -code - 10100;
        if (e > 0) s = std::string("Native tuner error ") + std::to_string(code) + ": " + strerror(e);
        else s = std::string("Native tuner error ") + std::to_string(code) + ". Last errno " + std::to_string(lastErr) + ": " + strerror(lastErr);
    }
    return s;
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_zeittresor_bandscoutradio_NativeV4L2Backend_errorStringNative(JNIEnv *env, jclass, jint code) {
    return env->NewStringUTF(sharedErrorString(code).c_str());
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_zeittresor_bandscoutradio_NativeDvbBackend_errorStringNative(JNIEnv *env, jclass, jint code) {
    return env->NewStringUTF(sharedErrorString(code).c_str());
}
