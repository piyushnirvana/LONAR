#ifndef PHI3_MODEL_LOADER_H
#define PHI3_MODEL_LOADER_H

#include <memory>
#include <string>
#include <vector>

// Forward declarations for llama.cpp types
struct llama_model;
struct llama_context;

namespace phi3 {

/**
 * Configuration parameters optimized for mobile deployment
 */
struct MobileConfig {
  // Model file path
  std::string model_path;

  // Context parameters
  uint32_t n_ctx;           // Context size (tokens)
  uint32_t n_batch;         // Batch size for prompt processing
  uint32_t n_ubatch;        // Physical batch size for inference
  uint32_t n_threads;       // Number of threads
  uint32_t n_threads_batch; // Threads for batch processing

  // Memory optimizations
  bool use_mmap;  // Memory-map model file
  bool use_mlock; // Lock model in RAM
  bool low_vram;  // Low VRAM mode

  // Mobile-specific
  bool offload_kqv;      // Offload KQV cache
  uint32_t n_gpu_layers; // GPU layers (0 for CPU-only mobile)

  // Performance
  bool flash_attn;       // Flash attention
  float rope_freq_base;  // RoPE frequency base
  float rope_freq_scale; // RoPE frequency scale

  // Get default mobile-optimized configuration
  static MobileConfig get_default(const std::string &model_path);

  // Adapt configuration based on device capabilities
  static MobileConfig adapt_to_device(const std::string &model_path);
};

/**
 * Device information for runtime optimization
 */
struct DeviceInfo {
  size_t total_ram_mb;
  int cpu_cores;
  bool has_neon; // ARM NEON support
  bool has_gpu;

  static DeviceInfo detect();
};

/**
 * Model verification result
 */
struct VerificationResult {
  bool is_valid;
  bool is_q4km;
  size_t model_size_bytes;
  std::string model_name;
  std::string error_message;
  int n_layers;
};

/**
 * Main model loader class
 */
class ModelLoader {
public:
  ModelLoader();
  ~ModelLoader();

  // Disable copying
  ModelLoader(const ModelLoader &) = delete;
  ModelLoader &operator=(const ModelLoader &) = delete;

  /**
   * Verify model file before loading
   * @param model_path Path to the .gguf model file
   * @return Verification result with details
   */
  VerificationResult verify_model(const std::string &model_path);

  /**
   * Initialize model with given configuration
   * @param config Mobile configuration parameters
   * @return true if successful, false otherwise
   */
  bool initialize(const MobileConfig &config);

  /**
   * Check if model is loaded and ready
   */
  bool is_ready() const;

  /**
   * Get model pointer (for inference)
   */
  llama_model *get_model() const { return model_; }

  /**
   * Get context pointer (for inference)
   */
  llama_context *get_context() const { return ctx_; }

  /**
   * Get current configuration
   */
  const MobileConfig &get_config() const { return config_; }

  /**
   * Get initialization time in milliseconds
   */
  int64_t get_init_time_ms() const { return init_time_ms_; }

  /**
   * Get model memory usage in bytes
   */
  size_t get_memory_usage() const;

  /**
   * Print configuration summary to Android log
   */
  void print_config_summary() const;

private:
  llama_model *model_;
  llama_context *ctx_;
  MobileConfig config_;
  int64_t init_time_ms_;
  bool initialized_;

  void cleanup();
};

} // namespace phi3

#endif // PHI3_MODEL_LOADER_H
