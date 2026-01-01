package com.piyusharyan.lonar_12

import android.content.Context
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL

/**
 * Handles downloading GGUF models from Hugging Face at runtime
 * This is the RECOMMENDED approach for production Android apps
 */
class ModelDownloader(private val context: Context) {

    companion object {
        private const val TAG = "ModelDownloader"
        
        // Qwen 2.5 0.5B Instruct Q2_K - Ultra-fast small model (~300MB)
        const val DEFAULT_MODEL_URL = "https://huggingface.co/Qwen/Qwen2.5-0.5B-Instruct-GGUF/resolve/main/qwen2.5-0.5b-instruct-q2_k.gguf"
        const val MODEL_FILE_NAME = "qwen2.5-0.5b-instruct-q2_k.gguf"
        
        // Alternative larger model if needed
        const val MINI_MODEL_URL = "https://huggingface.co/Qwen/Qwen1.5-0.5B-Chat-GGUF/resolve/main/qwen1_5-0_5b-chat-q4_0.gguf"
        const val MINI_MODEL_NAME = "qwen1_5-0_5b-chat-q4_0.gguf"
    }

    private val modelsDir = File(context.filesDir, "models")

    init {
        // Create models directory if it doesn't exist
        if (!modelsDir.exists()) {
            modelsDir.mkdirs()
            Log.d(TAG, "Created models directory: ${modelsDir.absolutePath}")
        }
    }

    /**
     * Download model from Hugging Face with progress tracking
     * @param modelUrl URL to download the model from
     * @param fileName Name to save the model as
     * @param progressCallback Called with (bytesDownloaded, totalBytes, percentage)
     * @return Absolute path to the downloaded model file, or null on failure
     */
    suspend fun downloadModel(
        modelUrl: String = DEFAULT_MODEL_URL,
        fileName: String = MODEL_FILE_NAME,
        progressCallback: (bytesDownloaded: Long, totalBytes: Long, percentage: Int) -> Unit
    ): String? = withContext(Dispatchers.IO) {
        val modelFile = File(modelsDir, fileName)

        // If model already exists and is valid, skip download
        if (modelFile.exists() && modelFile.length() > 0) {
            Log.d(TAG, "Model already exists: ${modelFile.absolutePath} (${formatBytes(modelFile.length())})")
            progressCallback(modelFile.length(), modelFile.length(), 100)
            return@withContext modelFile.absolutePath
        }

        var connection: HttpURLConnection? = null
        var outputStream: FileOutputStream? = null

        try {
            Log.d(TAG, "Starting download from: $modelUrl")
            
            val url = URL(modelUrl)
            connection = url.openConnection() as HttpURLConnection
            connection.connectTimeout = 30000 // 30 seconds
            connection.readTimeout = 30000
            connection.requestMethod = "GET"
            
            // Follow redirects (important for Hugging Face URLs)
            connection.instanceFollowRedirects = true
            
            connection.connect()

            val responseCode = connection.responseCode
            if (responseCode != HttpURLConnection.HTTP_OK) {
                Log.e(TAG, "Server returned HTTP $responseCode: ${connection.responseMessage}")
                return@withContext null
            }

            val totalBytes = connection.contentLengthLong
            Log.d(TAG, "Total file size: ${formatBytes(totalBytes)}")

            // Start downloading
            connection.inputStream.use { input ->
                outputStream = FileOutputStream(modelFile)
                outputStream?.use { output ->
                    val buffer = ByteArray(8192)
                    var bytesRead: Int
                    var totalBytesRead = 0L
                    var lastPercentage = 0

                    while (input.read(buffer).also { bytesRead = it } != -1) {
                        output.write(buffer, 0, bytesRead)
                        totalBytesRead += bytesRead

                        // Calculate progress
                        val percentage = if (totalBytes > 0) {
                            ((totalBytesRead * 100) / totalBytes).toInt()
                        } else {
                            0
                        }

                        // Report progress if changed
                        if (percentage != lastPercentage || totalBytesRead % (10 * 1024 * 1024) == 0L) {
                            progressCallback(totalBytesRead, totalBytes, percentage)
                            Log.d(TAG, "Download progress: $percentage% (${formatBytes(totalBytesRead)}/${formatBytes(totalBytes)})")
                            lastPercentage = percentage
                        }
                    }

                    output.flush()
                }
            }

            Log.d(TAG, "Download completed successfully: ${modelFile.absolutePath}")
            progressCallback(modelFile.length(), totalBytes, 100)
            return@withContext modelFile.absolutePath

        } catch (e: Exception) {
            Log.e(TAG, "Download failed", e)
            
            // Clean up partial download
            if (modelFile.exists()) {
                modelFile.delete()
                Log.d(TAG, "Cleaned up partial download")
            }
            
            return@withContext null
            
        } finally {
            outputStream?.close()
            connection?.disconnect()
        }
    }

    /**
     * Check if model file exists
     */
    fun isModelDownloaded(fileName: String = MODEL_FILE_NAME): Boolean {
        val modelFile = File(modelsDir, fileName)
        return modelFile.exists() && modelFile.length() > 0
    }

    /**
     * Get the absolute path to a model file
     */
    fun getModelPath(fileName: String = MODEL_FILE_NAME): String {
        return File(modelsDir, fileName).absolutePath
    }

    /**
     * Get model file size in bytes
     */
    fun getModelSize(fileName: String = MODEL_FILE_NAME): Long {
        val modelFile = File(modelsDir, fileName)
        return if (modelFile.exists()) modelFile.length() else 0
    }

    /**
     * Delete a downloaded model file
     */
    fun deleteModel(fileName: String = MODEL_FILE_NAME): Boolean {
        val modelFile = File(modelsDir, fileName)
        return if (modelFile.exists()) {
            val deleted = modelFile.delete()
            if (deleted) {
                Log.d(TAG, "Deleted model: ${modelFile.absolutePath}")
            }
            deleted
        } else {
            true
        }
    }

    /**
     * Get list of all downloaded models
     */
    fun getDownloadedModels(): List<String> {
        return modelsDir.listFiles()?.map { it.name } ?: emptyList()
    }

    /**
     * Get total size of all downloaded models
     */
    fun getTotalModelsSize(): Long {
        return modelsDir.listFiles()?.sumOf { it.length() } ?: 0L
    }

    /**
     * Format bytes to human-readable string
     */
    private fun formatBytes(bytes: Long): String {
        return when {
            bytes < 1024 -> "$bytes B"
            bytes < 1024 * 1024 -> String.format("%.2f KB", bytes / 1024.0)
            bytes < 1024 * 1024 * 1024 -> String.format("%.2f MB", bytes / (1024.0 * 1024.0))
            else -> String.format("%.2f GB", bytes / (1024.0 * 1024.0 * 1024.0))
        }
    }
}
