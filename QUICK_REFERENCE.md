# ✅ Runtime Model Download - Quick Reference

## 🎯 What Was Implemented

Your Android app now downloads Phi-3 models from Hugging Face at runtime instead of bundling them in the APK.

## 📦 Files Created/Modified

### New Files
- ✅ `ModelDownloader.kt` - Handles downloads from Hugging Face
- ✅ `RUNTIME_MODEL_DOWNLOAD.md` - Detailed documentation
- ✅ `QUICK_REFERENCE.md` - This file

### Modified Files
- ✅ `MainActivity.kt` - Updated to use runtime downloads
- ✅ `AndroidManifest.xml` - Added INTERNET permission
- ✅ `PHI3_IMPLEMENTATION.md` - Updated with new approach

### Unchanged (Kept for Reference)
- `ModelManager.kt` - Legacy asset copying (still works if needed)
- `LLMEngine.kt` - JNI bridge
- All C++ files - No changes needed!

## 🚀 How It Works Now

### First Launch
```
User installs app (10 MB) 
    ↓
User opens app
    ↓
App downloads model from Hugging Face (2.1 GB)
    │  Shows: "Downloading... 45% (950 MB / 2.1 GB)"
    ↓
Saves to: /data/data/.../files/models/
    ↓
Initializes llama.cpp
    ↓
Ready! ✓
```

### Subsequent Launches
```
User opens app
    ↓
Detects model already downloaded
    ↓
Initializes llama.cpp (3-5 seconds)
    ↓
Ready! ✓
```

## 💻 Code Examples

### Basic Usage (Already in MainActivity.kt)

```kotlin
val modelDownloader = ModelDownloader(this)
val llm = LLMEngine()

lifecycleScope.launch {
    if (modelDownloader.isModelDownloaded()) {
        // Already have it, just load
        val path = modelDownloader.getModelPath()
        llm.initialize(path)
    } else {
        // Download with progress
        val path = modelDownloader.downloadModel { bytes, total, percent ->
            updateUI("Downloading: $percent%")
        }
        llm.initialize(path)
    }
}
```

### Check Model Status

```kotlin
// Is model downloaded?
val isDownloaded = modelDownloader.isModelDownloaded()

// Get model size
val sizeInBytes = modelDownloader.getModelSize()
val sizeInGB = sizeInBytes / (1024.0 * 1024.0 * 1024.0)

// Get model path
val absolutePath = modelDownloader.getModelPath()
// Example: /data/data/com.piyusharyan.lonar_12/files/models/Phi-3-mini-4k-instruct-q4.gguf
```

### Delete Model (if needed)

```kotlin
// Free up space
val deleted = modelDownloader.deleteModel()

// On next app launch, it will re-download
```

## 📊 Comparison

| Metric | Before (Bundled) | After (Runtime Download) |
|--------|------------------|--------------------------|
| **APK Size** | ~2.2 GB | ~10 MB |
| **Installation** | 5-10 minutes | 30 seconds |
| **Storage Used** | ~4.4 GB (APK + extracted) | ~2.1 GB (model only) |
| **First Launch** | Copy from APK (2-3 min) | Download (3-6 min on WiFi) |
| **Update Model** | Re-install entire app | Just re-download model |
| **User Control** | None | Can delete/re-download |

## 🔧 Configuration

### Change Model URL

In `ModelDownloader.kt`:

```kotlin
companion object {
    // Change this to use a different model
    const val DEFAULT_MODEL_URL = 
        "https://huggingface.co/microsoft/Phi-3-mini-4k-instruct-gguf/resolve/main/Phi-3-mini-4k-instruct-q4.gguf"
    
    const val MODEL_FILE_NAME = "Phi-3-mini-4k-instruct-q4.gguf"
}
```

Or download custom model at runtime:

```kotlin
modelDownloader.downloadModel(
    modelUrl = "https://huggingface.co/your-model-url",
    fileName = "your-model-name.gguf"
) { bytes, total, percent -> }
```

### Adjust Timeouts

In `ModelDownloader.kt`:

```kotlin
connection.connectTimeout = 30000 // 30 seconds (adjust if needed)
connection.readTimeout = 30000    // 30 seconds
```

## ⚠️ Important Notes

### Required Permission

✅ Already added to `AndroidManifest.xml`:
```xml
<uses-permission android:name="android.permission.INTERNET" />
```

### Storage Location

- Models saved to: `context.filesDir/models/`
- This is **app-private storage** - no storage permission needed
- Automatically deleted when app is uninstalled
- Path example: `/data/data/com.piyusharyan.lonar_12/files/models/`

### Network Requirements

- **Internet required** on first launch only
- After download, works offline
- Recommend WiFi for 2GB+ downloads
- Cellular data will work but uses user's data plan

## 🐛 Troubleshooting

### "Failed to download model"

**Check:**
1. Device has internet connection
2. Sufficient storage (~2.5 GB free)
3. Hugging Face is accessible

**Fix:**
```kotlin
// User can retry by restarting app
// Or manually trigger download:
modelDownloader.deleteModel() // Clean any partial download
// Then call downloadModel() again
```

### "Downloaded model is invalid"

**Possible causes:**
- Download was interrupted
- File corrupted
- Wrong file format

**Fix:**
```kotlin
modelDownloader.deleteModel() // Delete corrupted file
// Restart app to re-download
```

### Model loads but app crashes

**Possible causes:**
- Insufficient RAM on device
- Background apps using memory

**Fix:**
```kotlin
// Use optimized initialization (already in code)
llm.initializeOptimized(modelPath)

// This auto-detects device capabilities and adjusts:
// - Context size
// - Thread count
// - Batch size
```

## 📱 User Experience

### What Users See

**First Launch:**
```
Starting...
    ↓
Downloading model from Hugging Face...
[========>                    ] 30%
634.5 MB / 2.1 GB
    ↓
Verifying model...
    ↓
Initializing AI model...
    ↓
✓ Ready!
Device: HIGH_END | 8 cores | 8192MB RAM
```

**Subsequent Launches:**
```
Starting...
    ↓
Verifying model...
    ↓
Initializing AI model...
    ↓
✓ Ready!
Device: HIGH_END | 8 cores | 8192MB RAM
```

## 🎯 Testing Checklist

Before shipping:

- [ ] Test first launch with good WiFi
- [ ] Test first launch with cellular data
- [ ] Test launch without internet (after model downloaded)
- [ ] Test with insufficient storage
- [ ] Test app uninstall/reinstall
- [ ] Test on low-end device (4GB RAM)
- [ ] Test on high-end device (8GB+ RAM)
- [ ] Check APK size is small (~10-20 MB)
- [ ] Verify model downloads to correct location
- [ ] Test model deletion and re-download

## 🚀 Next Steps (Optional Enhancements)

### 1. Add WiFi-Only Mode
```kotlin
// Prevent cellular downloads
fun isWiFiConnected(context: Context): Boolean {
    val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
    val capabilities = cm.getNetworkCapabilities(cm.activeNetwork)
    return capabilities?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
}
```

### 2. Pause/Resume Downloads
```kotlin
// Use DownloadManager for system-level pause/resume
val request = DownloadManager.Request(Uri.parse(modelUrl))
    .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
```

### 3. Multiple Model Support
```kotlin
// Download and switch between models
enum class ModelType(val url: String, val fileName: String) {
    PHI3_MINI("...", "phi-3-mini-q4.gguf"),
    PHI2("...", "phi-2-q4.gguf"),
    LLAMA2("...", "llama-2-7b-q4.gguf")
}
```

### 4. Model Updates
```kotlin
// Check if a newer version is available
suspend fun checkForModelUpdate(currentVersion: String): Boolean {
    // Query Hugging Face API
    // Compare versions
    // Prompt user to update
}
```

### 5. Background Downloads
```kotlin
// Use WorkManager for background downloading
class ModelDownloadWorker : CoroutineWorker() {
    override suspend fun doWork(): Result {
        modelDownloader.downloadModel { _, _, _ -> }
        return Result.success()
    }
}
```

## 📚 Documentation

- **Detailed Guide**: [RUNTIME_MODEL_DOWNLOAD.md](RUNTIME_MODEL_DOWNLOAD.md)
- **Implementation Details**: [PHI3_IMPLEMENTATION.md](PHI3_IMPLEMENTATION.md)
- **Code**: `app/src/main/java/com/piyusharyan/lonar_12/ModelDownloader.kt`

## ✅ Summary

You're now using the **production-recommended approach** for handling large GGUF models on Android:

- ✅ Small APK size
- ✅ Runtime downloads from Hugging Face
- ✅ Saved to app's private storage
- ✅ Loaded via absolute path in JNI
- ✅ User-controlled storage
- ✅ Same architecture as professional apps

**Same method used by:**
- llama.cpp Android demos
- MLC-based apps
- Ollama mobile experiments

**Happy coding! 🚀**
