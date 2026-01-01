# Runtime Model Download Implementation ✅

This project now implements **runtime model downloading** - the recommended approach for handling large GGUF models on Android.

## 🎯 What's Implemented

### ✅ Production-Ready Architecture

**Before (Not Recommended):**
- ❌ Bundle 2GB+ model in APK
- ❌ Huge install size
- ❌ Wasted storage (APK + extracted)
- ❌ Users can't control download

**After (RECOMMENDED):**
- ✅ Ship app without model (small APK)
- ✅ Download model from Hugging Face on first launch
- ✅ Save to `context.filesDir/models/`
- ✅ Load via absolute path in JNI
- ✅ User controls storage

## 📁 Project Structure

```
app/src/main/java/com/piyusharyan/lonar_12/
├── ModelDownloader.kt      # NEW: Handles runtime downloads from Hugging Face
├── ModelManager.kt         # OLD: Asset copying (kept for backward compatibility)
├── LLMEngine.kt           # JNI bridge for llama.cpp
└── MainActivity.kt        # Updated to use runtime downloads
```

## 🚀 How It Works

### 1. **First Launch Flow**

```kotlin
// On first app launch:
User opens app
    ↓
App checks: model downloaded?
    ↓ (No)
Download from Hugging Face
    ↓
Save to /data/data/com.piyusharyan.lonar_12/files/models/
    ↓
Verify GGUF format
    ↓
Initialize llama.cpp with absolute path
    ↓
Ready to use! ✓
```

### 2. **Subsequent Launches**

```kotlin
// On subsequent launches:
User opens app
    ↓
App checks: model downloaded?
    ↓ (Yes - skip download!)
Verify existing model
    ↓
Initialize llama.cpp
    ↓
Ready to use! ✓
```

## 💻 Code Example

### Basic Usage

```kotlin
// In your Activity/ViewModel
val modelDownloader = ModelDownloader(context)
val llm = LLMEngine()

// Check if already downloaded
if (modelDownloader.isModelDownloaded()) {
    // Model exists, just load it
    val modelPath = modelDownloader.getModelPath()
    llm.initialize(modelPath)
} else {
    // First time - download from Hugging Face
    val modelPath = modelDownloader.downloadModel { bytesDownloaded, totalBytes, percentage ->
        Log.d("Download", "$percentage% (${bytesDownloaded}/${totalBytes})")
        // Update UI with progress
    }
    
    if (modelPath != null) {
        llm.initialize(modelPath)
    } else {
        // Handle download failure
        Log.e("Download", "Failed to download model")
    }
}
```

### Advanced: Custom Model URLs

```kotlin
// Download a different model
val customModelUrl = "https://huggingface.co/TheBloke/phi-2-GGUF/resolve/main/phi-2.Q4_K_M.gguf"
val customFileName = "phi-2.Q4_K_M.gguf"

val modelPath = modelDownloader.downloadModel(
    modelUrl = customModelUrl,
    fileName = customFileName
) { bytesDownloaded, totalBytes, percentage ->
    // Progress callback
}
```

## 📊 Storage Details

### Model Location
```
/data/data/com.piyusharyan.lonar_12/files/models/
└── qwen1_5-1_8b-chat-q4_0.gguf  (~1.1 GB)
```

### Storage Characteristics
- **Private to app**: Only your app can access
- **Uninstall behavior**: Automatically deleted when app is uninstalled
- **No permissions needed**: App's internal storage doesn't require permissions
- **Cached**: Model persists between app launches

### JNI Path Usage
```cpp
// In your C++ code (phi3_model_loader.cpp)
// The model path is passed as absolute path from Kotlin:
// Example: "/data/data/com.piyusharyan.lonar_12/files/models/Phi-3-mini-4k-instruct-q4.gguf"

llama_model_params model_params = llama_model_default_params();
model_params.use_mmap = true;

// Direct file system access - no asset manager needed!
llama_model* model = llama_load_model_from_file(modelPath.c_str(), model_params);
```

## 🔧 ModelDownloader API

### Core Methods

```kotlin
// Check if model is downloaded
fun isModelDownloaded(fileName: String = MODEL_FILE_NAME): Boolean

// Get model file path
fun getModelPath(fileName: String = MODEL_FILE_NAME): String

// Download model with progress
suspend fun downloadModel(
    modelUrl: String = DEFAULT_MODEL_URL,
    fileName: String = MODEL_FILE_NAME,
    progressCallback: (bytesDownloaded: Long, totalBytes: Long, percentage: Int) -> Unit
): String?

// Get downloaded model size
fun getModelSize(fileName: String = MODEL_FILE_NAME): Long

// Delete model
fun deleteModel(fileName: String = MODEL_FILE_NAME): Boolean

// List all downloaded models
fun getDownloadedModels(): List<String>

// Get total size of all models
fun getTotalModelsSize(): Long
```

### Default Model URLs

```kotlin
companion object {
    // Qwen 1.5 1.8B Chat Q4_0 (~1.1 GB)
    const val DEFAULT_MODEL_URL = 
        "https://huggingface.co/Qwen/Qwen1.5-1.8B-Chat-GGUF/resolve/main/qwen1_5-1_8b-chat-q4_0.gguf"
    
    // Smaller model for testing (~0.4 GB)
    const val MINI_MODEL_URL = 
        "https://huggingface.co/TheBloke/phi-2-GGUF/resolve/main/phi-2.Q4_K_M.gguf"
}
```

## 📱 User Experience

### Download Progress UI

The app shows detailed download progress:

```
Downloading model from Hugging Face...
━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━ 45%
950.42 MB / 2.1 GB
```

### Error Handling

The app gracefully handles:
- ❌ No internet connection
- ❌ Interrupted downloads
- ❌ Corrupted files
- ❌ Insufficient storage

### Retry Logic

```kotlin
// Automatic cleanup of partial downloads
// Users can retry by restarting the app
// Partial downloads are automatically deleted on failure
```

## ⚡ Performance

### APK Size Comparison

| Approach | APK Size | Install Size |
|----------|----------|--------------|
| **Bundled in APK** | ~2.2 GB | ~4.4 GB |
| **Runtime Download** | ~10 MB | ~2.1 GB |

### Network Requirements

- **Download Size**: ~2.1 GB (Phi-3 Mini Q4_K_M)
- **Time**: 
  - WiFi (50 Mbps): ~6 minutes
  - 4G (10 Mbps): ~28 minutes
  - 5G (100 Mbps): ~3 minutes

### Storage Impact

```kotlin
// Check available storage before download
val availableBytes = context.filesDir.usableSpace
val requiredBytes = 2_500_000_000L // ~2.5 GB (model + overhead)

if (availableBytes < requiredBytes) {
    // Show "Insufficient storage" error
}
```

## 🔒 Security & Best Practices

### ✅ What This Implementation Does Right

1. **HTTPS Only**: All downloads use HTTPS from trusted sources
2. **Verification**: GGUF format verified after download
3. **Atomic Operations**: Partial downloads are cleaned up on failure
4. **No External Storage**: Uses app's private directory (no permissions needed)
5. **Efficient Memory**: 8KB buffer for streaming downloads

### 🔐 Additional Recommendations

```kotlin
// Optional: Add checksum verification
suspend fun downloadModelWithChecksum(
    modelUrl: String,
    expectedSHA256: String,
    progressCallback: (Long, Long, Int) -> Unit
): String? {
    val modelPath = downloadModel(modelUrl, progressCallback)
    
    if (modelPath != null) {
        val actualChecksum = calculateSHA256(modelPath)
        if (actualChecksum != expectedSHA256) {
            File(modelPath).delete()
            return null // Checksum mismatch
        }
    }
    
    return modelPath
}
```

## 🐛 Troubleshooting

### "Failed to download model"

**Possible causes:**
1. No internet connection
2. Insufficient storage
3. Network timeout
4. Hugging Face server issues

**Solution:**
```kotlin
// Check internet connectivity
fun isNetworkAvailable(context: Context): Boolean {
    val connectivityManager = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
    val network = connectivityManager.activeNetwork ?: return false
    val capabilities = connectivityManager.getNetworkCapabilities(network) ?: return false
    return capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
}
```

### "Downloaded model is invalid"

**Possible causes:**
1. Download interrupted
2. Corrupted file
3. Wrong file format

**Solution:**
```kotlin
// Delete and re-download
modelDownloader.deleteModel()
// Then retry download
```

### "Out of memory" during initialization

**Possible causes:**
1. Device has insufficient RAM
2. Too many background apps

**Solution:**
```kotlin
// Use optimized initialization
llm.initializeOptimized(modelPath) // Auto-detects device tier and adjusts parameters
```

## 🎓 Learning Resources

### Official Documentation
- [llama.cpp Android Examples](https://github.com/ggerganov/llama.cpp/tree/master/examples)
- [GGUF Format Specification](https://github.com/ggerganov/ggml/blob/master/docs/gguf.md)
- [Hugging Face Model Hub](https://huggingface.co/models?library=gguf)

### Similar Implementations
- **Ollama Mobile**: Runtime model downloads
- **MLC LLM**: On-device model loading
- **llama.cpp demos**: Asset-less architecture

## 📝 Migration Guide

### If You Have Existing Assets

If you previously bundled models in `assets/`:

1. **Keep `ModelManager.kt`** for backward compatibility
2. **Add `ModelDownloader.kt`** for new users
3. **Migrate existing users**:

```kotlin
class HybridModelLoader(context: Context) {
    private val modelManager = ModelManager(context)
    private val modelDownloader = ModelDownloader(context)
    
    suspend fun getModel(): String? {
        // Check if downloaded version exists
        if (modelDownloader.isModelDownloaded()) {
            return modelDownloader.getModelPath()
        }
        
        // Check if asset version exists
        if (modelManager.isModelCopied()) {
            // Migrate: delete asset copy, download fresh version
            modelManager.deleteModel()
        }
        
        // Download fresh copy
        return modelDownloader.downloadModel { _, _, _ -> }
    }
}
```

## ✅ What You've Accomplished

✅ **Production-ready download system**  
✅ **Small APK size** (~10 MB vs ~2.2 GB)  
✅ **User-controlled storage**  
✅ **Efficient streaming downloads**  
✅ **Automatic verification**  
✅ **Graceful error handling**  
✅ **Same architecture as professional apps**  

## 🎯 Next Steps

### Recommended Enhancements

1. **Add Update Mechanism**
   ```kotlin
   // Check for model updates
   suspend fun checkForModelUpdate(): Boolean
   ```

2. **Support Multiple Models**
   ```kotlin
   // Download and switch between models
   val models = listOf("phi-3-mini", "phi-2", "llama-2-7b")
   ```

3. **Background Downloads**
   ```kotlin
   // Use WorkManager for background downloading
   class ModelDownloadWorker : CoroutineWorker()
   ```

4. **WiFi-Only Option**
   ```kotlin
   // Prevent downloads on cellular
   fun downloadOnWiFiOnly(): Boolean
   ```

5. **Cache Management**
   ```kotlin
   // Implement LRU cache for multiple models
   class ModelCache(maxSizeBytes: Long)
   ```

---

**You're now following the same approach used by:**
- ✅ llama.cpp Android demos
- ✅ MLC-based apps
- ✅ Ollama mobile experiments
- ✅ Professional production apps

**Happy coding! 🚀**
