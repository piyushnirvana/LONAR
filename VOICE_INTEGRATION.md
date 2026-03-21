# Voice Integration for LONAR

This document describes the voice capabilities added to the LONAR chatbot, using **Vosk** for speech-to-text (STT) and **Android TTS** for text-to-speech (TTS).

## 🎤 Features

### Speech-to-Text (Vosk)

- **Offline recognition** - Works without internet after model download
- **Real-time transcription** - Shows partial results as you speak
- **Small model size** - ~20MB Indian English model
- **Optimized for Indian accents** - Uses the `vosk-model-small-en-in-0.4` model
- **High accuracy** - Better recognition for Indian English speakers

### Text-to-Speech

- **Android TTS fallback** - Uses the built-in Android TTS engine
- **Piper TTS ready** - Native integration stub for future Piper support
- **Auto-speak option** - Automatically speaks bot responses
- **Manual speak** - Tap speaker icon on any bot message

## 📱 UI Components

### Voice Controls

1. **Microphone Button** (Left of text input)

   - Tap to start voice recognition
   - Tap again to stop and send recognized text
   - Shows pulsing animation while listening

2. **Auto-Speak Toggle** (Top left header)

   - 🔊 Enabled: Bot responses are spoken automatically
   - 🔇 Disabled: Silent mode, tap speaker icon to hear

3. **Speaker Icon** (Next to bot messages)
   - Tap to hear any bot message
   - Tap again to stop playback

### Visual Indicators

- **Listening Card** - Shows when actively listening with partial transcription
- **Voice Model Download** - Progress indicator during model download
- **Permission Request** - Prompts for microphone permission on first use

## 🔧 Technical Implementation

### Files Added

```
app/src/main/java/com/piyusharyan/lonar_12/
├── VoiceRecognizer.kt      # Vosk STT wrapper
├── PiperTTS.kt             # TTS wrapper (Piper + Android fallback)

app/src/main/cpp/
├── piper_tts_jni.cpp       # Native Piper JNI bridge (stub)
```

### Files Modified

```
app/build.gradle.kts         # Added Vosk dependency
app/src/main/AndroidManifest.xml  # Added RECORD_AUDIO permission
app/src/main/cpp/CMakeLists.txt   # Added piper_tts library
app/src/main/java/.../MainActivity.kt  # Voice UI integration
```

### Dependencies

```kotlin
// Vosk for offline speech recognition
implementation("com.alphacephei:vosk-android:0.3.47")

// Coroutines for async operations
implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.7.3")
```

### Permissions

```xml
<uses-permission android:name="android.permission.RECORD_AUDIO" />
<uses-feature android:name="android.hardware.microphone" android:required="false" />
```

## 📥 Model Downloads

### Vosk Model

- **Name**: `vosk-model-small-en-in-0.4`
- **Size**: ~20 MB
- **Source**: https://alphacephei.com/vosk/models
- **Location**: `context.filesDir/vosk-models/`
- **Language**: English (India) - Optimized for Indian accents

### Piper Voice (Future)

- **Name**: `en_US-lessac-medium`
- **Size**: ~60 MB
- **Source**: https://huggingface.co/rhasspy/piper-voices
- **Location**: `context.filesDir/piper-voices/`

## 🚀 Usage

### Voice Input Flow

1. User taps microphone button
2. If first time: Permission dialog appears
3. If model not downloaded: Auto-download starts (~50MB)
4. Listening begins with visual indicator
5. User speaks their message
6. Partial transcription appears in real-time
7. User taps stop (or speech ends)
8. Recognized text is sent to LLM

### Voice Output Flow

1. LLM generates response
2. If auto-speak enabled: Response is spoken immediately
3. If disabled: User can tap speaker icon to hear

## ⚙️ Configuration

### VoiceRecognizer Settings

```kotlin
companion object {
    private const val MODEL_NAME = "vosk-model-small-en-us-0.15"
    private const val SAMPLE_RATE = 16000f
}
```

### TTS Settings

```kotlin
companion object {
    private const val SAMPLE_RATE = 22050  // For Piper
}
```

## 🔮 Future Improvements

### Full Piper Integration

Currently uses Android TTS as fallback. For neural TTS with Piper:

1. **Add ONNX Runtime** for Android
2. **Build piper-phonemize** library
3. **Include espeak-ng** data files
4. **Update CMakeLists.txt** with full Piper build

### Voice Activity Detection

- Automatic speech end detection
- No need to tap stop button

### Multi-language Support

- Download additional Vosk models
- Language selection in settings

### Wake Word Detection

- "Hey Lonar" wake word
- Hands-free operation

## 🐛 Troubleshooting

### "Microphone permission denied"

- Go to Settings > Apps > LONAR > Permissions
- Enable Microphone permission

### "Voice model download failed"

- Check internet connection
- Ensure sufficient storage (~50MB needed)
- Try again later if server is unavailable

### "Recognition not working"

- Speak clearly and close to the microphone
- Reduce background noise
- Check that Vosk model is fully downloaded

### "TTS not speaking"

- Check device volume
- Ensure Android TTS is installed
- Try enabling system TTS in Settings > Accessibility

## 📊 Memory Usage

| Component    | RAM Usage |
| ------------ | --------- |
| Vosk Model   | ~100 MB   |
| Audio Buffer | ~1 MB     |
| Android TTS  | ~10 MB    |

**Total additional memory**: ~110 MB

This is in addition to the LLM model memory (~2.9 GB).

## ✅ Checklist

- [x] Vosk dependency added
- [x] VoiceRecognizer wrapper created
- [x] TTS integration (Android fallback)
- [x] Microphone permission handling
- [x] Voice UI components
- [x] Model download with progress
- [x] Auto-speak toggle
- [x] Manual speak button
- [x] Piper native stub
- [ ] Full Piper integration
- [ ] Wake word detection
- [ ] Multi-language support
