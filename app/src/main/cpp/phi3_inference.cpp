#include "phi3_inference.h"
#include "llama.h"
#include <algorithm>
#include <android/log.h>
#include <cmath>
#include <random>
#include <thread>
#include <chrono>

#define LOG_TAG "Phi3Inference"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)
#define LOGW(...) __android_log_print(ANDROID_LOG_WARN, LOG_TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)
#define LOGD(...) __android_log_print(ANDROID_LOG_DEBUG, LOG_TAG, __VA_ARGS__)

namespace phi3 {

// ===== GenerationParams =====

GenerationParams GenerationParams::get_default() {
  GenerationParams params;
  params.max_tokens = 64;      // Short responses for speed
  params.temperature = 0.1f;   // Near-greedy for faster sampling
  params.top_p = 0.9f;
  params.top_k = 20;           // Smaller top-k for speed
  params.repeat_penalty = 1.1f;
  params.n_threads = 8;        // More threads
  params.stream = true;
  return params;
}

// ===== JNITokenCallback =====

JNITokenCallback::JNITokenCallback(JNIEnv *env, jobject callback_obj)
    : jvm_(nullptr), callback_ref_(nullptr), on_token_method_(nullptr),
      destroyed_(false), active_calls_(0) {

  if (!callback_obj) {
    LOGE("Callback object is null");
    return;
  }

  // Get JavaVM - this is thread-safe and valid for the lifetime of the app
  if (env->GetJavaVM(&jvm_) != JNI_OK) {
    LOGE("Failed to get JavaVM");
    return;
  }

  // Create global reference to callback object
  // This prevents the object from being garbage collected
  callback_ref_ = env->NewGlobalRef(callback_obj);
  if (!callback_ref_) {
    LOGE("Failed to create global reference");
    jvm_ = nullptr;
    return;
  }

  // Get callback class and method
  jclass callback_class = env->GetObjectClass(callback_obj);
  if (!callback_class) {
    LOGE("Failed to get callback class");
    env->DeleteGlobalRef(callback_ref_);
    callback_ref_ = nullptr;
    jvm_ = nullptr;
    return;
  }

  // Find onToken method: void onToken(String token, boolean isComplete)
  on_token_method_ =
      env->GetMethodID(callback_class, "onToken", "(Ljava/lang/String;Z)V");

  env->DeleteLocalRef(callback_class);

  if (!on_token_method_) {
    LOGE("Failed to find onToken method");
    env->DeleteGlobalRef(callback_ref_);
    callback_ref_ = nullptr;
    jvm_ = nullptr;
    return;
  }

  LOGI("JNI callback initialized successfully");
}

void JNITokenCallback::invalidate() {
  destroyed_.store(true);
  
  // Wait for any active calls to complete (with timeout)
  int wait_count = 0;
  while (active_calls_.load() > 0 && wait_count < 100) {
    // Brief sleep to avoid busy spinning
    std::this_thread::sleep_for(std::chrono::milliseconds(1));
    wait_count++;
  }
  
  if (active_calls_.load() > 0) {
    LOGW("Callback invalidated with %d active calls remaining", active_calls_.load());
  }
}

JNITokenCallback::~JNITokenCallback() {
  // Mark as destroyed and wait for active calls
  invalidate();
  
  // Clean up global reference - but be very careful about thread state
  if (callback_ref_ && jvm_) {
    JNIEnv *env = nullptr;
    
    // Check if we're already attached to a thread
    jint result = jvm_->GetEnv((void**)&env, JNI_VERSION_1_6);
    
    if (result == JNI_OK && env != nullptr) {
      // Already attached to a thread, safe to delete global ref
      env->DeleteGlobalRef(callback_ref_);
      LOGI("JNI callback destroyed - global ref deleted");
    } else {
      // Thread not attached - do NOT try to attach in destructor
      // This can cause crashes. Just leak the global ref - it will be
      // cleaned up when the app process exits anyway.
      LOGW("JNI callback destroyed - leaking global ref (thread detached)");
    }
    
    callback_ref_ = nullptr;
  }
}

void JNITokenCallback::on_token(const std::string &token, bool is_complete) {
  // Early exit if destroyed
  if (destroyed_.load()) {
    return;
  }
  
  // Quick validity check before incrementing
  if (!callback_ref_ || !jvm_ || !on_token_method_) {
    return;
  }
  
  // Increment active call count
  active_calls_.fetch_add(1);
  
  // Double-check after incrementing
  if (destroyed_.load()) {
    active_calls_.fetch_sub(1);
    return;
  }

  JNIEnv *env = nullptr;
  bool need_detach = false;

  // Get or attach to JNI environment
  jint result = jvm_->GetEnv((void **)&env, JNI_VERSION_1_6);
  
  if (result == JNI_EDETACHED) {
    // Thread not attached - attach it
    JavaVMAttachArgs args;
    args.version = JNI_VERSION_1_6;
    args.name = "TokenCallback";
    args.group = nullptr;
    
    if (jvm_->AttachCurrentThread(&env, &args) == JNI_OK) {
      need_detach = true;
    } else {
      LOGE("Failed to attach thread for callback");
      active_calls_.fetch_sub(1);
      return;
    }
  } else if (result != JNI_OK || env == nullptr) {
    LOGE("Failed to get JNI environment: %d", result);
    active_calls_.fetch_sub(1);
    return;
  }

  // Final check before JNI call
  if (destroyed_.load() || !callback_ref_) {
    if (need_detach) {
      jvm_->DetachCurrentThread();
    }
    active_calls_.fetch_sub(1);
    return;
  }

  // Convert token to jstring
  jstring jtoken = env->NewStringUTF(token.c_str());
  if (jtoken) {
    // Call Kotlin callback
    env->CallVoidMethod(callback_ref_, on_token_method_, jtoken,
                        (jboolean)is_complete);

    // Check for exceptions
    if (env->ExceptionCheck()) {
      env->ExceptionClear();
    }
    
    env->DeleteLocalRef(jtoken);
  }

  // Only detach if we attached this thread
  if (need_detach) {
    jvm_->DetachCurrentThread();
  }
  
  active_calls_.fetch_sub(1);
}

// ===== InferenceEngine =====

InferenceEngine::InferenceEngine(ModelLoader *model_loader)
    : model_loader_(model_loader), is_generating_(false), should_stop_(false) {

  if (!model_loader_ || !model_loader_->is_ready()) {
    LOGE("Model loader not ready");
  }
}

InferenceEngine::~InferenceEngine() { stop_generation(); }

std::vector<int> InferenceEngine::tokenize(const std::string &text,
                                           bool add_bos) {
  if (!model_loader_ || !model_loader_->is_ready()) {
    LOGE("Model not ready for tokenization");
    return {};
  }

  auto model = model_loader_->get_model();
  auto vocab = llama_model_get_vocab(model);
  int n_tokens = text.length() + (add_bos ? 1 : 0) + 1; // Estimate
  std::vector<llama_token> tokens(n_tokens);

  int actual_tokens = llama_tokenize(vocab, text.c_str(), text.length(),
                                     tokens.data(), tokens.size(), add_bos,
                                     false // special tokens
  );

  if (actual_tokens < 0) {
    tokens.resize(-actual_tokens);
    actual_tokens =
        llama_tokenize(vocab, text.c_str(), text.length(), tokens.data(),
                       tokens.size(), add_bos, false);
  }

  tokens.resize(actual_tokens);
  return std::vector<int>(tokens.begin(), tokens.end());
}

std::string InferenceEngine::detokenize(int token_id) {
  if (!model_loader_ || !model_loader_->is_ready()) {
    return "";
  }

  auto model = model_loader_->get_model();
  auto vocab = llama_model_get_vocab(model);

  // Get token text
  char buf[256];
  int len = llama_token_to_piece(vocab, token_id, buf, sizeof(buf), 0, false);

  if (len < 0) {
    return "";
  }

  return std::string(buf, len);
}

int InferenceEngine::sample_token(float *logits, int n_vocab,
                                  const GenerationParams &params) {
  // Fast path: greedy sampling for very low temperature
  if (params.temperature < 0.2f) {
    int best_id = 0;
    float best_logit = logits[0];
    for (int i = 1; i < n_vocab; i++) {
      if (logits[i] > best_logit) {
        best_logit = logits[i];
        best_id = i;
      }
    }
    return best_id;
  }

  // Full sampling for higher temperatures
  std::vector<std::pair<float, int>> logits_id;
  logits_id.reserve(n_vocab);

  for (int i = 0; i < n_vocab; i++) {
    logits_id.push_back({logits[i], i});
  }

  // Temperature scaling
  for (auto &pair : logits_id) {
    pair.first /= params.temperature;
  }

  // Softmax
  float max_logit = logits_id[0].first;
  for (const auto &pair : logits_id) {
    max_logit = std::max(max_logit, pair.first);
  }

  float sum = 0.0f;
  for (auto &pair : logits_id) {
    pair.first = std::exp(pair.first - max_logit);
    sum += pair.first;
  }

  for (auto &pair : logits_id) {
    pair.first /= sum;
  }

  // Sort by probability (descending)
  std::sort(logits_id.begin(), logits_id.end(),
            [](const auto &a, const auto &b) { return a.first > b.first; });

  // Top-k filtering
  if (params.top_k > 0 && params.top_k < n_vocab) {
    logits_id.resize(params.top_k);
  }

  // Top-p (nucleus) sampling
  if (params.top_p < 1.0f) {
    float cumsum = 0.0f;
    size_t last_idx = 0;
    for (size_t i = 0; i < logits_id.size(); i++) {
      cumsum += logits_id[i].first;
      last_idx = i;
      if (cumsum >= params.top_p) {
        break;
      }
    }
    logits_id.resize(last_idx + 1);
  }

  // Sample from remaining tokens
  std::random_device rd;
  std::mt19937 gen(rd());
  std::uniform_real_distribution<float> dis(0.0f, 1.0f);

  float r = dis(gen);
  float cumsum = 0.0f;

  for (const auto &pair : logits_id) {
    cumsum += pair.first;
    if (cumsum >= r) {
      return pair.second;
    }
  }

  return logits_id[0].second;
}

std::string InferenceEngine::generate(const std::string &prompt,
                                      const GenerationParams &params,
                                      TokenCallback callback) {
  if (!model_loader_ || !model_loader_->is_ready()) {
    LOGE("Model not ready");
    return "";
  }

  // Reset state for new generation
  if (is_generating_) {
    LOGW("Previous generation still marked as running, resetting state");
    is_generating_ = false;
  }

  is_generating_ = true;
  should_stop_ = false;

  LOGI("Starting generation with prompt length: %zu", prompt.length());

  auto model = model_loader_->get_model();
  auto ctx = model_loader_->get_context();

  // Clear KV cache before new generation to reset model state
  llama_memory_clear(llama_get_memory(ctx), true);

  // Tokenize prompt
  auto tokens = tokenize(prompt, true);
  LOGI("Prompt tokens: %zu", tokens.size());

  if (tokens.empty()) {
    LOGE("Failed to tokenize prompt");
    is_generating_ = false;
    return "";
  }

  // Evaluate prompt
  llama_batch batch = llama_batch_init(tokens.size(), 0, 1);

  // Manually add tokens to batch
  for (size_t i = 0; i < tokens.size(); i++) {
    batch.token[i] = tokens[i];
    batch.pos[i] = i;
    batch.n_seq_id[i] = 1;
    batch.seq_id[i][0] = 0;
    batch.logits[i] = false;
  }
  batch.n_tokens = tokens.size();

  batch.logits[batch.n_tokens - 1] = true; // Only last token needs logits

  if (llama_decode(ctx, batch) != 0) {
    LOGE("Failed to decode prompt");
    llama_batch_free(batch);
    is_generating_ = false;
    return "";
  }

  std::string generated_text;
  int n_cur = tokens.size();
  auto vocab = llama_model_get_vocab(model);
  int n_vocab = llama_vocab_n_tokens(vocab);

  // Generate tokens
  for (int i = 0; i < params.max_tokens && !should_stop_; i++) {
    // Get logits
    float *logits = llama_get_logits_ith(ctx, batch.n_tokens - 1);

    // Sample next token
    int next_token = sample_token(logits, n_vocab, params);

    // Check for EOS
    if (next_token == llama_vocab_eos(vocab)) {
      LOGI("Generated EOS token");
      break;
    }

    // Detokenize
    std::string token_text = detokenize(next_token);
    generated_text += token_text;

    // Stream callback - wrapped in try/catch for safety
    if (callback && !should_stop_) {
      try {
        callback(token_text, false);
      } catch (const std::exception& e) {
        LOGE("Callback exception: %s", e.what());
        should_stop_ = true;
        break;
      } catch (...) {
        LOGE("Unknown callback exception");
        should_stop_ = true;
        break;
      }
    }

    // Check again after callback (user may have requested stop)
    if (should_stop_) {
      LOGI("Generation stopped by user");
      break;
    }

    LOGD("Token %d: %s", i, token_text.c_str());

    // Prepare next batch - manually clear and add
    batch.n_tokens = 1;
    batch.token[0] = next_token;
    batch.pos[0] = n_cur++;
    batch.n_seq_id[0] = 1;
    batch.seq_id[0][0] = 0;
    batch.logits[0] = true;

    // Decode
    if (llama_decode(ctx, batch) != 0) {
      LOGE("Failed to decode token at position %d", i);
      break;
    }
  }

  // Final callback - only if not stopped abruptly
  if (callback && !should_stop_) {
    try {
      callback("", true); // Signal completion
    } catch (...) {
      LOGE("Final callback exception");
    }
  }

  llama_batch_free(batch);
  is_generating_ = false;

  LOGI("Generation complete. Generated %zu characters",
       generated_text.length());

  return generated_text;
}

std::string
InferenceEngine::generate_with_jni_callback(const std::string &prompt,
                                            const GenerationParams &params,
                                            JNITokenCallback *jni_callback) {
  // Create a safe wrapper that checks callback validity before each use
  TokenCallback cpp_callback = nullptr;

  if (jni_callback && jni_callback->is_valid()) {
    // Capture by pointer - the callback must remain valid for the duration
    cpp_callback = [jni_callback](const std::string &token, bool is_complete) {
      // Always check validity before calling
      if (jni_callback && jni_callback->is_valid()) {
        jni_callback->on_token(token, is_complete);
      }
    };
  }

  std::string result = generate(prompt, params, cpp_callback);
  
  // Explicitly invalidate callback before returning
  // This ensures no more callbacks after generate() returns
  if (jni_callback) {
    jni_callback->invalidate();
  }
  
  return result;
}

void InferenceEngine::stop_generation() { 
  should_stop_ = true;
  // Also reset is_generating_ to allow new generations
  is_generating_ = false;
}

} // namespace phi3
