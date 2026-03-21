# Vosk Voice Recognition - Setup & Troubleshooting Guide

## 🎤 Vosk Model Information

**Model Used**: `vosk-model-small-en-in-0.4`

### Model Details

- **Language**: English (India) - Optimized for Indian accents
- **Size**: ~20 MB (compressed), ~40 MB (extracted)
- **Type**: Small lightweight model optimized for mobile
- **Quality**: Excellent accuracy for Indian English speakers
- **Speed**: Fast, real-time recognition
- **Download URL**: https://alphacephei.com/vosk/models/vosk-model-small-en-in-0.4.zip
- **Storage Location**: `{app_data}/vosk-models/vosk-model-small-en-in-0.4/`

### Why This Model?

1. **Indian English Optimized** - Trained specifically for Indian accents and pronunciation
2. **Small Size** - Only 20MB, perfect for mobile (US model is 50MB+)
3. **Offline** - Works completely offline once downloaded
4. **Fast** - Real-time transcription even on mid-range devices
5. **Accurate** - Better recognition for Indian English speakers than generic models
6. **Well-Tested** - Standard model used in many Indian Android apps

## 🔧 Setup Steps

### 1. First Launch

When you tap the microphone button for the first time:

1. **Permission Request** - Grant microphone permission when prompted
2. **Auto-Download** - Vosk Indian English model downloads automatically (~20MB)
3. **Progress Bar** - Shows download progress (0-100%)
4. **Initialization** - Model loads into memory (~2-3 seconds)
5. **Ready** - Microphone button turns active

### 2. Manual Model Download (If Auto-Download Fails)

If the automatic download doesn't work, you can manually place the model:

```bash
# 1. Download the model
wget https://alphacephei.com/vosk/models/vosk-model-small-en-in-0.4.zip

# 2. Extract it
unzip vosk-model-small-en-in-0.4.zip

# 3. Push to device using adb
adb push vosk-model-small-en-in-0.4 /sdcard/
adb shell run-as com.piyusharyan.lonar_12 cp -r /sdcard/vosk-model-small-en-in-0.4 /data/data/com.piyusharyan.lonar_12/files/vosk-models/
```

## 🐛 Troubleshooting

### Problem: "Vosk is not working"

#### Symptom 1: Microphone button does nothing

**Causes**:

- Microphone permission not granted
- Vosk model not downloaded
- Model download failed

**Solutions**:

1. Check logcat: `adb logcat | grep VoiceRecognizer`
2. Verify permission: Settings > Apps > LONAR > Permissions > Microphone
3. Check model exists:
   ```bash
   adb shell ls /data/data/com.piyusharyan.lonar_12/files/vosk-models/
   ```

#### Symptom 2: "Model download failed"

**Causes**:

- No internet connection
- Server temporarily unavailable
- Insufficient storage space

**Solutions**:

1. Check internet: Ensure WiFi/data is enabled
2. Check storage: Need at least 200MB free
3. Check logcat for specific error:
   ```bash
   adb logcat | grep "VoiceRecognizer.*Download"
   ```

#### Symptom 3: "Model not initialized" error

**Causes**:

- Model files corrupted
- Incomplete download
- Wrong model path

**Solutions**:

1. Delete and re-download:
   ```bash
   adb shell rm -rf /data/data/com.piyusharyan.lonar_12/files/vosk-models
   ```
2. Restart the app
3. Model will auto-download again

#### Symptom 4: No recognition results

**Causes**:

- Microphone hardware issue
- Background noise too loud
- Speaking too quietly
- Wrong language (model is English only)

**Solutions**:

1. Test microphone: Use another app (e.g., Voice Recorder)
2. Speak clearly and close to mic
3. Reduce background noise
4. Check audio level in logcat:
   ```bash
   adb logcat | grep -i "audio\|recogni"
   ```

#### Symptom 5: Recognition is slow

**Causes**:

- Low-end device
- Model not fully loaded
- Memory pressure from LLM

**Solutions**:

1. Ensure sufficient RAM (4GB+ recommended)
2. Close other apps
3. Wait for model to fully initialize
4. Check device resources:
   ```bash
   adb shell dumpsys meminfo com.piyusharyan.lonar_12
   ```

### Problem: "Partial results appear but final result doesn't send"

**Cause**:

- Recognition timeout
- Speech endpoint detection issue

**Solution**:

- Tap the Stop button (red microphone) to force send
- Speak more clearly with distinct pauses
- Update `SAMPLE_RATE` if needed (currently 16000Hz)

## 📱 Alternative: Using Pre-bundled Model

If you want to bundle the Vosk model in your APK (not recommended due to size):

1. Download model: `vosk-model-small-en-us-0.15.zip`
2. Extract to: `app/src/main/assets/vosk-model-small-en-us-0.15/`
3. Update `VoiceRecognizer.kt`:

```kotlin
suspend fun initializeFromAssets(): Boolean = withContext(Dispatchers.IO) {
    try {
        // Copy from assets to internal storage
        val assetManager = context.assets
        val files = assetManager.list("vosk-model-small-en-us-0.15")

        if (files.isNullOrEmpty()) {
            return@withContext false
        }

        modelPath.mkdirs()

        for (filename in files) {
            val inStream = assetManager.open("vosk-model-small-en-us-0.15/$filename")
            val outFile = File(modelPath, filename)

            inStream.use { input ->
                outFile.outputStream().use { output ->
                    input.copyTo(output)
                }
            }
        }

        // Now initialize normally
        initialize()
    } catch (e: Exception) {
        Log.e(TAG, "Failed to copy from assets", e)
        false
    }
}
```

**Note**: This will increase APK size by ~50MB!

## 🔍 Debugging Commands

### Check if model is downloaded

```bash
adb shell ls -lh /data/data/com.piyusharyan.lonar_12/files/vosk-models/
```

### View VoiceRecognizer logs

```bash
adb logcat -s VoiceRecognizer:V
```

### Monitor audio input

```bash
adb logcat | grep -E "VoiceRecognizer|AudioRecord|Mic"
```

### Check memory usage

```bash
adb shell dumpsys meminfo com.piyusharyan.lonar_12 | grep -E "TOTAL|Native"
```

### Clear all voice data

```bash
adb shell run-as com.piyusharyan.lonar_12 rm -rf /data/data/com.piyusharyan.lonar_12/files/vosk-models
```

## 📊 Memory & Performance

### Expected Memory Usage

- **Model on disk**: ~100 MB
- **Model in RAM**: ~100 MB
- **Audio buffers**: ~1-2 MB
- **Total**: ~100-110 MB

### Expected Performance

- **Model load time**: 3-5 seconds
- **Recognition latency**: <500ms
- **Accuracy**: ~85-95% for clear speech

### Device Requirements

- **Minimum RAM**: 3GB (2GB model + 1GB voice)
- **Recommended RAM**: 4GB+
- **Storage**: 200MB free
- **Android Version**: API 30+ (Android 11+)

## 🌐 Alternative Models

If you need different languages or better quality:

### Other English Models

- `vosk-model-en-us-0.22` - Better quality, 1.8GB
- `vosk-model-en-us-0.22-lgraph` - Best quality, 128MB

### Other Languages

- `vosk-model-small-de-0.15` - German, 45MB
- `vosk-model-small-fr-0.22` - French, 39MB
- `vosk-model-small-es-0.42` - Spanish, 34MB
- `vosk-model-small-cn-0.22` - Chinese, 56MB
- `vosk-model-small-hi-0.22` - Hindi, 40MB

To use a different model, update `VoiceRecognizer.kt`:

```kotlin
companion object {
    private const val MODEL_NAME = "vosk-model-small-de-0.15"  // Change here
    private const val MODEL_URL = "https://alphacephei.com/vosk/models/$MODEL_NAME.zip"
}
```

## ✅ Verification Checklist

Before reporting an issue, verify:

- [ ] Microphone permission granted
- [ ] Internet connection available (for first download)
- [ ] At least 200MB storage free
- [ ] Model files exist in correct directory
- [ ] No errors in logcat
- [ ] Microphone works in other apps
- [ ] Device has sufficient RAM (3GB+)
- [ ] Speaking clearly and in English

## 📚 Resources

- **Vosk Official**: https://alphacephei.com/vosk/
- **Model Repository**: https://alphacephei.com/vosk/models
- **Android API Docs**: https://github.com/alphacep/vosk-android-demo
- **Issue Tracker**: https://github.com/alphacep/vosk-api/issues

## 💡 Pro Tips

1. **Quick Test**: Say a simple phrase like "hello world" to test recognition
2. **Patience**: First initialization takes 3-5 seconds
3. **Network**: Download on WiFi to save mobile data (~50MB)
4. **Storage**: Model only downloads once, then stays on device
5. **Quality**: Speak clearly, avoid background noise for best results
