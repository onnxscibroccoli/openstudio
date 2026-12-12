#include "dtmf_goertzel.h"
#include "pbx.h"

#include <jni.h>

#include <string>
#include <vector>

static std::string jstringToStd(JNIEnv* env, jstring value) {
    if (value == nullptr) return {};
    const char* chars = env->GetStringUTFChars(value, nullptr);
    std::string out = chars ? chars : "";
    if (chars) env->ReleaseStringUTFChars(value, chars);
    return out;
}

static int copyShorts(JNIEnv* env, jshortArray pcm, std::vector<int16_t>& out) {
    if (pcm == nullptr) return 0;
    const jsize n = env->GetArrayLength(pcm);
    out.resize(static_cast<size_t>(n));
    if (n > 0) env->GetShortArrayRegion(pcm, 0, n, reinterpret_cast<jshort*>(out.data()));
    return static_cast<int>(n);
}

extern "C" JNIEXPORT jint JNICALL
Java_dev_openstudio_pbx_PbxBridge_nativeStart(JNIEnv*, jclass, jint port) {
    return PbxCore::instance().start(port);
}

extern "C" JNIEXPORT void JNICALL
Java_dev_openstudio_pbx_PbxBridge_nativeStop(JNIEnv*, jclass) {
    PbxCore::instance().stop();
}

extern "C" JNIEXPORT jint JNICALL
Java_dev_openstudio_pbx_PbxBridge_nativeUpsertExtension(JNIEnv* env, jclass, jstring user, jstring password, jstring display) {
    return PbxCore::instance().upsertExtension(jstringToStd(env, user), jstringToStd(env, password), jstringToStd(env, display));
}

extern "C" JNIEXPORT jboolean JNICALL
Java_dev_openstudio_pbx_PbxBridge_nativeExtensionRegistered(JNIEnv* env, jclass, jstring user) {
    return PbxCore::instance().extensionRegistered(jstringToStd(env, user)) ? JNI_TRUE : JNI_FALSE;
}

extern "C" JNIEXPORT jint JNICALL
Java_dev_openstudio_pbx_PbxBridge_nativeOpenCellular(JNIEnv* env, jclass, jstring tag) {
    return PbxCore::instance().openCellular(jstringToStd(env, tag));
}

extern "C" JNIEXPORT jint JNICALL
Java_dev_openstudio_pbx_PbxBridge_nativeInviteExtension(JNIEnv* env, jclass, jstring user) {
    return PbxCore::instance().inviteExtension(jstringToStd(env, user));
}

extern "C" JNIEXPORT jint JNICALL
Java_dev_openstudio_pbx_PbxBridge_nativeBridge(JNIEnv*, jclass, jint a, jint b) {
    return PbxCore::instance().bridge(a, b);
}

extern "C" JNIEXPORT void JNICALL
Java_dev_openstudio_pbx_PbxBridge_nativeUnbridge(JNIEnv*, jclass, jint channel) {
    PbxCore::instance().unbridge(channel);
}

extern "C" JNIEXPORT void JNICALL
Java_dev_openstudio_pbx_PbxBridge_nativeHangup(JNIEnv*, jclass, jint channel) {
    PbxCore::instance().hangup(channel);
}

extern "C" JNIEXPORT jint JNICALL
Java_dev_openstudio_pbx_PbxBridge_nativePushDownlink(JNIEnv* env, jclass, jint channel, jshortArray pcm) {
    std::vector<int16_t> samples;
    int n = copyShorts(env, pcm, samples);
    if (n <= 0) return 0;
    return PbxCore::instance().pushDownlink(channel, samples.data(), n);
}

extern "C" JNIEXPORT jint JNICALL
Java_dev_openstudio_pbx_PbxBridge_nativeInjectUplink(JNIEnv* env, jclass, jint channel, jshortArray pcm) {
    std::vector<int16_t> samples;
    int n = copyShorts(env, pcm, samples);
    if (n <= 0) return 0;
    return PbxCore::instance().injectUplink(channel, samples.data(), n);
}

extern "C" JNIEXPORT jint JNICALL
Java_dev_openstudio_pbx_PbxBridge_nativePullUplink(JNIEnv* env, jclass, jint channel, jshortArray dst) {
    if (dst == nullptr) return 0;
    const jsize cap = env->GetArrayLength(dst);
    if (cap <= 0) return 0;
    std::vector<int16_t> samples(static_cast<size_t>(cap));
    int n = PbxCore::instance().pullUplink(channel, samples.data(), static_cast<int>(cap));
    if (n > 0) env->SetShortArrayRegion(dst, 0, n, reinterpret_cast<const jshort*>(samples.data()));
    return n;
}

extern "C" JNIEXPORT jstring JNICALL
Java_dev_openstudio_pbx_PbxBridge_nativePollEvent(JNIEnv* env, jclass) {
    return env->NewStringUTF(PbxCore::instance().pollEvent().c_str());
}

extern "C" JNIEXPORT jstring JNICALL
Java_dev_openstudio_pbx_PbxBridge_nativeLastError(JNIEnv* env, jclass) {
    return env->NewStringUTF(PbxCore::instance().lastError().c_str());
}

extern "C" JNIEXPORT jlong JNICALL
Java_dev_openstudio_audio_NativeDtmf_nativeCreate(JNIEnv*, jclass, jint sampleRate) {
    return reinterpret_cast<jlong>(new GoertzelDtmf(sampleRate));
}

extern "C" JNIEXPORT jint JNICALL
Java_dev_openstudio_audio_NativeDtmf_nativeProcess(JNIEnv* env, jclass, jlong handle, jshortArray pcm) {
    auto* detector = reinterpret_cast<GoertzelDtmf*>(handle);
    if (detector == nullptr) return 0;
    std::vector<int16_t> samples;
    int n = copyShorts(env, pcm, samples);
    if (n <= 0) return 0;
    return detector->process(samples.data(), n);
}

extern "C" JNIEXPORT void JNICALL
Java_dev_openstudio_audio_NativeDtmf_nativeDestroy(JNIEnv*, jclass, jlong handle) {
    delete reinterpret_cast<GoertzelDtmf*>(handle);
}
