package com.piyusharyan.lonar_12

import android.content.Context
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.IOException

/**
 * Helper class for managing model files
 */
class ModelManager(private val context: Context) {

    companion object {
        private const val TAG = "ModelManager"
        private const val MODEL_ASSET_NAME = "qwen1_5-1_8b-chat-q4_0.gguf"
        private const val MODEL_FILE_NAME = "qwen1_5-1_8b-chat-q4_0.gguf"
    }

    /**
     * Get the model file path
     * Returns the path if model exists, null if needs to be copied
     */
    fun getModelPath(): String {
        val modelFile = File(context.filesDir, MODEL_FILE_NAME)
        return modelFile.absolutePath
    }

    /**
     * Check if model is already copied to internal storage
     */
    fun isModelCopied(): Boolean {
        val modelFile = File(context.filesDir, MODEL_FILE_NAME)
        return modelFile.exists() && modelFile.length() > 0
    }

    /**
     * Copy model from assets to internal storage with progress callback
     * @param progressCallback Called with progress percentage (0-100)
     * @return Path to the copied model file, or null on failure
     */
    suspend fun copyModelFromAssets(progressCallback: (Int) -> Unit): String? = withContext(Dispatchers.IO) {
        val modelFile = File(context.filesDir, MODEL_FILE_NAME)

        // If already exists and valid, return path
        if (modelFile.exists() && modelFile.length() > 0) {
            Log.d(TAG, "Model already exists at: ${modelFile.absolutePath}")
            progressCallback(100)
            return@withContext modelFile.absolutePath
        }

        try {
            Log.d(TAG, "Starting to copy model from assets...")

            context.assets.open(MODEL_ASSET_NAME).use { input ->
                FileOutputStream(modelFile).use { output ->
                    val buffer = ByteArray(8192)
                    val totalSize = input.available().toLong()
                    var bytesRead: Int
                    var totalBytesRead = 0L
                    var lastProgress = 0

                    while (input.read(buffer).also { bytesRead = it } != -1) {
                        output.write(buffer, 0, bytesRead)
                        totalBytesRead += bytesRead

                        // Calculate and report progress
                        val progress = ((totalBytesRead * 100) / totalSize).toInt()
                        if (progress != lastProgress) {
                            progressCallback(progress)
                            lastProgress = progress
                        }
                    }

                    output.flush()
                }
            }

            Log.d(TAG, "Model copied successfully to: ${modelFile.absolutePath}")
            progressCallback(100)
            return@withContext modelFile.absolutePath

        } catch (e: IOException) {
            Log.e(TAG, "Failed to copy model from assets", e)

            // Clean up partial file if exists
            if (modelFile.exists()) {
                modelFile.delete()
            }

            return@withContext null
        }
    }

    /**
     * Delete the model file from internal storage
     * Useful for clearing cache or forcing a fresh copy
     */
    fun deleteModel(): Boolean {
        val modelFile = File(context.filesDir, MODEL_FILE_NAME)
        return if (modelFile.exists()) {
            val deleted = modelFile.delete()
            if (deleted) {
                Log.d(TAG, "Model deleted successfully")
            }
            deleted
        } else {
            true
        }
    }
}