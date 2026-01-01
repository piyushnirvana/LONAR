#ifndef PHI3_INFERENCE_H
#define PHI3_INFERENCE_H

#include "phi3_model_loader.h"
#include "phi3_prompt_formatter.h"
#include <functional>
#include <jni.h>
#include <string>
#include <vector>
#include <atomic>

namespace phi3 {

/**
 * Token streaming callback type
 * Parameters: token text, is_complete
 */
using TokenCallback =
    std::function<void(const std::string &token, bool is_complete)>;

/**
 * Generation parameters
 */
struct GenerationParams {
  int max_tokens = 512;
  float temperature = 0.7f;
  float top_p = 0.9f;
  float top_k = 40;
  float repeat_penalty = 1.1f;
  int n_threads = 4;
  bool stream = true;

  static GenerationParams get_default();
};

/**
 * JNI callback wrapper for streaming tokens back to Kotlin
 * Thread-safe implementation with proper lifecycle management
 */
class JNITokenCallback {
public:
  JNITokenCallback(JNIEnv *env, jobject callback_obj);
  ~JNITokenCallback();

  // Non-copyable
  JNITokenCallback(const JNITokenCallback&) = delete;
  JNITokenCallback& operator=(const JNITokenCallback&) = delete;

  /**
   * Send token to Kotlin callback (thread-safe)
   */
  void on_token(const std::string &token, bool is_complete);

  /**
   * Check if callback is valid
   */
  bool is_valid() const { return callback_ref_ != nullptr && !destroyed_.load(); }
  
  /**
   * Mark callback as no longer in use (call before destruction)
   */
  void invalidate();

private:
  JavaVM *jvm_;
  jobject callback_ref_; // Global reference
  jmethodID on_token_method_;
  std::atomic<bool> destroyed_{false};
  std::atomic<int> active_calls_{0};
};

/**
 * Inference engine for Phi-3
 */
class InferenceEngine {
public:
  InferenceEngine(ModelLoader *model_loader);
  ~InferenceEngine();

  /**
   * Generate text with streaming callback
   * @param prompt Formatted prompt (use PromptFormatter)
   * @param params Generation parameters
   * @param callback Token callback for streaming
   * @return Final generated text
   */
  std::string generate(const std::string &prompt,
                       const GenerationParams &params,
                       TokenCallback callback = nullptr);

  /**
   * Generate with JNI callback (for Kotlin)
   */
  std::string generate_with_jni_callback(const std::string &prompt,
                                         const GenerationParams &params,
                                         JNITokenCallback *jni_callback);

  /**
   * Stop ongoing generation
   */
  void stop_generation();

  /**
   * Check if currently generating
   */
  bool is_generating() const { return is_generating_; }

private:
  ModelLoader *model_loader_;
  bool is_generating_;
  bool should_stop_;

  // Tokenize prompt
  std::vector<int> tokenize(const std::string &text, bool add_bos = true);

  // Detokenize single token
  std::string detokenize(int token_id);

  // Sample next token
  int sample_token(float *logits, int n_vocab, const GenerationParams &params);
};

} // namespace phi3

#endif // PHI3_INFERENCE_H
