package com.piyusharyan.lonar_12

import org.json.JSONObject
import android.util.Log

/**
 * JNI wrapper for Qwen model loading and inference
 */
class LLMEngine {
    
    companion object {
        private const val TAG = "LLMEngine"
        
        // Load native library
        init {
            try {
                System.loadLibrary("llm")
                Log.i(TAG, "Native library loaded successfully")
            } catch (e: UnsatisfiedLinkError) {
                Log.e(TAG, "Failed to load native library", e)
                throw e
            }
        }
    }
    
    /**
     * Token streaming callback interface
     * This method will be called from C++ for each generated token
     */
    interface TokenCallback {
        /**
         * Called for each generated token
         * @param token The token text (empty string signals completion)
         * @param isComplete True when generation is complete
         */
        fun onToken(token: String, isComplete: Boolean)
    }
    
    // Native method declarations
    private external fun verifyModel(modelPath: String): String
    private external fun initializeModel(modelPath: String): Boolean
    private external fun initializeModelWithConfig(
        modelPath: String,
        nCtx: Int,
        nThreads: Int,
        nBatch: Int
    ): Boolean
    private external fun isModelReady(): Boolean
    private external fun getModelStatus(): String
    private external fun getDeviceInfo(): String
    private external fun releaseModel()
    private external fun testNDK(): String
    
    // Streaming generation methods
    private external fun formatPrompt(systemPrompt: String, userMessage: String): String
    private external fun generateStreaming(
        prompt: String,
        maxTokens: Int,
        temperature: Float,
        nThreads: Int,
        callback: TokenCallback?
    ): String
    private external fun stopGeneration()
    private external fun isGenerating(): Boolean
    
    /**
     * Data classes for model information
     */
    data class VerificationResult(
        val isValid: Boolean,
        val isQ4KM: Boolean,
        val modelSizeMB: Double,
        val modelName: String,
        val layers: Int,
        val error: String
    )
    
    data class ModelStatus(
        val ready: Boolean,
        val initTimeMs: Long = 0,
        val memoryUsageMB: Double = 0.0,
        val nCtx: Int = 0,
        val nThreads: Int = 0,
        val nBatch: Int = 0,
        val flashAttention: Boolean = false
    )
    
    data class DeviceCapabilities(
        val cpuCores: Int,
        val totalRamMB: Long,
        val hasNeon: Boolean,
        val hasGpu: Boolean
    )
    
    /**
     * Device performance tier
     */
    enum class DeviceTier {
        LOW_END,      // < 4GB RAM, <= 4 cores
        MID_RANGE,    // 4-6GB RAM, 6-8 cores
        HIGH_END      // 6GB+ RAM, 8+ cores
    }
    
    /**
     * Optimized configuration
     */
    data class OptimizedConfig(
        val tier: DeviceTier,
        val nThreads: Int,
        val nCtx: Int,
        val nBatch: Int,
        val maxTokens: Int,
        val temperature: Float = 0.7f
    )
    
    /**
     * Power mode for battery optimization
     */
    enum class PowerMode {
        PERFORMANCE,    // Max speed
        BALANCED,       // Balance performance and battery
        POWER_SAVER     // Minimize battery use
    }
    
    /**
     * Test NDK bridge
     */
    fun testConnection(): String {
        Log.d(TAG, "Testing NDK connection...")
        return testNDK()
    }
    
    /**
     * Verify model file before loading
     */
    fun verify(modelPath: String): VerificationResult {
        Log.i(TAG, "Verifying model: $modelPath")
        val jsonResult = verifyModel(modelPath)
        return parseVerificationResult(jsonResult)
    }
    
    /**
     * Initialize model with auto-detected device configuration
     */
    fun initialize(modelPath: String): Boolean {
        Log.i(TAG, "Initializing model: $modelPath")
        return initializeModel(modelPath)
    }
    
    /**
     * Initialize model with custom configuration
     */
    fun initialize(
        modelPath: String,
        contextSize: Int = 2048,
        threads: Int = 4,
        batchSize: Int = 512
    ): Boolean {
        Log.i(TAG, "Initializing model with config - ctx:$contextSize, threads:$threads, batch:$batchSize")
        return initializeModelWithConfig(modelPath, contextSize, threads, batchSize)
    }
    
    /**
     * Initialize with device-optimized settings
     * Automatically detects device tier and chooses optimal configuration
     */
    fun initializeOptimized(modelPath: String): Boolean {
        val device = getDevice()
        
        // Use most cores for maximum speed (leave 1 for system)
        val optimalThreads = kotlin.math.max(4, device.cpuCores - 1)
        
        Log.i(TAG, """
            Initializing with SPEED-optimized settings:
            - Threads: $optimalThreads
            - Context: 512 (fast prompt processing)
            - Batch: 512
            - Device cores: ${device.cpuCores}
            - Device RAM: ${device.totalRamMB}MB
        """.trimIndent())
        
        return initialize(
            modelPath = modelPath,
            contextSize = 512,        // Smaller context = faster
            threads = optimalThreads, // Use most cores
            batchSize = 512           // Max batch
        )
    }
    
    /**
     * Detect device performance tier
     */
    fun detectDeviceTier(device: DeviceCapabilities = getDevice()): DeviceTier {
        return when {
            device.totalRamMB < 4096 || device.cpuCores <= 4 -> {
                Log.i(TAG, "Device tier: LOW_END")
                DeviceTier.LOW_END
            }
            device.totalRamMB < 6144 || device.cpuCores <= 8 -> {
                Log.i(TAG, "Device tier: MID_RANGE")
                DeviceTier.MID_RANGE
            }
            else -> {
                Log.i(TAG, "Device tier: HIGH_END")
                DeviceTier.HIGH_END
            }
        }
    }
    
    /**
     * Get optimized configuration for device tier
     */
    fun getOptimizedConfig(
        tier: DeviceTier = detectDeviceTier(),
        device: DeviceCapabilities = getDevice()
    ): OptimizedConfig {
        return when (tier) {
            DeviceTier.LOW_END -> OptimizedConfig(
                tier = tier,
                nThreads = kotlin.math.min(device.cpuCores, 4),
                nCtx = 1024,
                nBatch = 256,
                maxTokens = 256,
                temperature = 0.7f
            )
            DeviceTier.MID_RANGE -> OptimizedConfig(
                tier = tier,
                nThreads = calculateOptimalThreads(device.cpuCores),
                nCtx = 2048,
                nBatch = 512,
                maxTokens = 512,
                temperature = 0.7f
            )
            DeviceTier.HIGH_END -> OptimizedConfig(
                tier = tier,
                nThreads = calculateOptimalThreads(device.cpuCores),
                nCtx = 4096,
                nBatch = 1024,
                maxTokens = 1024,
                temperature = 0.7f
            )
        }
    }
    
    /**
     * Calculate optimal thread count
     */
    fun calculateOptimalThreads(
        availableCores: Int,
        batterySaving: Boolean = false
    ): Int {
        return if (batterySaving) {
            kotlin.math.max(2, availableCores / 2)
        } else {
            // Use 75% of cores, leave 25% for system/UI
            val optimal = (availableCores * 3) / 4
            kotlin.math.max(2, kotlin.math.min(optimal, 8))
        }
    }
    
    /**
     * Adjust configuration for power mode
     */
    fun adjustForPowerMode(
        config: OptimizedConfig,
        mode: PowerMode
    ): OptimizedConfig {
        return when (mode) {
            PowerMode.PERFORMANCE -> config
            PowerMode.BALANCED -> config.copy(
                nThreads = config.nThreads / 2 + 1,
                nCtx = kotlin.math.min(config.nCtx, 2048)
            )
            PowerMode.POWER_SAVER -> config.copy(
                nThreads = 2,
                nCtx = 1024,
                maxTokens = 256
            )
        }
    }
    
    /**
     * Check if model is loaded and ready
     */
    fun isReady(): Boolean {
        return isModelReady()
    }
    
    /**
     * Get current model status
     */
    fun getStatus(): ModelStatus {
        val jsonResult = getModelStatus()
        return parseModelStatus(jsonResult)
    }
    
    /**
     * Get device capabilities
     */
    fun getDevice(): DeviceCapabilities {
        val jsonResult = getDeviceInfo()
        return parseDeviceInfo(jsonResult)
    }
    
    /**
     * Release model and free resources
     */
    fun release() {
        Log.i(TAG, "Releasing model resources")
        releaseModel()
    }
    
    // JSON parsing helpers
    private fun parseVerificationResult(json: String): VerificationResult {
        try {
            val obj = JSONObject(json)
            return VerificationResult(
                isValid = obj.getBoolean("isValid"),
                isQ4KM = obj.getBoolean("isQ4KM"),
                modelSizeMB = obj.getDouble("modelSizeMB"),
                modelName = obj.getString("modelName"),
                layers = obj.getInt("layers"),
                error = obj.getString("error")
            )
        } catch (e: Exception) {
            Log.e(TAG, "Failed to parse verification result", e)
            return VerificationResult(
                isValid = false,
                isQ4KM = false,
                modelSizeMB = 0.0,
                modelName = "",
                layers = 0,
                error = "Failed to parse result: ${e.message}"
            )
        }
    }
    
    private fun parseModelStatus(json: String): ModelStatus {
        try {
            val obj = JSONObject(json)
            if (!obj.getBoolean("ready")) {
                return ModelStatus(ready = false)
            }
            return ModelStatus(
                ready = true,
                initTimeMs = obj.getLong("initTimeMs"),
                memoryUsageMB = obj.getDouble("memoryUsageMB"),
                nCtx = obj.getInt("nCtx"),
                nThreads = obj.getInt("nThreads"),
                nBatch = obj.getInt("nBatch"),
                flashAttention = obj.getBoolean("flashAttention")
            )
        } catch (e: Exception) {
            Log.e(TAG, "Failed to parse model status", e)
            return ModelStatus(ready = false)
        }
    }
    
    private fun parseDeviceInfo(json: String): DeviceCapabilities {
        try {
            val obj = JSONObject(json)
            return DeviceCapabilities(
                cpuCores = obj.getInt("cpuCores"),
                totalRamMB = obj.getLong("totalRamMB"),
                hasNeon = obj.getBoolean("hasNeon"),
                hasGpu = obj.getBoolean("hasGpu")
            )
        } catch (e: Exception) {
            Log.e(TAG, "Failed to parse device info", e)
            return DeviceCapabilities(
                cpuCores = 0,
                totalRamMB = 0,
                hasNeon = false,
                hasGpu = false
            )
        }
    }
    
    // ===== Streaming Generation API =====
    
    /**
     * Format a prompt using Qwen/ChatML template
     * @param systemPrompt System instruction (optional, can be empty)
     * @param userMessage User message  
     * @return Formatted prompt ready for generation
     */
    fun createPrompt(systemPrompt: String = "", userMessage: String): String {
        Log.d(TAG, "Formatting prompt")
        return formatPrompt(systemPrompt, userMessage)
    }
    
    /**
     * Format a conversation with history using ChatML template
     * @param systemPrompt System instruction (optional)
     * @param conversationHistory List of pairs (isUser, message)
     * @return Formatted prompt with full conversation context
     */
    fun createConversationPrompt(
        systemPrompt: String = "",
        conversationHistory: List<Pair<Boolean, String>>
    ): String {
        val sb = StringBuilder()
        
        // Add system prompt if provided
        if (systemPrompt.isNotBlank()) {
            sb.append("<|im_start|>system\n")
            sb.append(systemPrompt)
            sb.append("<|im_end|>\n")
        }
        
        // Add conversation history
        for ((isUser, message) in conversationHistory) {
            val role = if (isUser) "user" else "assistant"
            sb.append("<|im_start|>$role\n")
            sb.append(message)
            sb.append("<|im_end|>\n")
        }
        
        // Add assistant start token for continuation
        sb.append("<|im_start|>assistant\n")
        
        Log.d(TAG, "Created conversation prompt with ${conversationHistory.size} messages")
        return sb.toString()
    }
    
    /**
     * Generate text with live token streaming
     * Tokens are streamed in real-time to the callback as they are generated
     * 
     * @param prompt Formatted prompt (use createPrompt() to format)
     * @param maxTokens Maximum tokens to generate
     * @param temperature Sampling temperature (0.0-2.0, default 0.7)
     * @param threads Number of threads (defaults to detected cores)
     * @param callback Token callback for live streaming (receives each token as generated)
     * @return Complete generated text
     */
    fun generate(
        prompt: String,
        maxTokens: Int = 50,
        temperature: Float = 0.1f,
        threads: Int = Runtime.getRuntime().availableProcessors().coerceIn(4, 8),
        callback: TokenCallback? = null
    ): String {
        Log.i(TAG, "Starting streaming generation with $threads threads, maxTokens=$maxTokens, temp=$temperature")
        
        if (!isReady()) {
            Log.e(TAG, "Model not ready")
            callback?.onToken("", true) // Signal completion
            return ""
        }
        
        return generateStreaming(prompt, maxTokens, temperature, threads, callback)
    }
    
    /**
     * Generate with system prompt and user message
     * Convenience method that formats the prompt automatically
     */
    fun generate(
        systemPrompt: String = "",
        userMessage: String,
        maxTokens: Int = 50,
        temperature: Float = 0.1f,
        threads: Int = Runtime.getRuntime().availableProcessors().coerceIn(4, 8),
        callback: TokenCallback? = null
    ): String {
        val prompt = createPrompt(systemPrompt, userMessage)
        return generate(prompt, maxTokens, temperature, threads, callback)
    }
    
    /**
     * Stop ongoing generation
     */
    fun stop() {
        Log.i(TAG, "Stopping generation")
        stopGeneration()
    }
    
    /**
     * Check if currently generating
     */
    fun isCurrentlyGenerating(): Boolean {
        return isGenerating()
    }
}
