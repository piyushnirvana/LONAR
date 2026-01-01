#ifndef PHI3_OPTIMIZER_H
#define PHI3_OPTIMIZER_H

#include "phi3_inference.h"
#include "phi3_model_loader.h"
#include <string>
#include <vector>

namespace phi3 {

/**
 * Device performance tier
 */
enum class DeviceTier {
  LOW_END,   // < 4GB RAM, <= 4 cores
  MID_RANGE, // 4-6GB RAM, 6-8 cores
  HIGH_END   // 6GB+ RAM, 8+ cores
};

/**
 * Optimized configuration based on device tier
 */
struct OptimizedConfig {
  DeviceTier tier;
  uint32_t n_threads;
  uint32_t n_threads_batch;
  uint32_t n_ctx;
  uint32_t n_batch;
  uint32_t n_ubatch;
  bool flash_attn;

  // Generation defaults
  int default_max_tokens;
  float recommended_temperature;
};

/**
 * Runtime optimizer for device-adaptive tuning
 */
class RuntimeOptimizer {
public:
  /**
   * Detect device tier based on hardware
   */
  static DeviceTier detect_device_tier();

  /**
   * Get optimized configuration for device
   */
  static OptimizedConfig get_optimized_config(const std::string &model_path);

  /**
   * Calculate optimal thread count based on CPU cores
   * @param available_cores Total CPU cores available
   * @param is_battery_saving If true, use fewer threads to save battery
   */
  static int calculate_optimal_threads(int available_cores,
                                       bool is_battery_saving = false);

  /**
   * Calculate context size based on available RAM
   * @param available_ram_mb Available RAM in MB
   * @param model_size_mb Model size in MB
   */
  static int calculate_optimal_context(size_t available_ram_mb,
                                       size_t model_size_mb);

  /**
   * Warm up model with dummy inference
   * Reduces first-token latency in actual use
   */
  static bool warm_up_model(InferenceEngine *engine);

  /**
   * Pre-fill KV cache for common system prompts
   * Speeds up subsequent generations with same system prompt
   */
  static bool prefill_system_prompt(InferenceEngine *engine,
                                    const std::string &system_prompt);

  /**
   * Get recommended batch size based on context
   */
  static int get_recommended_batch_size(int n_ctx);

  /**
   * Print optimization recommendations
   */
  static void print_optimization_tips(const OptimizedConfig &config);
};

/**
 * Performance monitor for tracking generation metrics
 */
class PerformanceMonitor {
public:
  struct Metrics {
    int64_t first_token_latency_ms;   // Time to first token
    int64_t total_generation_time_ms; // Total time
    int tokens_generated;
    float tokens_per_second;
    size_t memory_used_mb;
    int thread_count;
    int context_size;
  };

  PerformanceMonitor();

  void start_generation();
  void on_first_token();
  void on_token_generated();
  void end_generation();

  Metrics get_metrics() const { return metrics_; }
  void reset();

  // Print performance report
  void print_report() const;

private:
  Metrics metrics_;
  int64_t start_time_ms_;
  int64_t first_token_time_ms_;
  bool first_token_received_;
};

/**
 * Battery and thermal optimizer
 */
class BatteryOptimizer {
public:
  enum class PowerMode {
    PERFORMANCE, // Max performance, higher battery drain
    BALANCED,    // Balance performance and battery
    POWER_SAVER  // Minimize battery use
  };

  /**
   * Adjust configuration based on power mode
   */
  static void adjust_for_power_mode(OptimizedConfig &config, PowerMode mode);

  /**
   * Check if device is overheating
   * Returns true if should throttle
   */
  static bool should_throttle_for_thermal();

  /**
   * Get current battery level (0-100)
   */
  static int get_battery_level();
};

} // namespace phi3

#endif // PHI3_OPTIMIZER_H
