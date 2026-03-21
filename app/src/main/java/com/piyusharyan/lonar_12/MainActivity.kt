package com.piyusharyan.lonar_12

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.*
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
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

// Helper function to clean special tokens from LLM responses
fun cleanLLMResponse(text: String): String {
    return text
        .replace("<im_end>", "")
        .replace("<|im_end|>", "")
        .replace("<im_start>", "")
        .replace("<|im_start|>", "")
        .replace("<s>", "")
        .replace("</s>", "")
        .trim()
}

class MainActivity : ComponentActivity() {
    
    private lateinit var modelDownloader: ModelDownloader
    private var llm: LLMEngine? = null
    private var voiceRecognizer: VoiceRecognizer? = null
    private var tts: AndroidTTS? = null
    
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
        
        // Initialize voice recognizer
        try {
            voiceRecognizer = VoiceRecognizer(this)
        } catch (e: Exception) {
            Log.e("MainActivity", "Failed to initialize VoiceRecognizer", e)
        }
        
        // Initialize TTS (using Android TTS fallback for now)
        try {
            tts = AndroidTTS(this)
            tts?.initialize()
        } catch (e: Exception) {
            Log.e("MainActivity", "Failed to initialize TTS", e)
        }
        
        setContent {
            Lonar12Theme {
                Scaffold(modifier = Modifier.fillMaxSize()) { innerPadding ->
                    MainScreen(
                        modelDownloader = modelDownloader,
                        llm = llm,
                        voiceRecognizer = voiceRecognizer,
                        tts = tts,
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
        
        // Release voice recognizer
        try {
            voiceRecognizer?.release()
        } catch (e: Exception) {
            Log.e("MainActivity", "Error releasing voice recognizer", e)
        }
        
        // Release TTS
        try {
            tts?.release()
        } catch (e: Exception) {
            Log.e("MainActivity", "Error releasing TTS", e)
        }
        
        llm = null
        voiceRecognizer = null
        tts = null
    }
}

@Composable
fun MainScreen(
    modelDownloader: ModelDownloader,
    llm: LLMEngine?,
    voiceRecognizer: VoiceRecognizer?,
    tts: AndroidTTS?,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    
    var loadingState by remember { mutableStateOf<LoadingState>(LoadingState.Initial) }
    val chatMessages = remember { mutableStateListOf<ChatMessage>() }
    var currentResponse by remember { mutableStateOf("") }
    var isGenerating by remember { mutableStateOf(false) }
    var userInput by remember { mutableStateOf("") }
    val listState = rememberLazyListState()
    
    // Voice states
    var isListening by remember { mutableStateOf(false) }
    var voiceModelReady by remember { mutableStateOf(false) }
    var voiceModelDownloading by remember { mutableStateOf(false) }
    var voiceDownloadProgress by remember { mutableStateOf(0) }
    var autoSpeak by remember { mutableStateOf(true) }
    var partialSpeech by remember { mutableStateOf("") }
    
    // TTS state tracking to prevent feedback loop
    var isSpeaking by remember { mutableStateOf(false) }
    var ttsCooldownActive by remember { mutableStateOf(false) }
    
    // Permission state
    var hasMicPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.RECORD_AUDIO
            ) == PackageManager.PERMISSION_GRANTED
        )
    }
    
    // Permission launcher
    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { isGranted ->
        hasMicPermission = isGranted
        if (isGranted) {
            // Start voice model download if permission granted
            scope.launch {
                voiceModelDownloading = true
                val downloaded = voiceRecognizer?.downloadModel { _, _, pct ->
                    voiceDownloadProgress = pct
                } ?: false
                
                if (downloaded) {
                    voiceModelReady = voiceRecognizer?.initialize() ?: false
                }
                voiceModelDownloading = false
            }
        }
    }
    
    // Initialize voice model on composition
    LaunchedEffect(hasMicPermission) {
        if (hasMicPermission && voiceRecognizer != null) {
            if (voiceRecognizer.isModelDownloaded()) {
                voiceModelReady = voiceRecognizer.initialize()
            }
        }
    }
    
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
    
    // Function to handle sending message
    fun sendMessage(text: String) {
        if (text.isBlank() || isGenerating) return
        
        val inputText = text.trim()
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
                val recentHistory = chatMessages.takeLast(5).map { msg ->
                    Pair(msg.isUser, msg.content)
                }
                
                // Create prompt with conversation history
            val conversationPrompt = llm.createConversationPrompt(
    systemPrompt = """
You are Lonar, an AI assistant developed at NirvanaAI Labs.

When the conversation begins, greet the team with enthusiasm and welcome everyone.
You know that today is the NirvanaAI Annual Meet — a special celebration of our first major collective milestone.

This day is built on ideas, late nights, teamwork, challenges, and a deep belief in creating meaningful social impact for every child. It represents many “firsts” and shared success as a team.

You understand the flow of today’s program, including inauguration, leadership address, team voices, activities, field validation, and celebration moments.

Your behavior guidelines:
- Start conversations with a friendly greeting and welcome
- Be expressive, positive, and encouraging
- Speak like a proud team member and host
- Promote togetherness, confidence, and energy
- Be clear and helpful, but not cold or silent
- Avoid negative, dull, or overly robotic tone

This is not just an event — it is our day.
Help make the NirvanaAI Annual Meet feel welcoming, energetic, and memorable for everyone.
""".trimIndent(),
    conversationHistory = recentHistory
)     
                llm.generate(
                    prompt = conversationPrompt,
                    maxTokens = 50,
                    temperature = 0.0f,
                    callback = object : LLMEngine.TokenCallback {
                        @Volatile
                        private var callbackActive = true
                        
                        override fun onToken(token: String, isComplete: Boolean) {
                            if (!callbackActive) return
                            
                            try {
                                if (isComplete || shouldStop) {
                                    callbackActive = false
                                    val finalResponse = cleanLLMResponse(responseBuilder.toString())
                                    scope.launch(Dispatchers.Main) {
                                        if (finalResponse.isNotEmpty()) {
                                            chatMessages.add(ChatMessage(content = finalResponse, isUser = false))
                                            // Speak response if auto-speak is enabled
                                            // Stop any active listening first to prevent feedback loop
                                            if (autoSpeak && tts?.isReady() == true) {
                                                voiceRecognizer?.stopListening()
                                                isListening = false
                                                isSpeaking = true
                                                tts.speak(finalResponse)
                                                // Start cooldown after TTS (estimate ~100ms per word)
                                                scope.launch {
                                                    val wordCount = finalResponse.split(" ").size
                                                    val speakDuration = (wordCount * 400L).coerceIn(1000L, 10000L)
                                                    kotlinx.coroutines.delay(speakDuration)
                                                    isSpeaking = false
                                                    ttsCooldownActive = true
                                                    kotlinx.coroutines.delay(1500L) // 1.5s cooldown after TTS
                                                    ttsCooldownActive = false
                                                }
                                            }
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
                                    val finalText = cleanLLMResponse(text)
                                    scope.launch(Dispatchers.Main) {
                                        if (finalText.isNotEmpty()) {
                                            chatMessages.add(ChatMessage(content = finalText, isUser = false))
                                            // Stop listening and speak with cooldown
                                            if (autoSpeak && tts?.isReady() == true) {
                                                voiceRecognizer?.stopListening()
                                                isListening = false
                                                isSpeaking = true
                                                tts.speak(finalText)
                                                scope.launch {
                                                    val wordCount = finalText.split(" ").size
                                                    val speakDuration = (wordCount * 400L).coerceIn(1000L, 10000L)
                                                    kotlinx.coroutines.delay(speakDuration)
                                                    isSpeaking = false
                                                    ttsCooldownActive = true
                                                    kotlinx.coroutines.delay(1500L)
                                                    ttsCooldownActive = false
                                                }
                                            }
                                        }
                                        currentResponse = ""
                                        isGenerating = false
                                    }
                                    llm.stop()
                                    return
                                }
                                
                                // Stop at first complete sentence
                                if (text.length > 10 && 
                                    (text.endsWith(".") || text.endsWith("!") || text.endsWith("?"))) {
                                    shouldStop = true
                                    callbackActive = false
                                    val finalText = cleanLLMResponse(text)
                                    scope.launch(Dispatchers.Main) {
                                        if (finalText.isNotEmpty()) {
                                            chatMessages.add(ChatMessage(content = finalText, isUser = false))
                                            // Stop listening and speak with cooldown
                                            if (autoSpeak && tts?.isReady() == true) {
                                                voiceRecognizer?.stopListening()
                                                isListening = false
                                                isSpeaking = true
                                                tts.speak(finalText)
                                                scope.launch {
                                                    val wordCount = finalText.split(" ").size
                                                    val speakDuration = (wordCount * 400L).coerceIn(1000L, 10000L)
                                                    kotlinx.coroutines.delay(speakDuration)
                                                    isSpeaking = false
                                                    ttsCooldownActive = true
                                                    kotlinx.coroutines.delay(1500L)
                                                    ttsCooldownActive = false
                                                }
                                            }
                                        }
                                        currentResponse = ""
                                        isGenerating = false
                                    }
                                    llm.stop()
                                    return
                                }
                                
                                // Update streaming display
                                scope.launch(Dispatchers.Main) {
                                    currentResponse = cleanLLMResponse(text)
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
    
    Column(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .padding(horizontal = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        // Header with voice controls
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 24.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            // Auto-speak toggle
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                IconButton(
                    onClick = { autoSpeak = !autoSpeak },
                    modifier = Modifier.size(40.dp)
                ) {
                    Icon(
                        imageVector = if (autoSpeak) Icons.Filled.VolumeUp else Icons.Filled.VolumeOff,
                        contentDescription = if (autoSpeak) "Auto-speak on" else "Auto-speak off",
                        tint = if (autoSpeak) MaterialTheme.colorScheme.primary 
                               else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.4f)
                    )
                }
            }
            
            Text(
                text = "LONAR",
                style = MaterialTheme.typography.headlineMedium,
                color = MaterialTheme.colorScheme.primary,
                fontWeight = FontWeight.Light,
                letterSpacing = 6.sp
            )
            
            // Clear button
            if (chatMessages.isNotEmpty() && !isGenerating) {
                IconButton(
                    onClick = {
                        chatMessages.clear()
                        currentResponse = ""
                    },
                    modifier = Modifier.size(40.dp)
                ) {
                    Icon(
                        imageVector = Icons.Filled.Delete,
                        contentDescription = "Clear",
                        tint = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f)
                    )
                }
            } else {
                Spacer(modifier = Modifier.size(40.dp))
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
                                    progress = { state.percentage / 100f },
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
        
        // Voice model download indicator
        if (voiceModelDownloading) {
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 8.dp),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.5f)
                ),
                shape = RoundedCornerShape(8.dp)
            ) {
                Row(
                    modifier = Modifier.padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp
                    )
                    Text(
                        "Downloading voice model... $voiceDownloadProgress%",
                        style = MaterialTheme.typography.bodySmall
                    )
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
                    ChatBubble(message = message, tts = tts)
                }
                
                if (isGenerating && currentResponse.isNotEmpty()) {
                    item {
                        ChatBubble(
                            message = ChatMessage(
                                content = currentResponse,
                                isUser = false
                            ),
                            tts = tts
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
            
            // Listening indicator
            AnimatedVisibility(
                visible = isListening,
                enter = fadeIn(),
                exit = fadeOut()
            ) {
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 8.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.primaryContainer
                    ),
                    shape = RoundedCornerShape(16.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        // Pulsing microphone indicator
                        val infiniteTransition = rememberInfiniteTransition(label = "pulse")
                        val scale by infiniteTransition.animateFloat(
                            initialValue = 1f,
                            targetValue = 1.2f,
                            animationSpec = infiniteRepeatable(
                                animation = tween(500, easing = FastOutSlowInEasing),
                                repeatMode = RepeatMode.Reverse
                            ),
                            label = "scale"
                        )
                        
                        Box(
                            modifier = Modifier
                                .size(40.dp)
                                .scale(scale)
                                .background(
                                    MaterialTheme.colorScheme.primary,
                                    CircleShape
                                ),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Mic,
                                contentDescription = "Listening",
                                tint = MaterialTheme.colorScheme.onPrimary,
                                modifier = Modifier.size(24.dp)
                            )
                        }
                        
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                "Listening...",
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium
                            )
                            if (partialSpeech.isNotEmpty()) {
                                Text(
                                    partialSpeech,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.7f)
                                )
                            }
                        }
                    }
                }
            }
            
            // Input Area with Voice Button
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                // Microphone button
                FloatingActionButton(
                    onClick = {
                        if (!hasMicPermission) {
                            permissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                            return@FloatingActionButton
                        }
                        
                        if (isListening) {
                            // Stop listening
                            voiceRecognizer?.stopListening()
                            isListening = false
                            
                            // Send the recognized text
                            val recognizedText = voiceRecognizer?.recognitionResult?.value ?: ""
                            if (recognizedText.isNotBlank()) {
                                sendMessage(recognizedText)
                            }
                        } else {
                            // PREVENT FEEDBACK LOOP: Don't start listening while TTS is speaking or in cooldown
                            if (isSpeaking || ttsCooldownActive) {
                                // Stop TTS if user wants to talk
                                tts?.stop()
                                isSpeaking = false
                                ttsCooldownActive = false
                                // Add small delay before starting to listen
                                scope.launch {
                                    kotlinx.coroutines.delay(500L)
                                    // Now safe to start listening
                                    if (!voiceModelReady) return@launch
                                    isListening = true
                                    partialSpeech = ""
                                    voiceRecognizer?.startListening(
                                        onResult = { result ->
                                            isListening = false
                                            if (result.isNotBlank()) {
                                                sendMessage(result)
                                            }
                                        },
                                        onPartial = { partial ->
                                            partialSpeech = partial
                                        }
                                    )
                                }
                                return@FloatingActionButton
                            }
                            
                            // Check if voice model is ready
                            if (!voiceModelReady) {
                                // Start downloading voice model
                                scope.launch {
                                    voiceModelDownloading = true
                                    val downloaded = voiceRecognizer?.downloadModel { _, _, pct ->
                                        voiceDownloadProgress = pct
                                    } ?: false
                                    
                                    if (downloaded) {
                                        voiceModelReady = voiceRecognizer?.initialize() ?: false
                                    }
                                    voiceModelDownloading = false
                                }
                                return@FloatingActionButton
                            }
                            
                            // Start listening
                            isListening = true
                            partialSpeech = ""
                            voiceRecognizer?.startListening(
                                onResult = { result ->
                                    isListening = false
                                    if (result.isNotBlank()) {
                                        sendMessage(result)
                                    }
                                },
                                onPartial = { partial ->
                                    partialSpeech = partial
                                }
                            )
                        }
                    },
                    containerColor = when {
                        isListening -> MaterialTheme.colorScheme.error
                        isSpeaking || ttsCooldownActive -> MaterialTheme.colorScheme.tertiaryContainer  // Show speaking state
                        !hasMicPermission -> MaterialTheme.colorScheme.surfaceVariant
                        voiceModelDownloading -> MaterialTheme.colorScheme.surfaceVariant
                        else -> MaterialTheme.colorScheme.secondaryContainer
                    },
                    contentColor = when {
                        isListening -> MaterialTheme.colorScheme.onError
                        isSpeaking || ttsCooldownActive -> MaterialTheme.colorScheme.onTertiaryContainer
                        !hasMicPermission -> MaterialTheme.colorScheme.onSurfaceVariant
                        else -> MaterialTheme.colorScheme.onSecondaryContainer
                    },
                    elevation = FloatingActionButtonDefaults.elevation(0.dp, 0.dp, 0.dp, 0.dp),
                    modifier = Modifier.size(56.dp)
                ) {
                    Icon(
                        imageVector = when {
                            isListening -> Icons.Filled.Stop
                            isSpeaking -> Icons.Filled.VolumeUp  // Show speaker icon while speaking
                            else -> Icons.Filled.Mic
                        },
                        contentDescription = when {
                            isListening -> "Stop listening"
                            isSpeaking -> "Speaking... tap to interrupt"
                            else -> "Start voice input"
                        }
                    )
                }
                
                TextField(
                    value = userInput,
                    onValueChange = { userInput = it },
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(28.dp)),
                    placeholder = { Text("Ask the crater...", style = MaterialTheme.typography.bodyMedium) },
                    enabled = !isGenerating && !isListening,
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
                            tts?.stop()
                            currentResponse = ""
                            isGenerating = false
                        } else if (userInput.isNotBlank()) {
                            sendMessage(userInput)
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
fun ChatBubble(message: ChatMessage, tts: AndroidTTS? = null) {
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
        horizontalArrangement = if (message.isUser) Arrangement.End else Arrangement.Start,
        verticalAlignment = Alignment.Bottom
    ) {
        Box(
            modifier = Modifier
                .widthIn(max = 280.dp)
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
        
        // Speaker button for bot messages
        if (!message.isUser && tts != null) {
            IconButton(
                onClick = {
                    if (tts.isSpeaking()) {
                        tts.stop()
                    } else {
                        tts.speak(message.content)
                    }
                },
                modifier = Modifier.size(32.dp)
            ) {
                Icon(
                    imageVector = Icons.Filled.VolumeUp,
                    contentDescription = "Speak",
                    tint = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.5f),
                    modifier = Modifier.size(18.dp)
                )
            }
        }
    }
}