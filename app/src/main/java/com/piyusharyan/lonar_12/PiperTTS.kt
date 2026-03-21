package com.piyusharyan.lonar_12

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Piper-based offline text-to-speech wrapper
 * 
 * Piper is a fast, local neural text to speech system.
 * This wrapper handles model loading and audio playback.
 * 
 * Usage:
 * 1. Initialize with context
 * 2. Call downloadVoice() if model not present
 * 3. Call initialize() to load the model
 * 4. Call speak(text) to synthesize and play speech
 */
class PiperTTS(private val context: Context) {
    
    companion object {
        private const val TAG = "PiperTTS"
        
        // Piper voice models - using a good quality English voice
        private const val VOICE_NAME = "en_US-lessac-medium"
        private const val VOICE_MODEL_URL = "https://huggingface.co/rhasspy/piper-voices/resolve/main/en/en_US/lessac/medium/en_US-lessac-medium.onnx"
        private const val VOICE_CONFIG_URL = "https://huggingface.co/rhasspy/piper-voices/resolve/main/en/en_US/lessac/medium/en_US-lessac-medium.onnx.json"
        
        // Audio configuration
        private const val SAMPLE_RATE = 22050
        
        init {
            try {
                System.loadLibrary("piper_tts")
                Log.d(TAG, "Piper native library loaded")
            } catch (e: UnsatisfiedLinkError) {
                Log.e(TAG, "Failed to load piper_tts library", e)
            }
        }
    }
    
    // TTS states
    sealed class TTSState {
        object Idle : TTSState()
        object Speaking : TTSState()
        object Synthesizing : TTSState()
        data class Error(val message: String) : TTSState()
    }
    
    // Model states
    sealed class ModelState {
        object NotDownloaded : ModelState()
        data class Downloading(val progress: Int) : ModelState()
        object Downloaded : ModelState()
        object Initializing : ModelState()
        object Ready : ModelState()
        data class Error(val message: String) : ModelState()
    }
    
    private val _ttsState = MutableStateFlow<TTSState>(TTSState.Idle)
    val ttsState: StateFlow<TTSState> = _ttsState.asStateFlow()
    
    private val _modelState = MutableStateFlow<ModelState>(ModelState.NotDownloaded)
    val modelState: StateFlow<ModelState> = _modelState.asStateFlow()
    
    private var audioTrack: AudioTrack? = null
    private var isInitialized = false
    
    private val voiceDir: File
        get() = File(context.filesDir, "piper-voices")
    
    private val modelPath: File
        get() = File(voiceDir, "$VOICE_NAME.onnx")
    
    private val configPath: File
        get() = File(voiceDir, "$VOICE_NAME.onnx.json")
    
    // Native methods
    private external fun nativeInitialize(modelPath: String, configPath: String): Boolean
    private external fun nativeSynthesize(text: String): ShortArray?
    private external fun nativeRelease()
    private external fun nativeIsReady(): Boolean
    
    /**
     * Check if voice model is already downloaded
     */
    fun isVoiceDownloaded(): Boolean {
        return modelPath.exists() && configPath.exists()
    }
    
    /**
     * Download the Piper voice model
     */
    suspend fun downloadVoice(
        onProgress: (bytesDownloaded: Long, totalBytes: Long, percentage: Int) -> Unit = { _, _, _ -> }
    ): Boolean = withContext(Dispatchers.IO) {
        try {
            if (isVoiceDownloaded()) {
                Log.d(TAG, "Voice already downloaded")
                _modelState.value = ModelState.Downloaded
                return@withContext true
            }
            
            _modelState.value = ModelState.Downloading(0)
            
            // Create voice directory
            if (!voiceDir.exists()) {
                voiceDir.mkdirs()
            }
            
            // Download model file
            Log.d(TAG, "Downloading voice model...")
            if (!downloadFile(VOICE_MODEL_URL, modelPath) { bytes, total, pct ->
                _modelState.value = ModelState.Downloading(pct / 2) // First half
                onProgress(bytes, total, pct / 2)
            }) {
                _modelState.value = ModelState.Error("Failed to download voice model")
                return@withContext false
            }
            
            // Download config file
            Log.d(TAG, "Downloading voice config...")
            if (!downloadFile(VOICE_CONFIG_URL, configPath) { bytes, total, pct ->
                _modelState.value = ModelState.Downloading(50 + pct / 2) // Second half
                onProgress(bytes, total, 50 + pct / 2)
            }) {
                _modelState.value = ModelState.Error("Failed to download voice config")
                return@withContext false
            }
            
            Log.d(TAG, "Voice download complete")
            _modelState.value = ModelState.Downloaded
            true
            
        } catch (e: Exception) {
            Log.e(TAG, "Download failed", e)
            _modelState.value = ModelState.Error("Download failed: ${e.message}")
            false
        }
    }
    
    private suspend fun downloadFile(
        url: String,
        destination: File,
        onProgress: (Long, Long, Int) -> Unit
    ): Boolean = withContext(Dispatchers.IO) {
        try {
            val connection = java.net.URL(url).openConnection() as java.net.HttpURLConnection
            connection.connectTimeout = 30000
            connection.readTimeout = 120000
            connection.setRequestProperty("User-Agent", "Lonar12-Android")
            connection.connect()
            
            val totalBytes = connection.contentLengthLong
            var bytesDownloaded = 0L
            
            connection.inputStream.use { input ->
                destination.outputStream().use { output ->
                    val buffer = ByteArray(8192)
                    var bytesRead: Int
                    while (input.read(buffer).also { bytesRead = it } != -1) {
                        output.write(buffer, 0, bytesRead)
                        bytesDownloaded += bytesRead
                        val percentage = if (totalBytes > 0) {
                            ((bytesDownloaded * 100) / totalBytes).toInt()
                        } else 0
                        onProgress(bytesDownloaded, totalBytes, percentage)
                    }
                }
            }
            
            true
        } catch (e: Exception) {
            Log.e(TAG, "File download failed: $url", e)
            false
        }
    }
    
    /**
     * Initialize the Piper TTS engine
     */
    suspend fun initialize(): Boolean = withContext(Dispatchers.IO) {
        try {
            if (!isVoiceDownloaded()) {
                _modelState.value = ModelState.Error("Voice not downloaded")
                return@withContext false
            }
            
            _modelState.value = ModelState.Initializing
            Log.d(TAG, "Initializing Piper with model: ${modelPath.absolutePath}")
            
            val success = nativeInitialize(modelPath.absolutePath, configPath.absolutePath)
            
            if (success) {
                isInitialized = true
                _modelState.value = ModelState.Ready
                Log.d(TAG, "Piper initialized successfully")
            } else {
                _modelState.value = ModelState.Error("Failed to initialize Piper")
            }
            
            success
            
        } catch (e: Exception) {
            Log.e(TAG, "Initialization failed", e)
            _modelState.value = ModelState.Error("Init failed: ${e.message}")
            false
        } catch (e: UnsatisfiedLinkError) {
            Log.e(TAG, "Native library not available", e)
            _modelState.value = ModelState.Error("Native library not loaded")
            false
        }
    }
    
    /**
     * Speak the given text
     */
    suspend fun speak(text: String): Boolean = withContext(Dispatchers.IO) {
        if (!isInitialized) {
            Log.e(TAG, "Piper not initialized")
            _ttsState.value = TTSState.Error("Not initialized")
            return@withContext false
        }
        
        if (text.isBlank()) {
            return@withContext false
        }
        
        try {
            _ttsState.value = TTSState.Synthesizing
            Log.d(TAG, "Synthesizing: $text")
            
            // Synthesize audio
            val audioData = nativeSynthesize(text)
            
            if (audioData == null || audioData.isEmpty()) {
                Log.e(TAG, "Synthesis returned no audio")
                _ttsState.value = TTSState.Error("Synthesis failed")
                return@withContext false
            }
            
            Log.d(TAG, "Synthesized ${audioData.size} samples")
            
            // Play audio
            withContext(Dispatchers.Main) {
                playAudio(audioData)
            }
            
            true
            
        } catch (e: Exception) {
            Log.e(TAG, "Speak failed", e)
            _ttsState.value = TTSState.Error("Speak failed: ${e.message}")
            false
        }
    }
    
    private fun playAudio(audioData: ShortArray) {
        try {
            // Stop any current playback
            stopSpeaking()
            
            val bufferSize = AudioTrack.getMinBufferSize(
                SAMPLE_RATE,
                AudioFormat.CHANNEL_OUT_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            )
            
            audioTrack = AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ASSISTANT)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build()
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(SAMPLE_RATE)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build()
                )
                .setBufferSizeInBytes(maxOf(bufferSize, audioData.size * 2))
                .setTransferMode(AudioTrack.MODE_STATIC)
                .build()
            
            audioTrack?.apply {
                write(audioData, 0, audioData.size)
                setNotificationMarkerPosition(audioData.size)
                setPlaybackPositionUpdateListener(object : AudioTrack.OnPlaybackPositionUpdateListener {
                    override fun onMarkerReached(track: AudioTrack?) {
                        _ttsState.value = TTSState.Idle
                    }
                    override fun onPeriodicNotification(track: AudioTrack?) {}
                })
                play()
                _ttsState.value = TTSState.Speaking
            }
            
        } catch (e: Exception) {
            Log.e(TAG, "Audio playback failed", e)
            _ttsState.value = TTSState.Error("Playback failed: ${e.message}")
        }
    }
    
    /**
     * Stop speaking
     */
    fun stopSpeaking() {
        try {
            audioTrack?.apply {
                stop()
                release()
            }
            audioTrack = null
            _ttsState.value = TTSState.Idle
        } catch (e: Exception) {
            Log.e(TAG, "Error stopping playback", e)
        }
    }
    
    /**
     * Check if currently speaking
     */
    fun isSpeaking(): Boolean {
        return _ttsState.value == TTSState.Speaking || _ttsState.value == TTSState.Synthesizing
    }
    
    /**
     * Check if ready
     */
    fun isReady(): Boolean {
        return isInitialized && _modelState.value == ModelState.Ready
    }
    
    /**
     * Release all resources
     */
    fun release() {
        try {
            stopSpeaking()
            if (isInitialized) {
                nativeRelease()
            }
            isInitialized = false
            _modelState.value = ModelState.NotDownloaded
            Log.d(TAG, "Resources released")
        } catch (e: Exception) {
            Log.e(TAG, "Error releasing resources", e)
        }
    }
    
    /**
     * Get voice model size in MB
     */
    fun getVoiceSizeMB(): Double {
        var size = 0L
        if (modelPath.exists()) size += modelPath.length()
        if (configPath.exists()) size += configPath.length()
        return size / (1024.0 * 1024.0)
    }
}

/**
 * Fallback TTS using Android's built-in TextToSpeech
 * Use this if Piper native library is not available
 */
class AndroidTTS(private val context: Context) {
    
    companion object {
        private const val TAG = "AndroidTTS"
    }
    
    private var tts: android.speech.tts.TextToSpeech? = null
    private var isReady = false
    
    private val _ttsState = MutableStateFlow<PiperTTS.TTSState>(PiperTTS.TTSState.Idle)
    val ttsState: StateFlow<PiperTTS.TTSState> = _ttsState.asStateFlow()
    
    /**
     * Initialize Android TTS
     */
    fun initialize(onReady: () -> Unit = {}) {
        tts = android.speech.tts.TextToSpeech(context) { status ->
            if (status == android.speech.tts.TextToSpeech.SUCCESS) {
                tts?.language = java.util.Locale.US
                isReady = true
                Log.d(TAG, "Android TTS initialized")
                onReady()
            } else {
                Log.e(TAG, "Android TTS init failed: $status")
            }
        }
    }
    
    /**
     * Speak text
     */
    fun speak(text: String) {
        if (!isReady || text.isBlank()) return
        
        _ttsState.value = PiperTTS.TTSState.Speaking
        
        tts?.setOnUtteranceProgressListener(object : android.speech.tts.UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {
                _ttsState.value = PiperTTS.TTSState.Speaking
            }
            override fun onDone(utteranceId: String?) {
                _ttsState.value = PiperTTS.TTSState.Idle
            }
            override fun onError(utteranceId: String?) {
                _ttsState.value = PiperTTS.TTSState.Error("TTS error")
            }
        })
        
        tts?.speak(text, android.speech.tts.TextToSpeech.QUEUE_FLUSH, null, "lonar_tts")
    }
    
    /**
     * Stop speaking
     */
    fun stop() {
        tts?.stop()
        _ttsState.value = PiperTTS.TTSState.Idle
    }
    
    /**
     * Check if speaking
     */
    fun isSpeaking(): Boolean = tts?.isSpeaking == true
    
    /**
     * Check if ready
     */
    fun isReady(): Boolean = isReady
    
    /**
     * Release resources
     */
    fun release() {
        tts?.stop()
        tts?.shutdown()
        tts = null
        isReady = false
    }
}
