#include "phi3_inference.h"
#include "phi3_model_loader.h"
#include "phi3_prompt_formatter.h"
#include <android/log.h>
#include <jni.h>
#include <memory>
#include <string>

#define LOG_TAG "NativeLib"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

// Global instances
static std::unique_ptr<phi3::ModelLoader> g_model_loader;
static std::unique_ptr<phi3::InferenceEngine> g_inference_engine;

// Helper function to convert jstring to std::string
std::string jstring_to_string(JNIEnv *env, jstring jstr) {
  if (!jstr)
    return "";
  const char *chars = env->GetStringUTFChars(jstr, nullptr);
  std::string result(chars);
  env->ReleaseStringUTFChars(jstr, chars);
  return result;
}

extern "C" {

/**
 * Verify model quantization format
 * Returns JSON string with verification results
 */
JNIEXPORT jstring JNICALL Java_com_piyusharyan_lonar_112_LLMEngine_verifyModel(
    JNIEnv *env, jobject /* this */, jstring model_path) {

  std::string path = jstring_to_string(env, model_path);
  LOGI("Verifying model: %s", path.c_str());

  if (!g_model_loader) {
    g_model_loader = std::make_unique<phi3::ModelLoader>();
  }

  auto result = g_model_loader->verify_model(path);

  // Build JSON response
  std::string json = "{";
  json +=
      "\"isValid\":" + std::string(result.is_valid ? "true" : "false") + ",";
  json += "\"isQ4KM\":" + std::string(result.is_q4km ? "true" : "false") + ",";
  json += "\"modelSizeMB\":" +
          std::to_string(result.model_size_bytes / (1024.0 * 1024.0)) + ",";
  json += "\"modelName\":\"" + result.model_name + "\",";
  json += "\"layers\":" + std::to_string(result.n_layers) + ",";
  json += "\"error\":\"" + result.error_message + "\"";
  json += "}";

  return env->NewStringUTF(json.c_str());
}

/**
 * Initialize model with mobile-optimized parameters
 * Returns true if successful
 */
JNIEXPORT jboolean JNICALL
Java_com_piyusharyan_lonar_112_LLMEngine_initializeModel(JNIEnv *env,
                                                        jobject /* this */,
                                                        jstring model_path) {

  std::string path = jstring_to_string(env, model_path);
  LOGI("Initializing model: %s", path.c_str());

  if (!g_model_loader) {
    g_model_loader = std::make_unique<phi3::ModelLoader>();
  }

  // Get device-adapted configuration
  auto config = phi3::MobileConfig::adapt_to_device(path);

  bool success = g_model_loader->initialize(config);

  return success ? JNI_TRUE : JNI_FALSE;
}

/**
 * Initialize model with custom parameters
 */
JNIEXPORT jboolean JNICALL
Java_com_piyusharyan_lonar_112_LLMEngine_initializeModelWithConfig(
    JNIEnv *env, jobject /* this */, jstring model_path, jint n_ctx,
    jint n_threads, jint n_batch) {

  try {
    std::string path = jstring_to_string(env, model_path);
    LOGI("Initializing model with custom config: %s", path.c_str());
    LOGI("Config: n_ctx=%d, n_threads=%d, n_batch=%d", n_ctx, n_threads, n_batch);

    if (!g_model_loader) {
      g_model_loader = std::make_unique<phi3::ModelLoader>();
    }

    // Create custom configuration optimized for mobile
    auto config = phi3::MobileConfig::get_default(path);
    
    // Override with passed parameters - maximize performance
    config.n_ctx = (n_ctx > 0 && n_ctx <= 4096) ? static_cast<uint32_t>(n_ctx) : 512;
    config.n_threads = (n_threads > 0 && n_threads <= 16) ? static_cast<uint32_t>(n_threads) : 4;
    config.n_batch = (n_batch > 0 && n_batch <= 512) ? static_cast<uint32_t>(n_batch) : 512;
    config.n_ubatch = config.n_batch;  // Match batch size for better throughput
    config.n_threads_batch = config.n_threads;
    
    // Memory settings for mobile - speed focused
    config.use_mmap = true;
    config.use_mlock = false;
    config.flash_attn = false;
    config.offload_kqv = false;
    config.n_gpu_layers = 0;

    LOGI("Final config: n_ctx=%d, n_threads=%d, n_batch=%d", config.n_ctx, config.n_threads, config.n_batch);

    bool success = g_model_loader->initialize(config);
    
    LOGI("Initialization result: %s", success ? "SUCCESS" : "FAILED");

    return success ? JNI_TRUE : JNI_FALSE;
  } catch (const std::exception& e) {
    LOGE("Exception during initialization: %s", e.what());
    return JNI_FALSE;
  } catch (...) {
    LOGE("Unknown exception during initialization");
    return JNI_FALSE;
  }
}

/**
 * Check if model is ready for inference
 */
JNIEXPORT jboolean JNICALL Java_com_piyusharyan_lonar_112_LLMEngine_isModelReady(
    JNIEnv *env, jobject /* this */) {

  if (!g_model_loader) {
    return JNI_FALSE;
  }

  return g_model_loader->is_ready() ? JNI_TRUE : JNI_FALSE;
}

/**
 * Get model status information
 * Returns JSON string with model info
 */
JNIEXPORT jstring JNICALL
Java_com_piyusharyan_lonar_112_LLMEngine_getModelStatus(JNIEnv *env,
                                                       jobject /* this */) {

  if (!g_model_loader || !g_model_loader->is_ready()) {
    return env->NewStringUTF("{\"ready\":false}");
  }

  auto config = g_model_loader->get_config();
  auto model = g_model_loader->get_model();

  std::string json = "{";
  json += "\"ready\":true,";
  json +=
      "\"initTimeMs\":" + std::to_string(g_model_loader->get_init_time_ms()) +
      ",";
  json +=
      "\"memoryUsageMB\":" +
      std::to_string(g_model_loader->get_memory_usage() / (1024.0 * 1024.0)) +
      ",";
  json += "\"nCtx\":" + std::to_string(config.n_ctx) + ",";
  json += "\"nThreads\":" + std::to_string(config.n_threads) + ",";
  json += "\"nBatch\":" + std::to_string(config.n_batch) + ",";
  json +=
      "\"flashAttention\":" + std::string(config.flash_attn ? "true" : "false");
  json += "}";

  return env->NewStringUTF(json.c_str());
}

/**
 * Get device capabilities
 * Returns JSON string with device info
 */
JNIEXPORT jstring JNICALL Java_com_piyusharyan_lonar_112_LLMEngine_getDeviceInfo(
    JNIEnv *env, jobject /* this */) {

  auto device = phi3::DeviceInfo::detect();

  std::string json = "{";
  json += "\"cpuCores\":" + std::to_string(device.cpu_cores) + ",";
  json += "\"totalRamMB\":" + std::to_string(device.total_ram_mb) + ",";
  json +=
      "\"hasNeon\":" + std::string(device.has_neon ? "true" : "false") + ",";
  json += "\"hasGpu\":" + std::string(device.has_gpu ? "true" : "false");
  json += "}";

  return env->NewStringUTF(json.c_str());
}

/**
 * Cleanup and release model resources
 */
JNIEXPORT void JNICALL Java_com_piyusharyan_lonar_112_LLMEngine_releaseModel(
    JNIEnv *env, jobject /* this */) {

  LOGI("Releasing model resources");
  g_inference_engine.reset();
  g_model_loader.reset();
}

/**
 * Format prompt using Phi-3 template
 */
JNIEXPORT jstring JNICALL Java_com_piyusharyan_lonar_112_LLMEngine_formatPrompt(
    JNIEnv *env, jobject /* this */, jstring system_prompt,
    jstring user_message) {

  std::string sys = jstring_to_string(env, system_prompt);
  std::string user = jstring_to_string(env, user_message);

  std::string formatted = phi3::PromptFormatter::create_prompt(sys, user);

  return env->NewStringUTF(formatted.c_str());
}

/**
 * Generate text with streaming callback
 * Streams tokens live to Kotlin via callback
 */
JNIEXPORT jstring JNICALL
Java_com_piyusharyan_lonar_112_LLMEngine_generateStreaming(
    JNIEnv *env, jobject /* this */, jstring prompt, jint max_tokens,
    jfloat temperature, jint n_threads, jobject callback) {

  if (!g_model_loader || !g_model_loader->is_ready()) {
    LOGE("Model not ready for generation");
    return env->NewStringUTF("");
  }

  // Create inference engine if needed
  if (!g_inference_engine) {
    g_inference_engine =
        std::make_unique<phi3::InferenceEngine>(g_model_loader.get());
    LOGI("Inference engine created");
  }

  // Convert parameters
  std::string prompt_str = jstring_to_string(env, prompt);

  // Set generation parameters
  phi3::GenerationParams params = phi3::GenerationParams::get_default();
  params.max_tokens = max_tokens;
  params.temperature = temperature;
  params.n_threads = n_threads;
  params.stream = true;

  LOGI("Starting streaming generation: max_tokens=%d, temp=%.2f, threads=%d",
       max_tokens, temperature, n_threads);

  // Create JNI callback wrapper
  std::unique_ptr<phi3::JNITokenCallback> jni_callback;
  if (callback) {
    jni_callback = std::make_unique<phi3::JNITokenCallback>(env, callback);
    if (!jni_callback->is_valid()) {
      LOGE("Failed to create JNI callback");
      jni_callback.reset();
    }
  }

  // Generate with streaming
  std::string result = g_inference_engine->generate_with_jni_callback(
      prompt_str, params, jni_callback.get());

  LOGI("Generation complete, result length: %zu", result.length());

  return env->NewStringUTF(result.c_str());
}

/**
 * Stop ongoing generation
 */
JNIEXPORT void JNICALL Java_com_piyusharyan_lonar_112_LLMEngine_stopGeneration(
    JNIEnv *env, jobject /* this */) {

  if (g_inference_engine) {
    LOGI("Stopping generation");
    g_inference_engine->stop_generation();
  }
}

/**
 * Check if currently generating
 */
JNIEXPORT jboolean JNICALL Java_com_piyusharyan_lonar_112_LLMEngine_isGenerating(
    JNIEnv *env, jobject /* this */) {

  if (!g_inference_engine) {
    return JNI_FALSE;
  }

  return g_inference_engine->is_generating() ? JNI_TRUE : JNI_FALSE;
}

/**
 * Test function to verify NDK is working
 */
JNIEXPORT jstring JNICALL Java_com_piyusharyan_lonar_112_LLMEngine_testNDK(
    JNIEnv *env, jobject /* this */) {

  return env->NewStringUTF("NDK bridge working ✅");
}

} // extern "C"
