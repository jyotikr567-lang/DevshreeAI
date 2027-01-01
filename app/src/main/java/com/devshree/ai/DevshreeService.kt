package com.devshree.ai

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.util.Locale

class DevshreeService : Service(), TextToSpeech.OnInitListener {

    companion object {
        const val CHANNEL_ID = "DevshreeVoiceChannel"
        const val ACTION_START = "ACTION_START"
        const val ACTION_STOP = "ACTION_STOP"
        const val ACTION_READ_SMS = "ACTION_READ_SMS"
        var isRunning = false
    }

    private var tts: TextToSpeech? = null
    private var speechRecognizer: SpeechRecognizer? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private val mainHandler = Handler(Looper.getMainLooper())
    private val serviceJob = Job()
    private val serviceScope = CoroutineScope(Dispatchers.Main + serviceJob)
    private lateinit var audioManager: AudioManager

    private var isTtsReady = false
    private var isAwakeForCommand = false
    private var isSpeaking = false
    private var isListening = false
    private var hasHandledCurrentUtterance = false

    override fun onCreate() {
        super.onCreate()
        audioManager = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        createNotificationChannel()
        val powerManager = getSystemService(Context.POWER_SERVICE) as PowerManager
        wakeLock = powerManager.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Devshree::VoiceWakeLock")
        wakeLock?.acquire(24 * 60 * 60 * 1000L)

        tts = TextToSpeech(this, this)
        setupSpeechRecognizer()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_READ_SMS -> {
                val sender = intent.getStringExtra("sms_sender") ?: ""
                val body = intent.getStringExtra("sms_body") ?: ""
                if (body.isNotBlank()) {
                    val lang = getLanguageMode()
                    val announcement = if (lang == "EN") {
                        "New message from $sender. $body"
                    } else {
                        "$sender का नया मैसेज आया है। $body"
                    }
                    speakLoudly(announcement, listenAfter = false)
                }
            }
            else -> {
                isRunning = true
                startForeground(101, buildNotification("DevShree सक्रिय है..."))
                mainHandler.postDelayed({ startListeningLoop() }, 400)
            }
        }
        return START_STICKY
    }

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            isTtsReady = true
            updateTtsLanguage()
            tts?.setSpeechRate(1.0f)
            tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) {
                    isSpeaking = true
                }

                override fun onDone(utteranceId: String?) {
                    isSpeaking = false
                    mainHandler.post {
                        if (utteranceId == "WAKE_ACK") {
                            isAwakeForCommand = true
                        }
                        startListeningLoop()
                    }
                }

                override fun onError(utteranceId: String?) {
                    isSpeaking = false
                    mainHandler.post { startListeningLoop() }
                }
            })
        }
    }

    private fun updateTtsLanguage() {
        val lang = getLanguageMode()
        val locale = if (lang == "EN") Locale("en", "IN") else Locale("hi", "IN")
        val res = tts?.setLanguage(locale)
        if (res == TextToSpeech.LANG_MISSING_DATA || res == TextToSpeech.LANG_NOT_SUPPORTED) {
            tts?.language = Locale.US
        }
    }

    private fun getLanguageMode(): String {
        val prefs = getSharedPreferences("DevshreePrefs", Context.MODE_PRIVATE)
        return prefs.getString("language_mode", "HI") ?: "HI"
    }

    private fun setLanguageMode(mode: String) {
        val prefs = getSharedPreferences("DevshreePrefs", Context.MODE_PRIVATE)
        prefs.edit().putString("language_mode", mode).apply()
        updateTtsLanguage()
    }

    private fun getApiKey(): String {
        val prefs = getSharedPreferences("DevshreePrefs", Context.MODE_PRIVATE)
        return prefs.getString("gemini_api_key", "") ?: ""
    }

    private fun muteAllSystemBeeps(mute: Boolean) {
        try {
            val flag = if (mute) AudioManager.ADJUST_MUTE else AudioManager.ADJUST_UNMUTE
            audioManager.adjustStreamVolume(AudioManager.STREAM_NOTIFICATION, flag, 0)
            audioManager.adjustStreamVolume(AudioManager.STREAM_SYSTEM, flag, 0)
            audioManager.adjustStreamVolume(AudioManager.STREAM_ALARM, flag, 0)
        } catch (_: Exception) {
        }
    }

    private fun speakLoudly(text: String, listenAfter: Boolean = false, utteranceId: String = "MSG") {
        if (!isTtsReady) {
            if (listenAfter) startListeningLoop()
            return
        }
        stopListening()
        
        try {
            audioManager.mode = AudioManager.MODE_NORMAL
            audioManager.isSpeakerphoneOn = true
            val maxVol = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
            val currentVol = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
            if (currentVol < (maxVol * 0.8).toInt()) {
                audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, (maxVol * 0.9).toInt(), 0)
            }
        } catch (_: Exception) {
        }

        updateTtsLanguage()
        val params = Bundle()
        tts?.speak(text, TextToSpeech.QUEUE_FLUSH, params, utteranceId)
    }

    private fun setupSpeechRecognizer() {
        mainHandler.post {
            try {
                speechRecognizer?.destroy()
                speechRecognizer = SpeechRecognizer.createSpeechRecognizer(this)
                speechRecognizer?.setRecognitionListener(object : RecognitionListener {
                    override fun onReadyForSpeech(params: Bundle?) {
                        isListening = true
                        hasHandledCurrentUtterance = false
                    }

                    override fun onBeginningOfSpeech() {}
                    override fun onRmsChanged(rmsdB: Float) {}
                    override fun onBufferReceived(buffer: ByteArray?) {}
                    override fun onEndOfSpeech() {
                        isListening = false
                    }

                    override fun onError(error: Int) {
                        isListening = false
                        if (!isSpeaking && isRunning) {
                            mainHandler.postDelayed({ startListeningLoop() }, 700)
                        }
                    }

                    // वेक वर्ड ("हे देवश्री") बोलते ही तुरंत जागने के लिए
                    override fun onPartialResults(partialResults: Bundle?) {
                        if (hasHandledCurrentUtterance || isSpeaking || isAwakeForCommand) return
                        val partial = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                            ?.firstOrNull()?.trim() ?: ""
                        
                        if (containsWakeWord(partial)) {
                            val remainder = stripWakeWord(partial)
                            if (remainder.isEmpty()) {
                                hasHandledCurrentUtterance = true
                                stopListening()
                                val reply = if (getLanguageMode() == "EN") "Yes, tell me!" else "जी, बोलिए!"
                                speakLoudly(reply, listenAfter = true, utteranceId = "WAKE_ACK")
                            }
                        }
                    }

                    override fun onResults(results: Bundle?) {
                        isListening = false
                        if (hasHandledCurrentUtterance) return
                        val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        val spoken = matches?.firstOrNull()?.trim() ?: ""
                        if (spoken.isNotEmpty()) {
                            hasHandledCurrentUtterance = true
                            handleSpokenInput(spoken)
                        } else if (!isSpeaking && isRunning) {
                            mainHandler.postDelayed({ startListeningLoop() }, 500)
                        }
                    }

                    override fun onEvent(eventType: Int, params: Bundle?) {}
                })
            } catch (_: Exception) {
            }
        }
    }

    private fun startListeningLoop() {
        if (!isRunning || isSpeaking || isListening) return
        mainHandler.post {
            try {
                if (speechRecognizer == null) setupSpeechRecognizer()

                // 1. "टुन-टुन" बीप को हर बार सुनने से पहले म्यूट रखें
                muteAllSystemBeeps(true)

                // 2. कोने से भी धीमी आवाज़ पकड़ने के लिए हाई-सेंसिटिविटी माइक मोड
                audioManager.mode = AudioManager.MODE_IN_COMMUNICATION
                audioManager.isSpeakerphoneOn = true

                // यदि सवाल सुन रहा है (isAwakeForCommand == true), तो पूरे 4 सेकंड का वेट टाइम दें
                val silenceWaitMillis = if (isAwakeForCommand) 4000L else 1200L

                val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE, if (getLanguageMode() == "EN") "en-IN" else "hi-IN")
                    putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, !isAwakeForCommand)
                    putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
                    putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, false)
                    // सवाल खत्म होने के ठीक 4 सेकंड बाद ही प्रोसेस करेगा
                    putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, silenceWaitMillis)
                    putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, silenceWaitMillis)
                    putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_MINIMUM_LENGTH_MILLIS, 1000L)
                }
                speechRecognizer?.startListening(intent)
            } catch (_: Exception) {
                mainHandler.postDelayed({ startListeningLoop() }, 800)
            }
        }
    }

    private fun stopListening() {
        mainHandler.post {
            try {
                speechRecognizer?.cancel()
                isListening = false
            } catch (_: Exception) {
            }
        }
    }

    private fun containsWakeWord(text: String): Boolean {
        val lower = text.lowercase()
        val wakePhrases = listOf(
            "hey devshree", "devshree", "hey dev shri", "dev shri", "devshri",
            "हे देवश्री", "देवश्री", "हे देव श्री", "देव श्री", "ए देवश्री"
        )
        return wakePhrases.any { lower.contains(it) }
    }

    private fun stripWakeWord(text: String): String {
        var result = text
        val wakePhrases = listOf(
            "hey devshree", "devshree", "hey dev shri", "dev shri", "devshri",
            "हे देवश्री", "देवश्री", "हे देव श्री", "देव श्री", "ए देवश्री"
        )
        for (phrase in wakePhrases) {
            result = result.replace(phrase, "", ignoreCase = true)
        }
        return result.trim(',', '.', '?', '!', '।', ' ')
    }

    private fun handleSpokenInput(spokenText: String) {
        val lang = getLanguageMode()

        if (!isAwakeForCommand) {
            if (containsWakeWord(spokenText)) {
                val remainder = stripWakeWord(spokenText)
                if (remainder.length > 2) {
                    // यदि आपने एक ही सांस में "हे देवश्री + सवाल" बोला, तो 4 सेकंड रुककर जवाब देगा
                    mainHandler.postDelayed({ processCommand(remainder) }, 4000L)
                } else {
                    val reply = if (lang == "EN") "Yes, tell me!" else "जी, बोलिए!"
                    speakLoudly(reply, listenAfter = true, utteranceId = "WAKE_ACK")
                }
            } else {
                startListeningLoop()
            }
        } else {
            isAwakeForCommand = false
            val cleanCommand = if (containsWakeWord(spokenText)) stripWakeWord(spokenText) else spokenText
            if (cleanCommand.isNotBlank()) {
                processCommand(cleanCommand)
            } else {
                startListeningLoop()
            }
        }
    }

    private fun processCommand(command: String) {
        val lower = command.lowercase()
        val lang = getLanguageMode()

        // 1. Language Switch Commands
        if (lower.contains("english mein") || lower.contains("speak in english") || lower.contains("अंग्रेजी में") || lower.contains("english me")) {
            setLanguageMode("EN")
            speakLoudly("Okay, I will now speak in English.", listenAfter = true)
            return
        }
        if (lower.contains("hindi mein") || lower.contains("speak in hindi") || lower.contains("हिंदी में") || lower.contains("hindi me")) {
            setLanguageMode("HI")
            speakLoudly("ठीक है, अब मैं हिंदी में बात करूँगी।", listenAfter = true)
            return
        }

        // 2. Phone Finder ("कहाँ हो")
        if (lower.contains("कहाँ हो") || lower.contains("कहां हो") || lower.contains("where are you")) {
            val maxVol = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
            audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, maxVol, 0)
            speakLoudly("मैं यहाँ हूँ! आपका फोन यहीं रखा है।", listenAfter = true)
            return
        }

        // 3. Call Commands
        if (lower.contains("call") || lower.contains("को कॉल") || lower.contains("कॉल करो") || lower.contains("फोन लगाओ")) {
            val contactName = extractCallTarget(command)
            val found = PhoneActionHelper.findContactNumber(this, contactName)
            if (found != null) {
                val msg = if (lang == "EN") "Calling ${found.first}" else "${found.first} को कॉल लगा रही हूँ"
                speakLoudly(msg, listenAfter = false)
                mainHandler.postDelayed({ PhoneActionHelper.makePhoneCall(this, found.second) }, 1200)
            } else {
                val msg = if (lang == "EN") "Could not find $contactName." else "कॉन्टैक्ट में $contactName नहीं मिला।"
                speakLoudly(msg, listenAfter = true)
            }
            return
        }

        // 4. SMS Commands
        if (lower.contains("message") || lower.contains("sms") || lower.contains("मैसेज")) {
            val parsed = extractSmsTargetAndBody(command)
            if (parsed != null) {
                val found = PhoneActionHelper.findContactNumber(this, parsed.first)
                if (found != null) {
                    val sent = PhoneActionHelper.sendSmsMessage(this, found.second, parsed.second)
                    val msg = if (sent) {
                        if (lang == "EN") "Message sent to ${found.first}." else "${found.first} को मैसेज भेज दिया है।"
                    } else {
                        if (lang == "EN") "Could not send SMS." else "मैसेज नहीं भेजा जा सका।"
                    }
                    speakLoudly(msg, listenAfter = true)
                } else {
                    val msg = if (lang == "EN") "Contact ${parsed.first} not found." else "${parsed.first} का नंबर नहीं मिला।"
                    speakLoudly(msg, listenAfter = true)
                }
                return
            }
        }

        // 5. Gemini AI Teacher / Assistant
        serviceScope.launch {
            val answer = GeminiHelper.askDevshree(getApiKey(), command, lang)
            speakLoudly(answer, listenAfter = true)
        }
    }

    private fun extractCallTarget(text: String): String {
        var name = text
        val removeWords = listOf(
            "please", "call", "to", "ko", "call karo", "phone lagao",
            "को कॉल करो", "को कॉल लगाओ", "को फोन लगाओ", "कॉल करो", "कॉल", "को"
        )
        for (w in removeWords) {
            name = name.replace(w, "", ignoreCase = true)
        }
        return name.trim()
    }

    private fun extractSmsTargetAndBody(text: String): Pair<String, String>? {
        val hindiMarkers = listOf("को मैसेज भेजो कि", "को sms भेजो कि", "को message भेजो कि", "को मैसेज भेजो", "को मैसेज करो")
        for (marker in hindiMarkers) {
            val idx = text.indexOf(marker, ignoreCase = true)
            if (idx > 0) {
                val target = text.substring(0, idx).trim()
                val body = text.substring(idx + marker.length).trim()
                if (target.isNotEmpty() && body.isNotEmpty()) return Pair(target, body)
            }
        }
        val enMarkers = listOf("send message to", "send sms to", "message")
        for (marker in enMarkers) {
            val idx = text.indexOf(marker, ignoreCase = true)
            if (idx >= 0) {
                val after = text.substring(idx + marker.length).trim()
                val splitIdx = after.indexOf(" that ", ignoreCase = true)
                if (splitIdx > 0) {
                    return Pair(after.substring(0, splitIdx).trim(), after.substring(splitIdx + 6).trim())
                }
            }
        }
        return null
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Devshree AI Voice Assistant",
                NotificationManager.IMPORTANCE_LOW
            )
            val manager = getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(statusText: String): Notification {
        val openIntent = Intent(this, MainActivity::class.java)
        val pendingIntent = PendingIntent.getActivity(
            this, 0, openIntent, PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("Devshree AI")
            .setContentText(statusText)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentIntent(pendingIntent)
            .setOngoing(true)
            .build()
    }

    override fun onDestroy() {
        isRunning = false
        serviceJob.cancel()
        mainHandler.removeCallbacksAndMessages(null)
        try {
            audioManager.mode = AudioManager.MODE_NORMAL
            muteAllSystemBeeps(false)
            speechRecognizer?.destroy()
            tts?.stop()
            tts?.shutdown()
            if (wakeLock?.isHeld == true) wakeLock?.release()
        } catch (_: Exception) {
        }
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
