#include <jni.h>

#include <cstring>
#include <string>

#include "engine/AudioEngine.h"
#include "engine/EngineLogger.h"
#include "io/WavFormat.h"

// JNI surface of com.cubaselive.mini.audio.NativeBridge. Every call is a thin forward; no policy here.

namespace {

using cl::AudioEngine;

AudioEngine* engineFrom(jlong handle) { return reinterpret_cast<AudioEngine*>(handle); }

std::string toString(JNIEnv* env, jstring s) {
  if (s == nullptr) return std::string();
  const char* chars = env->GetStringUTFChars(s, nullptr);
  if (chars == nullptr) return std::string();
  std::string out(chars);
  env->ReleaseStringUTFChars(s, chars);
  return out;
}

}  // namespace

#define JNI_FN(ret, name) extern "C" JNIEXPORT ret JNICALL Java_com_cubaselive_mini_audio_NativeBridge_##name

// ---- logging (no engine handle needed, usable before the engine exists) ----

JNI_FN(void, nInitLog)(JNIEnv* env, jobject, jstring path) {
  cl::EngineLogger::instance().init(toString(env, path));
}

JNI_FN(void, nLog)(JNIEnv* env, jobject, jint level, jstring tag, jstring message) {
  const int lv = level < 0 ? 0 : (level > 3 ? 3 : level);
  const std::string t = toString(env, tag);
  const std::string m = toString(env, message);
  cl::EngineLogger::instance().log(static_cast<cl::LogLevel>(lv), t.c_str(), "%s", m.c_str());
}

JNI_FN(void, nFlushLog)(JNIEnv*, jobject) { cl::EngineLogger::instance().flush(); }

// ---- lifecycle ----

JNI_FN(jlong, nCreate)(JNIEnv*, jobject) { return reinterpret_cast<jlong>(new AudioEngine()); }

JNI_FN(void, nDestroy)(JNIEnv*, jobject, jlong handle) { delete engineFrom(handle); }

JNI_FN(jint, nStart)(JNIEnv*, jobject, jlong handle, jint inputId, jint outputId, jint sampleRate, jboolean lowEnd,
                     jboolean commMic, jint presetMode) {
  cl::EngineConfig cfg;
  cfg.inputDeviceId = inputId;
  cfg.outputDeviceId = outputId;
  cfg.sampleRate = sampleRate > 0 ? sampleRate : 48000;
  cfg.lowEndMode = lowEnd == JNI_TRUE;
  cfg.inputIsCommunication = commMic == JNI_TRUE;
  cfg.inputPresetMode = presetMode;
  return engineFrom(handle)->start(cfg);
}

JNI_FN(void, nStop)(JNIEnv*, jobject, jlong handle) { engineFrom(handle)->stop(); }

JNI_FN(jstring, nLastError)(JNIEnv* env, jobject, jlong handle) {
  return env->NewStringUTF(engineFrom(handle)->lastError().c_str());
}

JNI_FN(void, nGetInfo)(JNIEnv* env, jobject, jlong handle, jdoubleArray out) {
  const jsize len = env->GetArrayLength(out);
  if (len < cl::info::kCount) return;
  double values[cl::info::kCount];
  engineFrom(handle)->fillInfo(values, cl::info::kCount);
  env->SetDoubleArrayRegion(out, 0, cl::info::kCount, values);
}

JNI_FN(void, nGetMeters)(JNIEnv* env, jobject, jlong handle, jfloatArray out) {
  if (env->GetArrayLength(out) < cl::EngineCore::kMeterCount) return;
  float values[cl::EngineCore::kMeterCount];
  engineFrom(handle)->core().readMeters(values);
  env->SetFloatArrayRegion(out, 0, cl::EngineCore::kMeterCount, values);
}

JNI_FN(void, nGetAnalysis)(JNIEnv* env, jobject, jlong handle, jfloatArray out) {
  if (env->GetArrayLength(out) < cl::EngineCore::kAnalysisCount) return;
  float values[cl::EngineCore::kAnalysisCount];
  engineFrom(handle)->core().readAnalysis(values);
  env->SetFloatArrayRegion(out, 0, cl::EngineCore::kAnalysisCount, values);
}

// ---- parameters ----

JNI_FN(void, nSetMixer)(JNIEnv*, jobject, jlong handle, jint id, jfloat value) {
  engineFrom(handle)->core().setMixerParam(id, value);
}

JNI_FN(void, nSetDspEnabled)(JNIEnv*, jobject, jlong handle, jint slot, jboolean enabled) {
  engineFrom(handle)->core().chain().setEnabled(slot, enabled == JNI_TRUE);
}

JNI_FN(void, nSetDspParam)(JNIEnv*, jobject, jlong handle, jint slot, jint param, jfloat value) {
  engineFrom(handle)->core().chain().setParam(slot, param, value);
}

JNI_FN(void, nSetFxParam)(JNIEnv*, jobject, jlong handle, jint fx, jint param, jfloat value) {
  engineFrom(handle)->core().setFxParam(fx, param, value);
}

JNI_FN(void, nSetLowEnd)(JNIEnv*, jobject, jlong handle, jboolean on) {
  engineFrom(handle)->core().setLowEndMode(on == JNI_TRUE);
}

// ---- round-trip latency probe ----

JNI_FN(jboolean, nStartProbe)(JNIEnv*, jobject, jlong handle) {
  AudioEngine* e = engineFrom(handle);
  if (!e->isRunning() || e->core().recorder().isRecording()) return JNI_FALSE;
  return e->core().startProbe() ? JNI_TRUE : JNI_FALSE;
}

JNI_FN(jint, nProbeState)(JNIEnv*, jobject, jlong handle) { return engineFrom(handle)->core().probeState(); }

// out[0]=status (0 ok, 1 no signal, 2 inconsistent, 3 too short), out[1]=lag ms, out[2]=lag frames, out[3]=confidence
JNI_FN(jboolean, nFinishProbe)(JNIEnv* env, jobject, jlong handle, jfloatArray out) {
  if (env->GetArrayLength(out) < 4) return JNI_FALSE;
  cl::probe::Result r;
  if (!engineFrom(handle)->core().finishProbe(&r)) return JNI_FALSE;
  const float values[4] = {static_cast<float>(r.status), r.lagMs, r.lagFrames, r.confidence};
  env->SetFloatArrayRegion(out, 0, 4, values);
  cl::EngineLogger::instance().log(cl::LogLevel::Info, "Probe", "Round-trip probe: status=%d lag=%.2f ms (%.0f frames) confidence=%.2f",
                                   r.status, static_cast<double>(r.lagMs), static_cast<double>(r.lagFrames),
                                   static_cast<double>(r.confidence));
  return JNI_TRUE;
}

// ---- sound effects ----

JNI_FN(void, nSfxTrigger)(JNIEnv*, jobject, jlong handle, jint slot, jfloat gain) {
  engineFrom(handle)->core().sfx().trigger(slot, gain);
}

JNI_FN(void, nSfxStopAll)(JNIEnv*, jobject, jlong handle) { engineFrom(handle)->core().sfx().stopAll(); }

JNI_FN(jboolean, nSfxLoad)(JNIEnv* env, jobject, jlong handle, jint slot, jfloatArray pcm, jint frames,
                           jint channels, jint sourceRate) {
  if (pcm == nullptr || frames <= 0 || channels < 1) return JNI_FALSE;
  if (static_cast<jlong>(env->GetArrayLength(pcm)) < static_cast<jlong>(frames) * channels) return JNI_FALSE;
  jfloat* data = static_cast<jfloat*>(env->GetPrimitiveArrayCritical(pcm, nullptr));
  if (data == nullptr) return JNI_FALSE;
  const bool ok = engineFrom(handle)->core().sfx().loadPcm(slot, data, frames, channels, sourceRate);
  env->ReleasePrimitiveArrayCritical(pcm, data, JNI_ABORT);
  return ok ? JNI_TRUE : JNI_FALSE;
}

// ---- backing track (interleaved stereo float) ----

JNI_FN(jint, nPushBacking)(JNIEnv* env, jobject, jlong handle, jfloatArray pcm, jint frames) {
  if (pcm == nullptr || frames <= 0) return 0;
  if (env->GetArrayLength(pcm) < frames * 2) return 0;
  jfloat* data = static_cast<jfloat*>(env->GetPrimitiveArrayCritical(pcm, nullptr));
  if (data == nullptr) return 0;
  const size_t accepted = engineFrom(handle)->core().pushBacking(data, static_cast<size_t>(frames));
  env->ReleasePrimitiveArrayCritical(pcm, data, JNI_ABORT);
  return static_cast<jint>(accepted);
}

JNI_FN(void, nSetRecordOffset)(JNIEnv*, jobject, jlong handle, jint frames) {
  engineFrom(handle)->core().setRecordOffsetFrames(frames);
}

// ---- recording ----

JNI_FN(jint, nRecStart)(JNIEnv* env, jobject, jlong handle, jstring path, jint bitsPerSample) {
  AudioEngine* e = engineFrom(handle);
  if (!e->isRunning()) return cl::Recorder::kBadArgs;
  cl::WavSampleFormat fmt = cl::WavSampleFormat::kPcm16;
  if (bitsPerSample == 24) fmt = cl::WavSampleFormat::kPcm24;
  if (bitsPerSample == 32) fmt = cl::WavSampleFormat::kFloat32;
  const std::string p = toString(env, path);
  const int rc = e->core().recorder().start(p, static_cast<int>(e->core().sampleRate()), fmt);
  cl::EngineLogger::instance().log(rc == 0 ? cl::LogLevel::Info : cl::LogLevel::Error, "Recorder",
                                   "Start recording %s (%d-bit) -> %d", p.c_str(), bitsPerSample, rc);
  return rc;
}

JNI_FN(jlong, nRecStop)(JNIEnv*, jobject, jlong handle) {
  cl::Recorder& rec = engineFrom(handle)->core().recorder();
  const bool hadError = rec.hadWriteError();
  const int64_t dropped = rec.framesDropped();
  const int64_t frames = rec.stop();
  cl::EngineLogger::instance().log(hadError || dropped > 0 ? cl::LogLevel::Warn : cl::LogLevel::Info, "Recorder",
                                   "Stop recording: %lld frames written, %lld dropped, writeError=%d",
                                   static_cast<long long>(frames), static_cast<long long>(dropped), hadError ? 1 : 0);
  return static_cast<jlong>(frames);
}
