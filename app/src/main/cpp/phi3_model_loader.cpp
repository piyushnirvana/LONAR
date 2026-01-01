#include "phi3_model_loader.h"
#include "llama.h"
#include <android/log.h>
#include <chrono>
#include <sys/sysinfo.h>
#include <thread>
#include <unistd.h>

#define LOG_TAG "Phi3ModelLoader"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)
#define LOGW(...) __android_log_print(ANDROID_LOG_WARN, LOG_TAG, __VA_ARGS__)

namespace phi3 {

// ===== DeviceInfo Implementation =====

DeviceInfo DeviceInfo::detect() {
  DeviceInfo info;

  // Detect CPU cores
  info.cpu_cores = static_cast<int>(std::thread::hardware_concurrency());
  if (info.cpu_cores == 0) {
    info.cpu_cores = 4; // Default fallback
  }

  // Detect RAM (Linux/Android)
  struct sysinfo sys_info;
  if (sysinfo(&sys_info) == 0) {
    info.total_ram_mb = sys_info.totalram / (1024 * 1024);
  } else {
    info.total_ram_mb = 4096; // Default fallback
  }

  // ARM NEON is standard on ARM64
  info.has_neon = true;

  // Most Android devices don't have accessible GPU for llama.cpp
  info.has_gpu = false;

  LOGI("Device Info - Cores: %d, RAM: %zu MB, NEON: %d", info.cpu_cores,
       info.total_ram_mb, info.has_neon);

  return info;
}

// ===== MobileConfig Implementation =====

MobileConfig MobileConfig::get_default(const std::string &model_path) {
  MobileConfig config;
  config.model_path = model_path;

  // Context window - reduced for mobile memory constraints
  config.n_ctx = 2048; // Reduced from 4096 for memory efficiency

  // Batch sizes - optimized for mobile CPU
  config.n_batch = 512;  // Smaller batch for prompt processing
  config.n_ubatch = 256; // Physical batch size

  // Threading - adjust based on mobile CPU cores
  config.n_threads = 4;       // Use 4 threads for inference
  config.n_threads_batch = 4; // Use 4 threads for batch processing

  // Memory optimizations
  config.use_mmap = true;   // Memory-map to reduce RAM usage
  config.use_mlock = false; // Don't lock (mobile may swap)
  config.low_vram = true;   // Enable low VRAM mode

  // Mobile-specific optimizations
  config.offload_kqv = false; // No GPU offload on most mobile
  config.n_gpu_layers = 0;    // CPU-only for compatibility

  // Performance optimizations
  config.flash_attn = true; // Flash attention for efficiency

  // Phi-3 specific RoPE settings
  config.rope_freq_base = 10000.0f;
  config.rope_freq_scale = 1.0f;

  return config;
}

MobileConfig MobileConfig::adapt_to_device(const std::string &model_path) {
  auto config = get_default(model_path);
  auto device = DeviceInfo::detect();

  // Adjust threads based on cores (use 50-75% of available cores)
  config.n_threads = std::min(std::max(2, device.cpu_cores / 2), 8);
  config.n_threads_batch = config.n_threads;

  // Adjust context based on RAM
  if (device.total_ram_mb < 3072) {
    config.n_ctx = 1024; // Very low RAM
    config.n_batch = 256;
    config.n_ubatch = 128;
    LOGW("Low RAM detected (%zu MB), using reduced context (1024)",
         device.total_ram_mb);
  } else if (device.total_ram_mb < 6144) {
    config.n_ctx = 2048; // Medium RAM
    LOGI("Medium RAM detected (%zu MB), using standard context (2048)",
         device.total_ram_mb);
  } else {
    config.n_ctx = 4096; // High RAM - use full context
    LOGI("High RAM detected (%zu MB), using full context (4096)",
         device.total_ram_mb);
  }

  return config;
}

// ===== ModelLoader Implementation =====

ModelLoader::ModelLoader()
    : model_(nullptr), ctx_(nullptr), init_time_ms_(0), initialized_(false) {}

ModelLoader::~ModelLoader() { cleanup(); }

void ModelLoader::cleanup() {
  if (ctx_) {
    LOGI("Freeing context...");
    llama_free(ctx_);
    ctx_ = nullptr;
  }

  if (model_) {
    LOGI("Freeing model...");
    llama_model_free(model_);
    model_ = nullptr;
  }

  if (initialized_) {
    llama_backend_free();
    initialized_ = false;
  }
}

VerificationResult ModelLoader::verify_model(const std::string &model_path) {
  VerificationResult result;
  result.is_valid = false;
  result.is_q4km = false;
  result.model_size_bytes = 0;
  result.n_layers = 0;

  LOGI("=== Model Verification ===");
  LOGI("Model path: %s", model_path.c_str());

  // Initialize backend if not already done
  if (!initialized_) {
    llama_backend_init();
  }

  // Set up model parameters for inspection
  llama_model_params model_params = llama_model_default_params();
  model_params.n_gpu_layers = 0; // CPU only for verification
  model_params.main_gpu = 0;
  model_params.use_mmap = true;
  model_params.use_mlock = false;

  // Load model metadata
  llama_model *temp_model =
      llama_model_load_from_file(model_path.c_str(), model_params);

  if (!temp_model) {
    result.error_message = "Failed to load model file";
    LOGE("%s", result.error_message.c_str());
    if (!initialized_) {
      llama_backend_free();
    }
    return result;
  }

  // Get model metadata
  char model_desc[256];
  llama_model_desc(temp_model, model_desc, sizeof(model_desc));
  result.model_name = model_desc;
  LOGI("Model Description: %s", model_desc);

  // Check layers
// ✅ New (Correct)
    result.n_layers = llama_model_n_layer(temp_model);
    LOGI("Number of layers: %d", result.n_layers);

  // Get model size
  result.model_size_bytes = llama_model_size(temp_model);
  float model_mb = result.model_size_bytes / (1024.0f * 1024.0f);
  LOGI("Model size: %.2f MB", model_mb);

  // Model name from description
    const char *model_name = "Qwen 1.5 1.8B Chat";
    LOGI("Model name: %s", model_name);

  // Verify it's Q4 quantization
  // Qwen 1.5 1.8B Q4_0 models are typically 1.0-1.2 GB
  result.is_q4km = (result.model_size_bytes >= 900000000ULL &&
                    result.model_size_bytes <= 1500000000ULL);

  if (result.is_q4km) {
    LOGI("✓ Model appears to be Q4 quantized");
  } else {
    LOGW("⚠ Warning: Model size (%.2f MB) doesn't match expected Q4 range",
         model_mb);
  }

  result.is_valid = true;

  // Cleanup temporary model
  llama_model_free(temp_model);

  if (!initialized_) {
    llama_backend_free();
  }

  LOGI("=== Verification Complete ===");

  return result;
}

bool ModelLoader::initialize(const MobileConfig &config) {
  try {
    auto start = std::chrono::high_resolution_clock::now();

    LOGI("=== Model Initialization ===");
    LOGI("Config: n_ctx=%d, n_threads=%d, n_batch=%d", config.n_ctx, config.n_threads, config.n_batch);

    // Cleanup any previous initialization
    if (initialized_) {
      cleanup();
    }

    // Initialize backend
    LOGI("Initializing llama.cpp backend...");
    llama_backend_init();
    initialized_ = true;

    // Configure model parameters - very conservative for mobile
    llama_model_params model_params = llama_model_default_params();
    model_params.n_gpu_layers = 0;  // CPU only
    model_params.main_gpu = 0;
    model_params.use_mmap = true;   // Always use mmap to save RAM
    model_params.use_mlock = false; // Don't lock memory

    // Load model
    LOGI("Loading model from: %s", config.model_path.c_str());
    model_ = llama_model_load_from_file(config.model_path.c_str(), model_params);

    if (!model_) {
      LOGE("Failed to load model");
      cleanup();
      return false;
    }

    LOGI("✓ Model loaded successfully");

  // Configure context parameters
  llama_context_params ctx_params = llama_context_default_params();
  ctx_params.n_ctx = config.n_ctx;
  ctx_params.n_batch = config.n_batch;
  ctx_params.n_ubatch = config.n_ubatch;
  ctx_params.n_threads = config.n_threads;
  ctx_params.n_threads_batch = config.n_threads_batch;
  ctx_params.rope_freq_base = config.rope_freq_base;
  ctx_params.rope_freq_scale = config.rope_freq_scale;
// ✅ New (Comment it out)
// ctx_params.flash_attn = config.flash_attn;
ctx_params.offload_kqv = config.offload_kqv;

  // Create context
  LOGI("Creating context...");
  ctx_ = llama_init_from_model(model_, ctx_params);

  if (!ctx_) {
    LOGE("Failed to create context");
    cleanup();
    return false;
  }

  LOGI("✓ Context created successfully");

  // Store configuration
  config_ = config;

  auto end = std::chrono::high_resolution_clock::now();
  init_time_ms_ =
      std::chrono::duration_cast<std::chrono::milliseconds>(end - start)
          .count();

  LOGI("✓ Initialization completed in %lld ms", (long long)init_time_ms_);

  // Print configuration summary
  print_config_summary();

  return true;
  
  } catch (const std::exception& e) {
    LOGE("Exception during model initialization: %s", e.what());
    cleanup();
    return false;
  } catch (...) {
    LOGE("Unknown exception during model initialization");
    cleanup();
    return false;
  }
}

bool ModelLoader::is_ready() const {
  return initialized_ && model_ != nullptr && ctx_ != nullptr;
}

size_t ModelLoader::get_memory_usage() const {
  if (!model_)
    return 0;
  return llama_model_size(model_);
}

void ModelLoader::print_config_summary() const {
  LOGI("=== Configuration Summary ===");
  LOGI("Context size: %u tokens", config_.n_ctx);
  LOGI("Batch size: %u", config_.n_batch);
  LOGI("Physical batch: %u", config_.n_ubatch);
  LOGI("Threads: %u", config_.n_threads);
  LOGI("Memory mapping: %s", config_.use_mmap ? "enabled" : "disabled");
  LOGI("Flash attention: %s", config_.flash_attn ? "enabled" : "disabled");
  LOGI("GPU layers: %u", config_.n_gpu_layers);

  if (model_) {
    float model_mb = get_memory_usage() / (1024.0f * 1024.0f);
    LOGI("Model memory: %.2f MB", model_mb);
// ✅ New (Correct)
// 1. Get vocab from model -> 2. Get tokens from vocab
      LOGI("Vocabulary size: %d", llama_vocab_n_tokens(llama_model_get_vocab(model_)));
      LOGI("Embedding size: %d", llama_n_embd(model_));
    LOGI("Layers: %d", llama_model_n_layer(model_));
    LOGI("Max context: %d", llama_n_ctx_train(model_));
  }

  LOGI("=============================");
}

} // namespace phi3
