package com.piyusharyan.lonar_12

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Send
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Info
import android.util.Log
import com.piyusharyan.lonar_12.ui.theme.Lonar12Theme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// Chat message data class
data class ChatMessage(
    val content: String,
    val isUser: Boolean,
    val id: Long = System.currentTimeMillis()
)

class MainActivity : ComponentActivity() {
    
    private lateinit var modelDownloader: ModelDownloader
    private var llm: LLMEngine? = null
    
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        
        // Initialize model downloader
        modelDownloader = ModelDownloader(this)
        
        // Try to initialize LLM engine (may fail if native lib not loaded)
        try {
            llm = LLMEngine()
        } catch (e: Exception) {
            Log.e("MainActivity", "Failed to initialize LLMEngine", e)
        }
        
        setContent {
            Lonar12Theme {
                Scaffold(modifier = Modifier.fillMaxSize()) { innerPadding ->
                    MainScreen(
                        modelDownloader = modelDownloader,
                        llm = llm,
                        modifier = Modifier.padding(innerPadding)
                    )
                }
            }
        }
    }
    
    override fun onDestroy() {
        super.onDestroy()
        Log.i("MainActivity", "onDestroy - stopping inference and releasing resources")
        
        // Stop any ongoing inference
        try {
            llm?.stop()
        } catch (e: Exception) {
            Log.e("MainActivity", "Error stopping inference", e)
        }
        
        // Release model resources
        try {
            llm?.release()
        } catch (e: Exception) {
            Log.e("MainActivity", "Error releasing model", e)
        }
        
        llm = null
    }
}

@Composable
fun MainScreen(
    modelDownloader: ModelDownloader,
    llm: LLMEngine?,
    modifier: Modifier = Modifier
) {
    var loadingState by remember { mutableStateOf<LoadingState>(LoadingState.Initial) }
    val chatMessages = remember { mutableStateListOf<ChatMessage>() }
    var currentResponse by remember { mutableStateOf("") }
    var isGenerating by remember { mutableStateOf(false) }
    var userInput by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()
    
    // Check if native library loaded
    if (llm == null) {
        Column(
            modifier = modifier.fillMaxSize(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Text(
                "Failed to load native library",
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.error
            )
            Text(
                "The app's native components could not be loaded.",
                style = MaterialTheme.typography.bodyMedium
            )
        }
        return
    }
    
    // Download/Initialize model on first composition
    LaunchedEffect(Unit) {
        try {
            // Check if model is already downloaded
            if (modelDownloader.isModelDownloaded()) {
                val modelPath = modelDownloader.getModelPath()
                val modelSize = modelDownloader.getModelSize()
                
                Log.d("MainActivity", "Model found at: $modelPath, size: $modelSize bytes")
                
                // Simple file-based verification (avoid heavy native verification)
                loadingState = LoadingState.VerifyingModel
                
                // Check if file exists and has reasonable size (> 50MB for Q2_K model)
                val modelFile = java.io.File(modelPath)
                if (!modelFile.exists() || modelFile.length() < 50_000_000) {
                    loadingState = LoadingState.Error("Model file is invalid or corrupted")
                    return@LaunchedEffect
                }
                
                // Check GGUF magic bytes
                val isValidGguf = withContext(Dispatchers.IO) {
                    try {
                        java.io.FileInputStream(modelFile).use { fis ->
                            val magic = ByteArray(4)
                            fis.read(magic)
                            // GGUF magic: "GGUF" = 0x46554747
                            magic[0] == 'G'.code.toByte() && 
                            magic[1] == 'G'.code.toByte() && 
                            magic[2] == 'U'.code.toByte() && 
                            magic[3] == 'F'.code.toByte()
                        }
                    } catch (e: Exception) {
                        Log.e("MainActivity", "Error checking GGUF magic", e)
                        false
                    }
                }
                
                if (!isValidGguf) {
                    loadingState = LoadingState.Error("Not a valid GGUF model file")
                    return@LaunchedEffect
                }
                
                Log.d("MainActivity", "GGUF file validated, initializing...")
                
                // Initialize model
                loadingState = LoadingState.InitializingModel
                
                val success = withContext(Dispatchers.IO) {
                    try {
                        llm.initializeOptimized(modelPath)
                    } catch (e: Exception) {
                        Log.e("MainActivity", "Native initialization failed", e)
                        false
                    }
                }
                
                Log.d("MainActivity", "Initialization result: $success")
                
                loadingState = if (success) {
                    LoadingState.Ready
                } else {
                    LoadingState.Error("Failed to initialize model")
                }
                
            } else {
                // Download model from Hugging Face
                loadingState = LoadingState.DownloadingModel(0, 0, 0)
                
                val modelPath = modelDownloader.downloadModel { bytesDownloaded, totalBytes, percentage ->
                    loadingState = LoadingState.DownloadingModel(bytesDownloaded, totalBytes, percentage)
                }
                
                if (modelPath == null) {
                    loadingState = LoadingState.Error("Failed to download model. Check internet connection.")
                    return@LaunchedEffect
                }
                
                Log.d("MainActivity", "Download complete, checking file...")
                
                // Simple file-based verification
                loadingState = LoadingState.VerifyingModel
                
                val modelFile = java.io.File(modelPath)
                if (!modelFile.exists() || modelFile.length() < 50_000_000) {
                    loadingState = LoadingState.Error("Downloaded model is invalid")
                    return@LaunchedEffect
                }
                
                Log.d("MainActivity", "File verified, initializing...")
                
                // Initialize model
                loadingState = LoadingState.InitializingModel
                
                val success = withContext(Dispatchers.IO) {
                    try {
                        llm.initializeOptimized(modelPath)
                    } catch (e: Exception) {
                        Log.e("MainActivity", "Native initialization failed", e)
                        false
                    }
                }
                
                Log.d("MainActivity", "Initialization result: $success")
                
                loadingState = if (success) {
                    LoadingState.Ready
                } else {
                    LoadingState.Error("Failed to initialize model")
                }
            }
        } catch (e: Exception) {
            Log.e("MainActivity", "Top-level error", e)
            loadingState = LoadingState.Error("Error: ${e.message}")
        }
    }
    
    Column(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .padding(horizontal = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        // Minimal Header
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 24.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = "LONAR",
                style = MaterialTheme.typography.headlineMedium,
                color = MaterialTheme.colorScheme.primary,
                fontWeight = FontWeight.Light,
                letterSpacing = 6.sp
            )
            
            if (chatMessages.isNotEmpty() && !isGenerating) {
                IconButton(
                    onClick = {
                        chatMessages.clear()
                        currentResponse = ""
                    },
                    modifier = Modifier.align(Alignment.CenterEnd)
                ) {
                    Icon(
                        imageVector = Icons.Filled.Delete,
                        contentDescription = "Clear",
                        tint = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f)
                    )
                }
            }
        }
        
        // Status Indicator (Minimal)
        if (loadingState !is LoadingState.Ready) {
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 16.dp),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
                ),
                shape = RoundedCornerShape(12.dp)
            ) {
                Row(
                    modifier = Modifier.padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    if (loadingState is LoadingState.Error) {
                        Icon(Icons.Filled.Info, contentDescription = "Error", tint = MaterialTheme.colorScheme.error)
                    } else {
                        CircularProgressIndicator(
                            modifier = Modifier.size(20.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                    
                    Column {
                        when (val state = loadingState) {
                            is LoadingState.DownloadingModel -> {
                                Text("Downloading Model...", style = MaterialTheme.typography.bodyMedium)
                                LinearProgressIndicator(
                                    progress = state.percentage / 100f,
                                    modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                                    trackColor = MaterialTheme.colorScheme.surfaceVariant
                                )
                            }
                            is LoadingState.VerifyingModel -> Text("Verifying integrity...", style = MaterialTheme.typography.bodyMedium)
                            is LoadingState.InitializingModel -> Text("Waking up the crater...", style = MaterialTheme.typography.bodyMedium)
                            is LoadingState.Error -> Text(state.message, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
                            else -> Text("Initializing...", style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
            }
        }
        
        // Chat Area
        if (loadingState is LoadingState.Ready) {
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(16.dp),
                contentPadding = PaddingValues(vertical = 8.dp)
            ) {
                items(chatMessages, key = { it.id }) { message ->
                    ChatBubble(message = message)
                }
                
                if (isGenerating && currentResponse.isNotEmpty()) {
                    item {
                        ChatBubble(
                            message = ChatMessage(
                                content = currentResponse,
                                isUser = false
                            )
                        )
                    }
                }
                
                if (isGenerating && currentResponse.isEmpty()) {
                    item {
                        Text(
                            "Thinking...",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.5f),
                            modifier = Modifier.padding(start = 16.dp)
                        )
                    }
                }
            }
            
            // Auto-scroll to bottom when new messages arrive
            LaunchedEffect(chatMessages.size, currentResponse) {
                if (chatMessages.isNotEmpty() || currentResponse.isNotEmpty()) {
                    listState.animateScrollToItem(
                        index = (chatMessages.size + if (isGenerating) 1 else 0).coerceAtLeast(0)
                    )
                }
            }
            
            // Input Area
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                TextField(
                    value = userInput,
                    onValueChange = { userInput = it },
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(28.dp)),
                    placeholder = { Text("Ask the crater...", style = MaterialTheme.typography.bodyMedium) },
                    enabled = !isGenerating,
                    colors = TextFieldDefaults.colors(
                        focusedIndicatorColor = Color.Transparent,
                        unfocusedIndicatorColor = Color.Transparent,
                        disabledIndicatorColor = Color.Transparent,
                        focusedContainerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                        unfocusedContainerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.3f)
                    ),
                    maxLines = 3
                )

                FloatingActionButton(
                    onClick = {
                        if (isGenerating) {
                            llm.stop()
                            currentResponse = ""
                            isGenerating = false
                        } else if (userInput.isNotBlank()) {
                            val inputText = userInput.trim()
                            userInput = ""
                            
                            // Add user message to chat
                            chatMessages.add(ChatMessage(content = inputText, isUser = true))
                            isGenerating = true
                            currentResponse = ""
                            
                            scope.launch(Dispatchers.IO) {
                                try {
                                    val responseBuilder = StringBuilder()
                                    var shouldStop = false
                                    var tokenCount = 0
                                    
                                    // Build conversation history for context
                                    // Limit to last 4 messages to keep context small and fast
                                    val recentHistory = chatMessages.takeLast(5).map { msg ->
                                        Pair(msg.isUser, msg.content)
                                    }
                                    
                                    // Create prompt with conversation history
                                    val conversationPrompt = llm.createConversationPrompt(
                                        systemPrompt = "Be brief and helpful.",
                                        conversationHistory = recentHistory
                                    )
                                    
                                    llm.generate(
                                        prompt = conversationPrompt,
                                        maxTokens = 30,
                                        temperature = 0.0f,
                                        callback = object : LLMEngine.TokenCallback {
                                            @Volatile
                                            private var callbackActive = true
                                            
                                            override fun onToken(token: String, isComplete: Boolean) {
                                                // Safety check - ignore calls after completion
                                                if (!callbackActive) return
                                                
                                                try {
                                                    if (isComplete || shouldStop) {
                                                        callbackActive = false
                                                        val finalResponse = responseBuilder.toString().trim()
                                                        scope.launch(Dispatchers.Main) {
                                                            if (finalResponse.isNotEmpty()) {
                                                                chatMessages.add(ChatMessage(content = finalResponse, isUser = false))
                                                            }
                                                            currentResponse = ""
                                                            isGenerating = false
                                                        }
                                                        return
                                                    }
                                                    
                                                    tokenCount++
                                                    responseBuilder.append(token)
                                                    val text = responseBuilder.toString()
                                                    
                                                    // Hard limit: stop after 30 tokens or ~100 chars
                                                    if (tokenCount >= 30 || text.length > 100) {
                                                        shouldStop = true
                                                        callbackActive = false
                                                        val finalText = text.trim()
                                                        scope.launch(Dispatchers.Main) {
                                                            if (finalText.isNotEmpty()) {
                                                                chatMessages.add(ChatMessage(content = finalText, isUser = false))
                                                            }
                                                            currentResponse = ""
                                                            isGenerating = false
                                                        }
                                                        llm.stop()
                                                        return
                                                    }
                                                    
                                                    // Stop at first complete sentence (simpler check)
                                                    if (text.length > 10 && 
                                                        (text.endsWith(".") || text.endsWith("!") || text.endsWith("?"))) {
                                                        shouldStop = true
                                                        callbackActive = false
                                                        val finalText = text.trim()
                                                        scope.launch(Dispatchers.Main) {
                                                            if (finalText.isNotEmpty()) {
                                                                chatMessages.add(ChatMessage(content = finalText, isUser = false))
                                                            }
                                                            currentResponse = ""
                                                            isGenerating = false
                                                        }
                                                        llm.stop()
                                                        return
                                                    }
                                                    
                                                    // Update streaming display
                                                    scope.launch(Dispatchers.Main) {
                                                        currentResponse = text
                                                    }
                                                } catch (e: Exception) {
                                                    Log.e("MainActivity", "Callback error", e)
                                                    callbackActive = false
                                                }
                                            }
                                        }
                                    )
                                } catch (e: Exception) {
                                    scope.launch(Dispatchers.Main) {
                                        chatMessages.add(ChatMessage(content = "Error: ${e.message}", isUser = false))
                                        currentResponse = ""
                                        isGenerating = false
                                    }
                                }
                            }
                        }
                    },
                    containerColor = if (isGenerating) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary,
                    elevation = FloatingActionButtonDefaults.elevation(0.dp, 0.dp, 0.dp, 0.dp)
                ) {
                    Icon(
                        imageVector = if (isGenerating) Icons.Filled.Stop else Icons.Filled.Send,
                        contentDescription = if (isGenerating) "Stop" else "Send"
                    )
                }
            }
        }
    }
}

sealed class LoadingState {
    object Initial : LoadingState()
    data class DownloadingModel(val bytesDownloaded: Long, val totalBytes: Long, val percentage: Int) : LoadingState()
    object VerifyingModel : LoadingState()
    object InitializingModel : LoadingState()
    object Ready : LoadingState()
    data class Error(val message: String) : LoadingState()
}

/**
 * Format bytes to human-readable string
 */
fun formatBytes(bytes: Long): String {
    return when {
        bytes < 1024 -> "$bytes B"
        bytes < 1024 * 1024 -> String.format("%.2f KB", bytes / 1024.0)
        bytes < 1024 * 1024 * 1024 -> String.format("%.2f MB", bytes / (1024.0 * 1024.0))
        else -> String.format("%.2f GB", bytes / (1024.0 * 1024.0 * 1024.0))
    }
}

/**
 * Chat bubble composable for displaying messages
 */
@Composable
fun ChatBubble(message: ChatMessage) {
    val bubbleShape = if (message.isUser) {
        RoundedCornerShape(20.dp, 20.dp, 4.dp, 20.dp)
    } else {
        RoundedCornerShape(20.dp, 20.dp, 20.dp, 4.dp)
    }
    
    val backgroundColor = if (message.isUser) {
        MaterialTheme.colorScheme.primary
    } else {
        MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f)
    }
    
    val contentColor = if (message.isUser) {
        MaterialTheme.colorScheme.onPrimary
    } else {
        MaterialTheme.colorScheme.onSurface
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = if (message.isUser) Arrangement.End else Arrangement.Start
    ) {
        Box(
            modifier = Modifier
                .widthIn(max = 300.dp)
                .clip(bubbleShape)
                .background(backgroundColor)
                .padding(horizontal = 16.dp, vertical = 12.dp)
        ) {
            Text(
                text = message.content,
                color = contentColor,
                style = MaterialTheme.typography.bodyLarge,
                lineHeight = 24.sp
            )
        }
    }
}