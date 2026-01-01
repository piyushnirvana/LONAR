# Phi-3 Model Integration for Android

This project implements Phi-3-mini-4k-instruct-q4.gguf model loading with mobile-optimized parameters using llama.cpp.

## ✅ Implementation Complete

### What's Been Implemented

1. **C++ Model Loader** (`phi3_model_loader.h/cpp`)
   - Mobile-optimized configuration
   - Device capability detection
   - Q4_K_M quantization verification
   - Comprehensive Android logging

2. **JNI Bridge** (`native-lib.cpp`)
   - Model verification
   - Model initialization (auto & custom config)
   - Status queries
   - Device info retrieval

3. **Kotlin Wrapper** (`LLMEngine.kt`)
   - Type-safe Kotlin API
   - JSON parsing
   - Error handling
   - Logging

## 📋 Next Steps: Adding llama.cpp

### Option 1: Using Prebuilt llama.cpp (Recommended for Testing)

1. **Clone llama.cpp in your cpp directory:**
   ```bash
   cd app/src/main/cpp
   git clone https://github.com/ggerganov/llama.cpp.git
   ```

2. **Update CMakeLists.txt to build llama.cpp:**
   ```cmake
   # Add after project(llm)
   
   # Build llama.cpp
   set(LLAMA_BUILD_TESTS OFF CACHE BOOL "" FORCE)
   set(LLAMA_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
   add_subdirectory(llama.cpp)
   
   # Include llama.cpp headers
   target_include_directories(llm PRIVATE llama.cpp/include)
   
   # Link llama library (update target_link_libraries)
   target_link_libraries(
       llm
       ${log-lib}
       llama  # Add this
   )
   ```

### Option 2: Add as Git Submodule (Recommended for Production)

1. **Add llama.cpp as submodule:**
   ```bash
   cd /Users/piyusharyan/AndroidStudioProjects/Lonar12
   git submodule add https://github.com/ggerganov/llama.cpp.git app/src/main/cpp/llama.cpp
   git submodule update --init --recursive
   ```

2. **Update CMakeLists.txt** (same as Option 1)

### Option 3: Build llama.cpp Separately

If you want to build llama.cpp as a standalone library:

```bash
cd app/src/main/cpp
git clone https://github.com/ggerganov/llama.cpp.git
cd llama.cpp

# Build for Android ARM64
mkdir build-android
cd build-android

cmake .. \
  -DCMAKE_TOOLCHAIN_FILE=$ANDROID_NDK/build/cmake/android.toolchain.cmake \
  -DANDROID_ABI=arm64-v8a \
  -DANDROID_NATIVE_API_LEVEL=30 \
  -DLLAMA_BUILD_TESTS=OFF \
  -DLLAMA_BUILD_EXAMPLES=OFF

make -j8
```

Then update CMakeLists.txt to link the prebuilt library:
```cmake
target_link_libraries(
    llm
    ${log-lib}
    ${CMAKE_SOURCE_DIR}/llama.cpp/build-android/libllama.a
)
```

## 🚀 Usage Example

Once llama.cpp is integrated, use the model like this:

```kotlin
import com.piyusharyan.lonar_12.LLMEngine

class MyActivity : AppCompatActivity() {
    private val llm = LLMEngine()
    
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        
        // Test NDK connection
        val test = llm.testConnection()
        Log.d("Test", test) // "NDK bridge working ✅"
        
        // Get device capabilities
        val device = llm.getDevice()
        Log.d("Device", "CPU Cores: ${device.cpuCores}, RAM: ${device.totalRamMB}MB")
        
        // Path to your model file
        val modelPath = "${filesDir}/Phi-3-mini-4k-instruct-q4.gguf"
        
        // Verify model
        val verification = llm.verify(modelPath)
        if (verification.isValid && verification.isQ4KM) {
            Log.d("Model", "✓ Valid Q4_K_M model (${verification.modelSizeMB} MB)")
            
            // Initialize with auto-config
            if (llm.initialize(modelPath)) {
                val status = llm.getStatus()
                Log.d("Model", """
                    ✓ Model ready!
                    - Init time: ${status.initTimeMs}ms
                    - Memory: ${status.memoryUsageMB}MB
                    - Context: ${status.nCtx} tokens
                    - Threads: ${status.nThreads}
                    - Flash attention: ${status.flashAttention}
                """.trimIndent())
            }
        } else {
            Log.e("Model", "Verification failed: ${verification.error}")
        }
    }
    
    override fun onDestroy() {
        super.onDestroy()
        llm.release() // Free resources
    }
}
```

## 📱 Model File Setup

### ⭐ Option 1: Runtime Download from Hugging Face (RECOMMENDED)

**This is how production apps handle large models!**

✅ **Benefits:**
- Small APK size (~10 MB vs ~2.2 GB)
- No install-time duplication
- User controls when to download
- Easy to update models
- Same approach as llama.cpp demos, Ollama, MLC apps

**Implementation:**
```kotlin
// Use the new ModelDownloader class
val modelDownloader = ModelDownloader(context)
val llm = LLMEngine()

// Download model from Hugging Face on first launch
lifecycleScope.launch {
    if (!modelDownloader.isModelDownloaded()) {
        // Download with progress tracking
        val modelPath = modelDownloader.downloadModel { bytesDownloaded, totalBytes, percentage ->
            // Update UI: "$percentage% (${formatBytes(bytesDownloaded)} / ${formatBytes(totalBytes)})"
        }
        
        if (modelPath != null) {
            llm.initialize(modelPath)
        }
    } else {
        // Model already downloaded, just load it
        val modelPath = modelDownloader.getModelPath()
        llm.initialize(modelPath)
    }
}
```

**Model Storage:**
- Saved to: `context.filesDir/models/Phi-3-mini-4k-instruct-q4.gguf`
- Example: `/data/data/com.piyusharyan.lonar_12/files/models/Phi-3-mini-4k-instruct-q4.gguf`
- Absolute path passed to JNI - no asset manager needed!

**See Full Documentation:** [RUNTIME_MODEL_DOWNLOAD.md](RUNTIME_MODEL_DOWNLOAD.md)

---

### Option 2: Bundle with APK (Not Recommended - Large Size)

**Only use for testing or offline-first requirements**

❌ **Drawbacks:**
- Huge APK size (~2.2 GB)
- Install-time storage duplication
- Slow installation
- Cannot easily update model

**Implementation:**
1. Place model in `app/src/main/assets/`
2. Copy to internal storage at runtime:

```kotlin
// Use the legacy ModelManager class
val modelManager = ModelManager(context)

fun copyModelFromAssets(context: Context): File {
    val assetManager = context.assets
    val modelFile = File(context.filesDir, "Phi-3-mini-4k-instruct-q4.gguf")
    
    if (!modelFile.exists()) {
        assetManager.open("Phi-3-mini-4k-instruct-q4.gguf").use { input ->
            modelFile.outputStream().use { output ->
                input.copyTo(output)
            }
        }
    }
    return modelFile
}
```

## 🔧 Configuration Parameters

### Auto-Configuration (Recommended)
```kotlin
llm.initialize(modelPath) // Uses device-adapted config
```

### Custom Configuration
```kotlin
llm.initialize(
    modelPath = modelPath,
    contextSize = 2048,  // Context window size
    threads = 4,         // Number of threads
    batchSize = 512      // Batch size
)
```

### Parameter Guide

| Parameter | Default | Low RAM | High RAM | Description |
|-----------|---------|---------|----------|-------------|
| Context Size | 2048 | 1024 | 4096 | Max tokens in context |
| Threads | 4 | 2-4 | 4-8 | CPU threads to use |
| Batch Size | 512 | 256 | 512-1024 | Prompt processing batch |

## 📊 Expected Performance

### Memory Usage (Phi-3-mini Q4_K_M)
- **Model**: ~2.1 GB
- **Runtime**: ~500 MB
- **KV Cache**: ~300 MB (2048 ctx)
- **Total**: ~2.9 GB

### Initialization Time
- **Low-end device**: 5-10 seconds
- **Mid-range device**: 3-5 seconds
- **High-end device**: 1-3 seconds

## 🐛 Troubleshooting

### "llama.h file not found"
- You haven't added llama.cpp yet
- Follow "Next Steps" above to add llama.cpp

### "UnsatisfiedLinkError"
- Check that `libllm.so` is built correctly
- Verify ABI filters in `build.gradle.kts` match your device
- Check logcat for specific error

### "Failed to load model"
- Verify model file exists at specified path
- Check file permissions
- Ensure model is Q4_K_M quantized GGUF format
- Verify sufficient device RAM

### Model loads but crashes
- Reduce context size
- Reduce thread count
- Check device RAM availability

## 📝 API Reference

### LLMEngine Methods

```kotlin
// Test NDK connection
fun testConnection(): String

// Verify model file
fun verify(modelPath: String): VerificationResult

// Initialize with auto-config
fun initialize(modelPath: String): Boolean

// Initialize with custom config
fun initialize(modelPath: String, contextSize: Int, threads: Int, batchSize: Int): Boolean

// Check if ready
fun isReady(): Boolean

// Get model status
fun getStatus(): ModelStatus

// Get device capabilities
fun getDevice(): DeviceCapabilities

// Release resources
fun release()
```

### Data Classes

```kotlin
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
    val initTimeMs: Long,
    val memoryUsageMB: Double,
    val nCtx: Int,
    val nThreads: Int,
    val nBatch: Int,
    val flashAttention: Boolean
)

data class DeviceCapabilities(
    val cpuCores: Int,
    val totalRamMB: Long,
    val hasNeon: Boolean,
    val hasGpu: Boolean
)
```

## ✅ Verification Checklist

Before deploying:
- [ ] llama.cpp integrated and building
- [ ] Model file accessible on device
- [ ] NDK test passes (`testConnection()`)
- [ ] Device capabilities detected correctly
- [ ] Model verification succeeds
- [ ] Model initialization completes
- [ ] Memory usage within acceptable limits
- [ ] No crashes during initialization

## 📚 Additional Resources

- [llama.cpp GitHub](https://github.com/ggerganov/llama.cpp)
- [Phi-3 Model Card](https://huggingface.co/microsoft/Phi-3-mini-4k-instruct-gguf)
- [GGUF Format Documentation](https://github.com/ggerganov/ggml/blob/master/docs/gguf.md)

## 🎯 What You've Accomplished

✅ **Complete infrastructure** for model loading  
✅ **Mobile-optimized** parameters  
✅ **Device adaptation** at runtime  
✅ **Comprehensive logging** for debugging  
✅ **Type-safe Kotlin API**  
✅ **Production-ready** architecture  

**Next:** Add llama.cpp dependency and start testing!
