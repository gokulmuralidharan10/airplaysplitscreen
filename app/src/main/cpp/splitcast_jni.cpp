// Glue between UxPlay's AirPlay protocol library and the Java side of the app.
#include <jni.h>

#include <atomic>
#include <cstdio>
#include <cstdlib>
#include <mutex>
#include <string>

#ifdef __ANDROID__
#include <android/log.h>
#define LOG(prio, ...) __android_log_print(prio, "SplitCastNative", __VA_ARGS__)
#else
enum { ANDROID_LOG_DEBUG = 3, ANDROID_LOG_INFO, ANDROID_LOG_WARN, ANDROID_LOG_ERROR };
#define LOG(prio, ...) (fprintf(stderr, __VA_ARGS__), fputc('\n', stderr))
#endif

extern "C" {
#include "dns_sd.h"
#include "dnssd.h"
#include "logger.h"
#include "raop.h"
}

namespace {

JavaVM *g_vm;
jobject g_listener;  // global ref; valid while the server is running
jmethodID g_on_advertise, g_on_video_size, g_on_video, g_on_video_paused, g_on_audio_format,
    g_on_audio, g_on_volume, g_on_feedback, g_on_mirror_stop, g_on_connection_lost;

std::mutex g_mutex;  // guards start/stop/reset, never taken by protocol callbacks
raop_t *g_raop;
dnssd_t *g_dnssd;
std::atomic<int> g_connections{0};

// Protocol threads are plain pthreads: attach on first use, detach at thread exit.
struct ThreadAttachment {
    JNIEnv *env = nullptr;
    bool attached = false;
    ~ThreadAttachment() {
        if (attached) g_vm->DetachCurrentThread();
    }
};

JNIEnv *env() {
    thread_local ThreadAttachment t;
    if (!t.env) {
        if (g_vm->GetEnv(reinterpret_cast<void **>(&t.env), JNI_VERSION_1_6) != JNI_OK) {
#ifdef __ANDROID__
            g_vm->AttachCurrentThread(&t.env, nullptr);
#else
            g_vm->AttachCurrentThread(reinterpret_cast<void **>(&t.env), nullptr);
#endif
            t.attached = true;
        }
    }
    return t.env;
}

void clear_exception(JNIEnv *e) {
    if (e->ExceptionCheck()) {
        e->ExceptionDescribe();
        e->ExceptionClear();
    }
}

template <typename... Args>
void notify(jmethodID method, Args... args) {
    JNIEnv *e = env();
    e->CallVoidMethod(g_listener, method, args...);
    clear_exception(e);
}

jbyteArray to_bytes(JNIEnv *e, const void *data, int len) {
    jbyteArray array = e->NewByteArray(len);
    if (!array) {
        clear_exception(e);
        return nullptr;
    }
    e->SetByteArrayRegion(array, 0, len, static_cast<const jbyte *>(data));
    return array;
}

// These threads never return to Java, so every local ref must be freed by hand.
void video_process(void *, raop_ntp_t *, video_decode_struct *d) {
    if (d->data_len <= 4 || d->data[0] != 0) return;  // data[0] == 1 marks failed decryption
    JNIEnv *e = env();
    if (jbyteArray array = to_bytes(e, d->data, d->data_len)) {
        notify(g_on_video, array, static_cast<jlong>(d->ntp_time_remote / 1000));
        e->DeleteLocalRef(array);
    }
}

void audio_process(void *, raop_ntp_t *, audio_decode_struct *d) {
    if (d->data_len <= 0) return;
    JNIEnv *e = env();
    if (jbyteArray array = to_bytes(e, d->data, d->data_len)) {
        notify(g_on_audio, array, static_cast<jlong>(d->ntp_time_remote / 1000));
        e->DeleteLocalRef(array);
    }
}

void audio_get_format(void *, unsigned char *ct, unsigned short *, bool *, bool *, uint64_t *) {
    notify(g_on_audio_format, static_cast<jint>(*ct));
}

void audio_set_volume(void *, float db) {
    // AirPlay volume runs from -30 dB to 0 dB, with -144 meaning mute.
    float level = db <= -30.0f ? 0.0f : db >= 0.0f ? 1.0f : (30.0f + db) / 30.0f;
    notify(g_on_volume, static_cast<jdouble>(level));
}

double audio_set_client_volume(void *) { return 0.0; }

void video_report_size(void *, float *, float *, float *w, float *h) {
    notify(g_on_video_size, static_cast<jint>(*w), static_cast<jint>(*h));
}

int video_set_codec(void *, video_codec_t codec) { return codec == VIDEO_CODEC_H264 ? 0 : -1; }

void video_pause(void *) { notify(g_on_video_paused, static_cast<jboolean>(JNI_TRUE)); }
void video_resume(void *) { notify(g_on_video_paused, static_cast<jboolean>(JNI_FALSE)); }
void video_reset(void *, reset_type_t) { notify(g_on_mirror_stop); }
void conn_feedback(void *) { notify(g_on_feedback); }
void conn_reset(void *, int) { notify(g_on_connection_lost); }
void conn_init(void *) { g_connections++; }
void conn_destroy(void *) {
    if (--g_connections == 0) notify(g_on_mirror_stop);
}

void report_client_request(void *, char *, char *model, char *, bool *admit) {
    LOG(ANDROID_LOG_INFO, "client connecting: %s", model ? model : "?");
    *admit = true;
}

void log_callback(void *, int level, const char *msg) {
    LOG(level <= LOGGER_ERR ? ANDROID_LOG_ERROR
        : level <= LOGGER_WARNING ? ANDROID_LOG_WARN : ANDROID_LOG_INFO, "%s", msg);
}

void stop_locked(JNIEnv *e) {
    if (g_raop) {
        raop_destroy(g_raop);  // joins the protocol threads
        g_raop = nullptr;
    }
    if (g_dnssd) {
        dnssd_unregister_raop(g_dnssd);
        dnssd_unregister_airplay(g_dnssd);
        dnssd_destroy(g_dnssd);
        g_dnssd = nullptr;
    }
    if (g_listener) {
        e->DeleteGlobalRef(g_listener);
        g_listener = nullptr;
    }
    g_connections = 0;
}

}  // namespace

extern "C" int splitcast_advertise(const char *name, const char *regtype, uint16_t port,
                                   const void *txt, uint16_t txt_len) {
    JNIEnv *e = env();
    jstring jname = e->NewStringUTF(name);
    jstring jtype = e->NewStringUTF(regtype);
    jbyteArray jtxt = to_bytes(e, txt, txt_len);
    notify(g_on_advertise, jname, jtype, static_cast<jint>(port), jtxt);
    e->DeleteLocalRef(jname);
    e->DeleteLocalRef(jtype);
    e->DeleteLocalRef(jtxt);
    return 0;
}

extern "C" JNIEXPORT jint JNICALL JNI_OnLoad(JavaVM *vm, void *) {
    g_vm = vm;
    return JNI_VERSION_1_6;
}

extern "C" JNIEXPORT jboolean JNICALL Java_com_splitcast_tv_NativeServer_nativeStart(
    JNIEnv *e, jclass, jstring jname, jbyteArray jhw, jstring jkeyfile, jint width, jint height,
    jint fps, jobject listener) {
    std::lock_guard<std::mutex> lock(g_mutex);
    if (g_raop) return JNI_FALSE;

    jclass c = e->GetObjectClass(listener);
    g_on_advertise = e->GetMethodID(c, "onAdvertise", "(Ljava/lang/String;Ljava/lang/String;I[B)V");
    g_on_video_size = e->GetMethodID(c, "onVideoSize", "(II)V");
    g_on_video = e->GetMethodID(c, "onVideo", "([BJ)V");
    g_on_video_paused = e->GetMethodID(c, "onVideoPaused", "(Z)V");
    g_on_audio_format = e->GetMethodID(c, "onAudioFormat", "(I)V");
    g_on_audio = e->GetMethodID(c, "onAudio", "([BJ)V");
    g_on_volume = e->GetMethodID(c, "onVolume", "(D)V");
    g_on_feedback = e->GetMethodID(c, "onFeedback", "()V");
    g_on_mirror_stop = e->GetMethodID(c, "onMirrorStop", "()V");
    g_on_connection_lost = e->GetMethodID(c, "onConnectionLost", "()V");
    if (e->ExceptionCheck()) return JNI_FALSE;
    g_listener = e->NewGlobalRef(listener);

    const char *chars = e->GetStringUTFChars(jname, nullptr);
    std::string name(chars);
    e->ReleaseStringUTFChars(jname, chars);
    chars = e->GetStringUTFChars(jkeyfile, nullptr);
    std::string keyfile(chars);
    e->ReleaseStringUTFChars(jkeyfile, chars);
    char hw[6];
    e->GetByteArrayRegion(jhw, 0, 6, reinterpret_cast<jbyte *>(hw));
    char mac[18];
    snprintf(mac, sizeof(mac), "%02X:%02X:%02X:%02X:%02X:%02X", hw[0] & 0xff, hw[1] & 0xff,
             hw[2] & 0xff, hw[3] & 0xff, hw[4] & 0xff, hw[5] & 0xff);

    int error = 0;
    g_dnssd = dnssd_init(name.c_str(), static_cast<int>(name.size()), hw, sizeof(hw), &error, 0);
    if (!g_dnssd) {
        LOG(ANDROID_LOG_ERROR, "dnssd_init failed: %d", error);
        stop_locked(e);
        return JNI_FALSE;
    }

    raop_callbacks_t cb = {};
    cb.audio_process = audio_process;
    cb.video_process = video_process;
    cb.video_pause = video_pause;
    cb.video_resume = video_resume;
    cb.conn_feedback = conn_feedback;
    cb.conn_reset = conn_reset;
    cb.video_reset = video_reset;
    cb.conn_init = conn_init;
    cb.conn_destroy = conn_destroy;
    cb.audio_set_client_volume = audio_set_client_volume;
    cb.audio_set_volume = audio_set_volume;
    cb.audio_get_format = audio_get_format;
    cb.video_report_size = video_report_size;
    cb.report_client_request = report_client_request;
    cb.video_set_codec = video_set_codec;

    g_raop = raop_init(&cb);
    if (!g_raop) {
        stop_locked(e);
        return JNI_FALSE;
    }
    raop_set_log_callback(g_raop, log_callback, nullptr);
    raop_set_log_level(g_raop, LOGGER_INFO);
    // nohold = 1: a new phone may take over from the one currently mirroring
    if (raop_init2(g_raop, 1, mac, keyfile.c_str())) {
        LOG(ANDROID_LOG_ERROR, "raop_init2 failed");
        free(g_raop);  // as UxPlay does: raop_destroy needs a completed init2
        g_raop = nullptr;
        stop_locked(e);
        return JNI_FALSE;
    }
    raop_set_plist(g_raop, "width", width);
    raop_set_plist(g_raop, "height", height);
    raop_set_plist(g_raop, "refreshRate", 60);
    raop_set_plist(g_raop, "maxFPS", fps);
    unsigned short any_tcp[2] = {0, 0}, any_udp[3] = {0, 0, 0};
    raop_set_tcp_ports(g_raop, any_tcp);
    raop_set_udp_ports(g_raop, any_udp);

    unsigned short port = 0;
    if (raop_start_httpd(g_raop, &port) < 0) {
        LOG(ANDROID_LOG_ERROR, "could not open a listening port");
        stop_locked(e);
        return JNI_FALSE;
    }
    raop_set_port(g_raop, port);
    raop_set_dnssd(g_raop, g_dnssd);
    dnssd_register_raop(g_dnssd, port);
    dnssd_register_airplay(g_dnssd, port);
    LOG(ANDROID_LOG_INFO, "listening on port %d", port);
    return JNI_TRUE;
}

extern "C" JNIEXPORT void JNICALL Java_com_splitcast_tv_NativeServer_nativeStop(JNIEnv *e, jclass) {
    std::lock_guard<std::mutex> lock(g_mutex);
    stop_locked(e);
}

// Drops all clients and listens again on the same port. Must not be called from
// a listener callback: it waits for the protocol threads to finish.
extern "C" JNIEXPORT void JNICALL Java_com_splitcast_tv_NativeServer_nativeReset(JNIEnv *, jclass) {
    std::lock_guard<std::mutex> lock(g_mutex);
    if (!g_raop) return;
    unsigned short port = raop_get_port(g_raop);
    raop_stop_httpd(g_raop);
    if (raop_start_httpd(g_raop, &port) < 0) LOG(ANDROID_LOG_ERROR, "could not reopen port %d", port);
    raop_set_port(g_raop, port);
}
