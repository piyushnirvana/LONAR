package com.piyusharyan.lonar_12

import android.content.Context
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import org.json.JSONObject
import org.vosk.Model
import org.vosk.Recognizer
import org.vosk.android.RecognitionListener
import org.vosk.android.SpeechService
import org.vosk.android.StorageService
import java.io.File
import java.io.IOException

/**
 * Vosk-based offline speech recognition wrapper
 * 
 * Usage:
 * 1. Initialize with context
 * 2. Call downloadModel() if model not present
 * 3. Call initialize() to load the model
 * 4. Call startListening() to begin recognition
 * 5. Collect results from recognitionResult StateFlow
 */
class VoiceRecognizer(private val context: Context) {
    
    companion object {
        private const val TAG = "VoiceRecognizer"
        // Using Indian English model for better accent recognition
        private const val MODEL_NAME = "vosk-model-small-en-in-0.4"
        private const val MODEL_URL = "https://alphacephei.com/vosk/models/$MODEL_NAME.zip"
        private const val SAMPLE_RATE = 16000f
    }
    
    // Recognition states
    sealed class RecognitionState {
        object Idle : RecognitionState()
        object Listening : RecognitionState()
        object Processing : RecognitionState()
        data class Error(val message: String) : RecognitionState()
    }
    
    // Model download states
    sealed class ModelState {
        object NotDownloaded : ModelState()
        data class Downloading(val progress: Int) : ModelState()
        object Downloaded : ModelState()
        object Initializing : ModelState()
        object Ready : ModelState()
        data class Error(val message: String) : ModelState()
    }
    
    private var model: Model? = null
    private var speechService: SpeechService? = null
    
    private val _recognitionState = MutableStateFlow<RecognitionState>(RecognitionState.Idle)
    val recognitionState: StateFlow<RecognitionState> = _recognitionState.asStateFlow()
    
    private val _modelState = MutableStateFlow<ModelState>(ModelState.NotDownloaded)
    val modelState: StateFlow<ModelState> = _modelState.asStateFlow()
    
    private val _recognitionResult = MutableStateFlow("")
    val recognitionResult: StateFlow<String> = _recognitionResult.asStateFlow()
    
    private val _partialResult = MutableStateFlow("")
    val partialResult: StateFlow<String> = _partialResult.asStateFlow()
    
    private val modelDir: File
        get() = File(context.filesDir, "vosk-models")
    
    private val modelPath: File
        get() = File(modelDir, MODEL_NAME)
    
    /**
     * Check if model is already downloaded
     */
    fun isModelDownloaded(): Boolean {
        return modelPath.exists() && modelPath.isDirectory
    }
    
    /**
     * Download the Vosk model from the server via HTTP
     */
    suspend fun downloadModel(
        onProgress: (bytesDownloaded: Long, totalBytes: Long, percentage: Int) -> Unit = { _, _, _ -> }
    ): Boolean = withContext(Dispatchers.IO) {
        try {
            if (isModelDownloaded()) {
                Log.d(TAG, "Model already exists")
                _modelState.value = ModelState.Downloaded
                return@withContext true
            }
            
            _modelState.value = ModelState.Downloading(0)
            
            // Create model directory
            if (!modelDir.exists()) {
                modelDir.mkdirs()
            }
            
            val zipFile = File(modelDir, "$MODEL_NAME.zip")
            
            Log.d(TAG, "Downloading from: $MODEL_URL")
            
            val url = java.net.URL(MODEL_URL)
            val connection = url.openConnection() as java.net.HttpURLConnection
            connection.connectTimeout = 30000
            connection.readTimeout = 60000
            connection.connect()
            
            val totalBytes = connection.contentLengthLong
            var bytesDownloaded = 0L
            
            connection.inputStream.use { input ->
                zipFile.outputStream().use { output ->
                    val buffer = ByteArray(8192)
                    var bytesRead: Int
                    while (input.read(buffer).also { bytesRead = it } != -1) {
                        output.write(buffer, 0, bytesRead)
                        bytesDownloaded += bytesRead
                        val percentage = if (totalBytes > 0) {
                            ((bytesDownloaded * 100) / totalBytes).toInt()
                        } else 0
                        _modelState.value = ModelState.Downloading(percentage)
                        onProgress(bytesDownloaded, totalBytes, percentage)
                    }
                }
            }
            
            Log.d(TAG, "Download complete, extracting...")
            
            // Extract zip file
            java.util.zip.ZipInputStream(zipFile.inputStream()).use { zis ->
                var entry = zis.nextEntry
                while (entry != null) {
                    val entryFile = File(modelDir, entry.name)
                    if (entry.isDirectory) {
                        entryFile.mkdirs()
                    } else {
                        entryFile.parentFile?.mkdirs()
                        entryFile.outputStream().use { output ->
                            zis.copyTo(output)
                        }
                    }
                    entry = zis.nextEntry
                }
            }
            
            // Delete zip file
            zipFile.delete()
            
            Log.d(TAG, "Model extracted successfully")
            _modelState.value = ModelState.Downloaded
            true
            
        } catch (e: Exception) {
            Log.e(TAG, "Download failed", e)
            _modelState.value = ModelState.Error("Download failed: ${e.message}")
            false
        }
    }
    
    /**
     * Initialize the Vosk model
     */
    suspend fun initialize(): Boolean = withContext(Dispatchers.IO) {
        try {
            if (!isModelDownloaded()) {
                _modelState.value = ModelState.Error("Model not downloaded")
                return@withContext false
            }
            
            _modelState.value = ModelState.Initializing
            Log.d(TAG, "Initializing model from: ${modelPath.absolutePath}")
            
            model = Model(modelPath.absolutePath)
            
            _modelState.value = ModelState.Ready
            Log.d(TAG, "Model initialized successfully")
            true
            
        } catch (e: IOException) {
            Log.e(TAG, "Failed to initialize model", e)
            _modelState.value = ModelState.Error("Init failed: ${e.message}")
            false
        }
    }
    
    /**
     * Start listening for speech
     */
    fun startListening(
        onResult: (String) -> Unit = {},
        onPartial: (String) -> Unit = {}
    ) {
        val currentModel = model
        if (currentModel == null) {
            Log.e(TAG, "Model not initialized")
            _recognitionState.value = RecognitionState.Error("Model not initialized")
            return
        }
        
        try {
            val recognizer = Recognizer(currentModel, SAMPLE_RATE)
            
            speechService = SpeechService(recognizer, SAMPLE_RATE).apply {
                startListening(object : RecognitionListener {
                    override fun onPartialResult(hypothesis: String?) {
                        hypothesis?.let {
                            try {
                                val json = JSONObject(it)
                                val partial = json.optString("partial", "")
                                if (partial.isNotEmpty()) {
                                    _partialResult.value = partial
                                    onPartial(partial)
                                }
                            } catch (e: Exception) {
                                Log.e(TAG, "Failed to parse partial result", e)
                            }
                        }
                    }
                    
                    override fun onResult(hypothesis: String?) {
                        hypothesis?.let {
                            try {
                                val json = JSONObject(it)
                                val text = json.optString("text", "")
                                if (text.isNotEmpty()) {
                                    _recognitionResult.value = text
                                    onResult(text)
                                }
                            } catch (e: Exception) {
                                Log.e(TAG, "Failed to parse result", e)
                            }
                        }
                    }
                    
                    override fun onFinalResult(hypothesis: String?) {
                        hypothesis?.let {
                            try {
                                val json = JSONObject(it)
                                val text = json.optString("text", "")
                                if (text.isNotEmpty()) {
                                    _recognitionResult.value = text
                                    onResult(text)
                                }
                            } catch (e: Exception) {
                                Log.e(TAG, "Failed to parse final result", e)
                            }
                        }
                        _recognitionState.value = RecognitionState.Processing
                    }
                    
                    override fun onError(exception: Exception?) {
                        Log.e(TAG, "Recognition error", exception)
                        _recognitionState.value = RecognitionState.Error(
                            exception?.message ?: "Unknown error"
                        )
                    }
                    
                    override fun onTimeout() {
                        Log.d(TAG, "Recognition timeout")
                        _recognitionState.value = RecognitionState.Idle
                    }
                })
            }
            
            _recognitionState.value = RecognitionState.Listening
            _partialResult.value = ""
            Log.d(TAG, "Started listening...")
            
        } catch (e: Exception) {
            Log.e(TAG, "Failed to start listening", e)
            _recognitionState.value = RecognitionState.Error("Start failed: ${e.message}")
        }
    }
    
    /**
     * Stop listening
     */
    fun stopListening() {
        try {
            speechService?.stop()
            speechService = null
            _recognitionState.value = RecognitionState.Idle
            Log.d(TAG, "Stopped listening")
        } catch (e: Exception) {
            Log.e(TAG, "Error stopping recognition", e)
        }
    }
    
    /**
     * Check if currently listening
     */
    fun isListening(): Boolean {
        return _recognitionState.value == RecognitionState.Listening
    }
    
    /**
     * Release all resources
     */
    fun release() {
        try {
            stopListening()
            model?.close()
            model = null
            _modelState.value = ModelState.NotDownloaded
            Log.d(TAG, "Resources released")
        } catch (e: Exception) {
            Log.e(TAG, "Error releasing resources", e)
        }
    }
    
    /**
     * Get model size in MB
     */
    fun getModelSizeMB(): Double {
        return if (modelPath.exists()) {
            getDirectorySize(modelPath) / (1024.0 * 1024.0)
        } else 0.0
    }
    
    private fun getDirectorySize(dir: File): Long {
        var size = 0L
        dir.listFiles()?.forEach { file ->
            size += if (file.isDirectory) {
                getDirectorySize(file)
            } else {
                file.length()
            }
        }
        return size
    }
}
