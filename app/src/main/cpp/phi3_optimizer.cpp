#include "phi3_optimizer.h"
#include <android/log.h>
#include <chrono>
#include <sys/sysinfo.h>
#include <thread>

#define LOG_TAG "Phi3Optimizer"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)

namespace phi3 {

DeviceTier RuntimeOptimizer::detect_device_tier() {
  auto device = DeviceInfo::detect();

  if (device.total_ram_mb < 4096 || device.cpu_cores <= 4) {
    return DeviceTier::LOW_END;
  } else if (device.total_ram_mb < 6144 || device.cpu_cores <= 8) {
    return DeviceTier::MID_RANGE;
  } else {
    return DeviceTier::HIGH_END;
  }
}

OptimizedConfig
RuntimeOptimizer::get_optimized_config(const std::string &model_path) {
  OptimizedConfig config;
  config.tier = detect_device_tier();
  auto device = DeviceInfo::detect();

  switch (config.tier) {
  case DeviceTier::LOW_END:
    config.n_threads = std::min(device.cpu_cores, 4);
    config.n_ctx = 1024;
    config.n_batch = 256;
    config.default_max_tokens = 256;
    break;
  case DeviceTier::MID_RANGE:
    config.n_threads = calculate_optimal_threads(device.cpu_cores, false);
    config.n_ctx = 2048;
    config.n_batch = 512;
    config.default_max_tokens = 512;
    break;
  case DeviceTier::HIGH_END:
    config.n_threads = calculate_optimal_threads(device.cpu_cores, false);
    config.n_ctx = 4096;
    config.n_batch = 1024;
    config.default_max_tokens = 1024;
    break;
  }

  config.n_threads_batch = config.n_threads;
  config.n_ubatch = config.n_batch / 2;
  config.flash_attn = true;
  config.recommended_temperature = 0.7f;

  return config;
}

int RuntimeOptimizer::calculate_optimal_threads(int available_cores,
                                                bool is_battery_saving) {
  if (is_battery_saving) {
    return std::max(2, available_cores / 2);
  }
  int optimal = (available_cores * 3) / 4;
  return std::max(2, std::min(optimal, 8));
}

int RuntimeOptimizer::calculate_optimal_context(size_t available_ram_mb,
                                                size_t model_size_mb) {
  size_t usable_ram = available_ram_mb > 1024 ? (available_ram_mb - 1024)
                                              : available_ram_mb / 2;
  size_t available_for_kv =
      usable_ram > model_size_mb ? (usable_ram - model_size_mb) : 500;
  int estimated_ctx = (available_for_kv * 1000) / 1500;

  if (estimated_ctx < 1024)
    return 1024;
  else if (estimated_ctx < 2048)
    return 1024;
  else if (estimated_ctx < 4096)
    return 2048;
  else
    return 4096;
}

bool RuntimeOptimizer::warm_up_model(InferenceEngine *engine) {
  if (!engine)
    return false;

  LOGI("Warming up model...");
  std::string warmup = "Hello";
  GenerationParams params;
  params.max_tokens = 10;
  params.temperature = 0.7f;
  params.stream = false;

  auto start = std::chrono::high_resolution_clock::now();
  std::string response = engine->generate(warmup, params);
  auto end = std::chrono::high_resolution_clock::now();
  auto duration = std::chrono::duration_cast<std::chrono::milliseconds>(end - start);
  LOGI("Warmup completed in %lld ms", (long long)duration.count());
  return !response.empty();
}

bool RuntimeOptimizer::prefill_system_prompt(InferenceEngine *engine,
                                            const std::string &system_prompt) {
  if (!engine || system_prompt.empty())
    return false;

  LOGI("Prefilling system prompt...");
  GenerationParams params;
  params.max_tokens = 1;
  params.stream = false;
  std::string response = engine->generate(system_prompt, params);
  return !response.empty();
}

int RuntimeOptimizer::get_recommended_batch_size(int n_ctx) {
  if (n_ctx <= 1024)
    return 256;
  else if (n_ctx <= 2048)
    return 512;
  else
    return 1024;
}

void RuntimeOptimizer::print_optimization_tips(const OptimizedConfig &config) {
  const char *tier_name =
      config.tier == DeviceTier::LOW_END
          ? "Low-End"
          : config.tier == DeviceTier::MID_RANGE ? "Mid-Range" : "High-End";

  LOGI("=== Optimization Configuration ===");
  LOGI("Device Tier: %s", tier_name);
  LOGI("Threads: %u (batch: %u)", config.n_threads, config.n_threads_batch);
  LOGI("Context: %u tokens", config.n_ctx);
  LOGI("Batch: %u (ubatch: %u)", config.n_batch, config.n_ubatch);
  LOGI("Flash Attention: %s", config.flash_attn ? "enabled" : "disabled");
  LOGI("Recommended max tokens: %d", config.default_max_tokens);
  LOGI("Recommended temperature: %.1f", config.recommended_temperature);
}

// PerformanceMonitor implementation
PerformanceMonitor::PerformanceMonitor() { reset(); }

void PerformanceMonitor::start_generation() {
  auto now = std::chrono::high_resolution_clock::now();
  start_time_ms_ = std::chrono::duration_cast<std::chrono::milliseconds>(
                       now.time_since_epoch())
                       .count();
  first_token_received_ = false;
  metrics_.tokens_generated = 0;
}

void PerformanceMonitor::on_first_token() {
  if (!first_token_received_) {
    auto now = std::chrono::high_resolution_clock::now();
    first_token_time_ms_ = std::chrono::duration_cast<std::chrono::milliseconds>(
                               now.time_since_epoch())
                               .count();
    metrics_.first_token_latency_ms = first_token_time_ms_ - start_time_ms_;
    first_token_received_ = true;
  }
}

void PerformanceMonitor::on_token_generated() { metrics_.tokens_generated++; }

void PerformanceMonitor::end_generation() {
  auto now = std::chrono::high_resolution_clock::now();
  int64_t end_time_ms = std::chrono::duration_cast<std::chrono::milliseconds>(
                            now.time_since_epoch())
                            .count();

  metrics_.total_generation_time_ms = end_time_ms - start_time_ms_;

  if (metrics_.total_generation_time_ms > 0) {
    metrics_.tokens_per_second =
        (metrics_.tokens_generated * 1000.0f) / metrics_.total_generation_time_ms;
  }
}

void PerformanceMonitor::reset() {
  metrics_ = {};
  start_time_ms_ = 0;
  first_token_time_ms_ = 0;
  first_token_received_ = false;
}

void PerformanceMonitor::print_report() const {
  LOGI("=== Performance Report ===");
  LOGI("First token latency: %lld ms",
       (long long)metrics_.first_token_latency_ms);
  LOGI("Total generation time: %lld ms",
       (long long)metrics_.total_generation_time_ms);
  LOGI("Tokens generated: %d", metrics_.tokens_generated);
  LOGI("Throughput: %.2f tokens/sec", metrics_.tokens_per_second);
  if (metrics_.memory_used_mb > 0) {
    LOGI("Memory used: %zu MB", metrics_.memory_used_mb);
  }
}

// BatteryOptimizer implementation
void BatteryOptimizer::adjust_for_power_mode(OptimizedConfig &config,
                                            PowerMode mode) {
  switch (mode) {
  case PowerMode::PERFORMANCE:
    // Already optimized
    break;
  case PowerMode::BALANCED:
    config.n_threads = std::max(2u, config.n_threads * 3 / 4);
    config.n_batch = config.n_batch / 2;
    break;
  case PowerMode::POWER_SAVER:
    config.n_threads = std::max(2u, config.n_threads / 2);
    config.n_batch = std::min(config.n_batch / 2, 256u);
    config.n_ctx = std::min(config.n_ctx, 1024u);
    break;
  }
}

bool BatteryOptimizer::should_throttle_for_thermal() {
  // TODO: Implement thermal monitoring via Android APIs
  return false;
}

int BatteryOptimizer::get_battery_level() {
  // TODO: Implement battery level check via Android APIs
  return 100;
}

} // namespace phi3
