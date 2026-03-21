/**
 * Piper TTS Native Bridge
 *
 * This file provides JNI bindings for Piper text-to-speech synthesis.
 *
 * Note: Full Piper integration requires:
 * 1. Building piper-phonemize library
 * 2. Building onnxruntime for Android
 * 3. Espeak-ng data files
 *
 * For a simpler initial implementation, we provide a stub that uses
 * Android's native TTS as a fallback. The full Piper integration can
 * be added later following the piper-android project structure.
 */

#include <android/log.h>
#include <jni.h>
#include <memory>
#include <string>
#include <vector>

#define LOG_TAG "PiperTTS"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)
#define LOGD(...) __android_log_print(ANDROID_LOG_DEBUG, LOG_TAG, __VA_ARGS__)

// Forward declaration - will be implemented when full Piper is integrated
class PiperEngine {
public:
  bool initialize(const std::string &modelPath, const std::string &configPath);
  std::vector<int16_t> synthesize(const std::string &text);
  void release();
  bool isReady() const;

private:
  bool initialized_ = false;
  std::string modelPath_;
  std::string configPath_;
};

// Global engine instance
static std::unique_ptr<PiperEngine> g_engine;

bool PiperEngine::initialize(const std::string &modelPath,
                             const std::string &configPath) {
  LOGI("Initializing Piper with model: %s", modelPath.c_str());

  modelPath_ = modelPath;
  configPath_ = configPath;

  // TODO: Full implementation requires:
  // 1. Load ONNX model using onnxruntime
  // 2. Initialize piper-phonemize for text processing
  // 3. Configure espeak-ng for phoneme generation

  // For now, mark as not initialized - the Kotlin layer will fall back to
  // Android TTS
  initialized_ = false;

  LOGI("Piper stub initialized - using Android TTS fallback");
  return false; // Return false to signal fallback should be used
}

std::vector<int16_t> PiperEngine::synthesize(const std::string &text) {
  if (!initialized_) {
    LOGE("Engine not initialized");
    return {};
  }

  // TODO: Implement full synthesis:
  // 1. Convert text to phonemes using piper-phonemize
  // 2. Run ONNX model inference
  // 3. Return generated audio samples

  return {};
}

void PiperEngine::release() {
  LOGI("Releasing Piper engine");
  initialized_ = false;
}

bool PiperEngine::isReady() const { return initialized_; }

extern "C" {

JNIEXPORT jboolean JNICALL
Java_com_piyusharyan_lonar_112_PiperTTS_nativeInitialize(JNIEnv *env,
                                                         jobject /* this */,
                                                         jstring modelPath,
                                                         jstring configPath) {

  const char *modelPathStr = env->GetStringUTFChars(modelPath, nullptr);
  const char *configPathStr = env->GetStringUTFChars(configPath, nullptr);

  LOGI("nativeInitialize called");
  LOGI("Model path: %s", modelPathStr);
  LOGI("Config path: %s", configPathStr);

  g_engine = std::make_unique<PiperEngine>();
  bool success = g_engine->initialize(modelPathStr, configPathStr);

  env->ReleaseStringUTFChars(modelPath, modelPathStr);
  env->ReleaseStringUTFChars(configPath, configPathStr);

  return success ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jshortArray JNICALL
Java_com_piyusharyan_lonar_112_PiperTTS_nativeSynthesize(JNIEnv *env,
                                                         jobject /* this */,
                                                         jstring text) {

  if (!g_engine || !g_engine->isReady()) {
    LOGE("Engine not ready");
    return nullptr;
  }

  const char *textStr = env->GetStringUTFChars(text, nullptr);
  LOGD("Synthesizing: %s", textStr);

  std::vector<int16_t> audio = g_engine->synthesize(textStr);

  env->ReleaseStringUTFChars(text, textStr);

  if (audio.empty()) {
    LOGE("Synthesis returned empty audio");
    return nullptr;
  }

  // Create Java short array
  jshortArray result = env->NewShortArray(static_cast<jsize>(audio.size()));
  if (result == nullptr) {
    LOGE("Failed to allocate short array");
    return nullptr;
  }

  env->SetShortArrayRegion(result, 0, static_cast<jsize>(audio.size()),
                           audio.data());

  LOGI("Synthesized %zu samples", audio.size());
  return result;
}

JNIEXPORT void JNICALL Java_com_piyusharyan_lonar_112_PiperTTS_nativeRelease(
    JNIEnv *env, jobject /* this */) {

  LOGI("nativeRelease called");

  if (g_engine) {
    g_engine->release();
    g_engine.reset();
  }
}

JNIEXPORT jboolean JNICALL
Java_com_piyusharyan_lonar_112_PiperTTS_nativeIsReady(JNIEnv *env,
                                                      jobject /* this */) {

  return (g_engine && g_engine->isReady()) ? JNI_TRUE : JNI_FALSE;
}

} // extern "C"
