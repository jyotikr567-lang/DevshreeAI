package com.devshree.ai

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.CallLog
import android.provider.ContactsContract
import android.provider.Telephony
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.telephony.SmsManager
import androidx.core.app.NotificationCompat
import org.json.JSONArray
import org.json.JSONObject
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import kotlin.concurrent.thread

class DevshreeService : Service(), TextToSpeech.OnInitListener {

    companion object {
        const val ACTION_START = "com.devshree.ai.ACTION_START"
        const val ACTION_STOP = "com.devshree.ai.ACTION_STOP"
        const val ACTION_WAKE_UP = "com.devshree.ai.ACTION_WAKE_UP"
        var isRunning = false
    }

    private var speechRecognizer: SpeechRecognizer? = null
    private lateinit var tts: TextToSpeech
    private lateinit var audioManager: AudioManager

    private var isInConversation = false
    private var isSpeaking = false
    private var noMatchCount = 0
    private val mainHandler = Handler(Looper.getMainLooper())

    private fun getSavedApiKey(): String {
        val prefs = getSharedPreferences("DevshreePrefs", Context.MODE_PRIVATE)
        return prefs.getString("gemini_api_key", "")?.trim() ?: ""
    }

    private fun getLanguageMode(): String {
        val prefs = getSharedPreferences("DevshreePrefs", Context.MODE_PRIVATE)
        return prefs.getString("language_mode", "HI") ?: "HI"
    }

    override fun onCreate() {
        super.onCreate()
        isRunning = true
        startForegroundNotification()

        audioManager = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        audioManager.mode = AudioManager.MODE_NORMAL

        tts = TextToSpeech(this, this)
        initSpeechRecognizer()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                isRunning = false
                isInConversation = false
                speechRecognizer?.destroy()
                tts.stop()
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_WAKE_UP -> {
                speechRecognizer?.cancel()
                isInConversation = true
                noMatchCount = 0
                speak("Haan, boliye?")
            }
            ACTION_START -> {
                isRunning = true
                startFastListening()
            }
        }
        return START_STICKY
    }

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            tts.language = Locale("hi", "IN")
            tts.setSpeechRate(1.15f)

            tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) {
                    isSpeaking = true
                    mainHandler.post { startFastListening() }
                }

                override fun onDone(utteranceId: String?) {
                    isSpeaking = false
                    mainHandler.post { startFastListening() }
                }

                override fun onError(utteranceId: String?) {
                    isSpeaking = false
                    mainHandler.post { startFastListening() }
                }
            })

            startFastListening()
        }
    }

    private fun initSpeechRecognizer() {
        mainHandler.post {
            try {
                speechRecognizer?.destroy()
                speechRecognizer = SpeechRecognizer.createSpeechRecognizer(this)
                speechRecognizer?.setRecognitionListener(recognitionListener)
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
    }

    private fun startFastListening() {
        if (!isRunning) return
        mainHandler.post {
            try {
                if (audioManager.isMusicActive && !isInConversation && !isSpeaking) {
                    speechRecognizer?.cancel()
                    mainHandler.postDelayed({ startFastListening() }, 1500)
                    return@post
                }

                speechRecognizer?.cancel()
                val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE, "en-IN")
                    putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)

                    putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 550L)
                    putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 400L)
                    putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_MINIMUM_LENGTH_MILLIS, 250L)
                }
                speechRecognizer?.startListening(intent)
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
    }

    private val recognitionListener = object : RecognitionListener {
        override fun onReadyForSpeech(params: Bundle?) {}
        override fun onBeginningOfSpeech() {}
        override fun onRmsChanged(rmsdB: Float) {}
        override fun onBufferReceived(buffer: ByteArray?) {}
        override fun onEndOfSpeech() {}
        override fun onEvent(eventType: Int, params: Bundle?) {}

        override fun onPartialResults(partialResults: Bundle?) {
            val matches = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
            val partialText = matches?.firstOrNull()?.lowercase()?.trim() ?: return

            if (isSpeaking) {
                if (isInterruptCommand(partialText)) {
                    tts.stop()
                    isSpeaking = false
                    speechRecognizer?.cancel()
                    isInConversation = true
                    speak("Ji, ruk gayi. Aage boliye?")
                }
                return
            }

            if (!isInConversation && isWakeWordDetected(partialText)) {
                speechRecognizer?.cancel()
                isInConversation = true
                noMatchCount = 0
                speak("Haan, boliye?")
            }
        }

        override fun onResults(results: Bundle?) {
            val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
            val finalText = matches?.firstOrNull()?.trim() ?: ""

            if (finalText.isBlank()) {
                startFastListening()
                return
            }

            val lowerText = finalText.lowercase()
            val wordCount = lowerText.split(Regex("\\s+")).size

            if (isSpeaking) {
                if (isInterruptCommand(lowerText)) {
                    tts.stop()
                    isSpeaking = false
                    isInConversation = true
                    speak("Ji, boliye?")
                } else {
                    startFastListening()
                }
                return
            }

            noMatchCount = 0

            if (!isInConversation) {
                if (isWakeWordDetected(lowerText)) {
                    isInConversation = true
                    speak("Haan, boliye?")
                } else {
                    startFastListening()
                }
                return
            }

            if (isEndConversationCommand(lowerText) && wordCount <= 5) {
                isInConversation = false
                speak("Alright, I'm on standby. Just say Hey Devshree whenever you need me.")
                return
            }

            if (isInterruptCommand(lowerText) && wordCount <= 3) {
                speak("Ji, main sun rahi hoon, aage boliye?")
                return
            }

            routeCommand(finalText)
        }

        override fun onError(error: Int) {
            if (!isRunning) return
            if (error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY || error == SpeechRecognizer.ERROR_CLIENT) {
                initSpeechRecognizer()
            }
            if (isInConversation && !isSpeaking) {
                noMatchCount++
                if (noMatchCount >= 4) {
                    isInConversation = false
                    noMatchCount = 0
                }
            }
            mainHandler.postDelayed({ startFastListening() }, 150)
        }
    }

    private fun isEndConversationCommand(text: String): Boolean {
        val exitWords = listOf(
            "bye", "buy", "bai", "goodbye", "good bye", "good buy", "बाय", "बाई",
            "that's all", "thats all", "that soul", "that's it", "thats it", "that sit",
            "we are done", "we're done", "were done", "i am done", "i'm done",
            "im done", "all done", "over and out", "over & out", "work done",
            "standby", "stand by", "stand buy", "take a break", "take break",
            "go to sleep", "go sleep", "rest now", "no more questions", "nothing else",
            "see you", "cu", "see ya", "thank you", "thanks", "thank u",
            "dhanyawad", "shukriya", "धन्यवाद", "शुक्रिया",
            "alvida", "alwida", "bas itna hi", "bus itna hi",
            "baat khatam", "bat khatam", "kaam ho gaya", "kam ho gaya",
            "ab aaram karo", "ab jao", "अलविदा", "बस इतना ही", "बात खत्म"
        )
        return exitWords.any { text.contains(it) }
    }

    private fun isInterruptCommand(text: String): Boolean {
        val stopWords = listOf(
            "stop", "top", "istop", "bas", "bus", "buss",
            "ruko", "ruk jao", "chup", "quiet", "hold on", "wait",
            "स्टॉप", "बस", "रुको", "चुप"
        )
        return stopWords.any { text.contains(it) }
    }

    private fun isWakeWordDetected(text: String): Boolean {
        val wakeWords = listOf(
            "hey devshree", "hey dev shri", "hey devshri", "a devshree",
            "devshree", "dev shri", "devshri", "aishri", "aishree", "hey shri",
            "हे देवश्री", "देवश्री", "हे देव श्री", "ऐश्री", "देव श्री"
        )
        return wakeWords.any { text.contains(it) }
    }

    private fun routeCommand(query: String) {
        val lower = query.lowercase()

        when {
            lower.contains("last call") || lower.contains("aakhiri call") || lower.contains("kiska phone aaya") -> {
                speak(getLastCallInfo())
            }
            lower.contains("call") || lower.contains("phone lagao") || lower.contains("कॉल") -> {
                handleCallCommand(query)
            }
            (lower.contains("message") || lower.contains("sms") || lower.contains("मैसेज")) &&
                    (lower.contains("padho") || lower.contains("read") || lower.contains("batao") || lower.contains("पढ़ो")) -> {
                speak(readLastSms())
            }
            lower.contains("message") || lower.contains("sms") || lower.contains("मैसेज") -> {
                handleSmsCommand(query)
            }
            else -> {
                askGeminiFast(query)
            }
        }
    }

    @SuppressLint("Range")
    private fun handleCallCommand(spokenText: String) {
        val cleanedName = (" " + spokenText.lowercase() + " ")
            .replace(Regex("\\b(call|ko|lagao|karo|phone|dial|to|please|zara)\\b"), " ")
            .replace(" कॉल ", " ")
            .replace(" को ", " ")
            .replace(" लगाओ ", " ")
            .replace(" करो ", " ")
            .replace(Regex("\\s+"), " ")
            .trim()

        if (cleanedName.isEmpty()) {
            speak("Kisko call karna hai, naam ya number batayein.")
            return
        }

        val digits = cleanedName.replace(Regex("[^0-9+]"), "")
        if (digits.length >= 10) {
            speak("$digits par call laga rahi hoon.")
            dialNumber(digits)
            return
        }

        val contactNumber = findNumberInContacts(cleanedName)
        if (contactNumber != null) {
            speak("$cleanedName ko call laga rahi hoon.")
            dialNumber(contactNumber)
            return
        }

        val callLogNumber = findNumberInCallLog(cleanedName)
        if (callLogNumber != null) {
            speak("Call history se $cleanedName ko call laga rahi hoon.")
            dialNumber(callLogNumber)
            return
        }

        speak("Maaf kijiyega, $cleanedName ka number contacts ya call history mein nahi mila.")
    }

    @SuppressLint("Range")
    private fun findNumberInContacts(nameQuery: String): String? {
        return try {
            val cursor = contentResolver.query(
                ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                arrayOf(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME, ContactsContract.CommonDataKinds.Phone.NUMBER),
                "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} LIKE ?",
                arrayOf("%$nameQuery%"),
                null
            )
            cursor?.use {
                if (it.moveToFirst()) it.getString(it.getColumnIndex(ContactsContract.CommonDataKinds.Phone.NUMBER)) else null
            }
        } catch (e: Exception) {
            null
        }
    }

    @SuppressLint("Range")
    private fun findNumberInCallLog(nameQuery: String): String? {
        return try {
            val cursor = contentResolver.query(
                CallLog.Calls.CONTENT_URI,
                arrayOf(CallLog.Calls.CACHED_NAME, CallLog.Calls.NUMBER),
                "${CallLog.Calls.CACHED_NAME} LIKE ?",
                arrayOf("%$nameQuery%"),
                "${CallLog.Calls.DATE} DESC"
            )
            cursor?.use {
                if (it.moveToFirst()) it.getString(it.getColumnIndex(CallLog.Calls.NUMBER)) else null
            }
        } catch (e: Exception) {
            null
        }
    }

    @SuppressLint("Range")
    private fun getLastCallInfo(): String {
        return try {
            val cursor = contentResolver.query(
                CallLog.Calls.CONTENT_URI,
                arrayOf(CallLog.Calls.CACHED_NAME, CallLog.Calls.NUMBER),
                null, null,
                "${CallLog.Calls.DATE} DESC"
            )
            cursor?.use {
                if (it.moveToFirst()) {
                    val name = it.getString(it.getColumnIndex(CallLog.Calls.CACHED_NAME))
                    val number = it.getString(it.getColumnIndex(CallLog.Calls.NUMBER))
                    val caller = if (!name.isNullOrEmpty()) name else number
                    "Aakhiri call $caller ki thi."
                } else "Call history khaali hai."
            } ?: "Call history nahi padh pa rahi hoon."
        } catch (e: SecurityException) {
            "Call history padhne ki permission nahi mili hai."
        }
    }

    private fun dialNumber(phoneNumber: String) {
        try {
            val intent = Intent(Intent.ACTION_CALL).apply {
                data = Uri.parse("tel:$phoneNumber")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            startActivity(intent)
        } catch (e: SecurityException) {
            speak("Call karne ki permission Settings mein jaakar allow karein.")
        }
    }

    @Suppress("DEPRECATION")
    private fun handleSmsCommand(spokenText: String) {
        val lower = spokenText.lowercase()
        val splitParts = when {
            lower.contains(" ki ") -> spokenText.split(Regex("(?i)\\bki\\b"), limit = 2)
            lower.contains(" that ") -> spokenText.split(Regex("(?i)\\bthat\\b"), limit = 2)
            spokenText.contains(" कि ") -> spokenText.split(" कि ", limit = 2)
            else -> emptyList()
        }

        if (splitParts.size < 2) {
            speak("Message bhejne ke liye aise bolein: Rahul ko message bhejo ki main ghar par hoon.")
            return
        }

        val namePart = (" " + splitParts[0].lowercase() + " ")
            .replace(Regex("\\b(message|sms|bhejo|send|ko|to)\\b"), " ")
            .replace(" मैसेज ", " ")
            .replace(" भेजो ", " ")
            .replace(" को ", " ")
            .replace(Regex("\\s+"), " ")
            .trim()
        val messageBody = splitParts[1].trim()

        val number = findNumberInContacts(namePart) ?: findNumberInCallLog(namePart)
        if (number == null) {
            speak("$namePart ka number nahi mila, isliye message nahi bhej saki.")
            return
        }

        try {
            val smsManager: SmsManager = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                this.getSystemService(SmsManager::class.java) ?: SmsManager.getDefault()
            } else {
                SmsManager.getDefault()
            }
            smsManager.sendTextMessage(number, null, messageBody, null, null)
            speak("$namePart ko message bhej diya gaya hai.")
        } catch (e: Exception) {
            speak("Message bhejne mein dikkat aayi, kripya SMS permission check karein.")
        }
    }

    @SuppressLint("Range")
    private fun readLastSms(): String {
        return try {
            val cursor = contentResolver.query(
                Telephony.Sms.Inbox.CONTENT_URI,
                arrayOf(Telephony.Sms.ADDRESS, Telephony.Sms.BODY),
                null, null,
                "${Telephony.Sms.DATE} DESC"
            )
            cursor?.use {
                if (it.moveToFirst()) {
                    val sender = it.getString(it.getColumnIndex(Telephony.Sms.ADDRESS))
                    val body = it.getString(it.getColumnIndex(Telephony.Sms.BODY))
                    "Aakhiri message $sender ka hai: $body"
                } else "Inbox mein koi message nahi hai."
            } ?: "Message nahi padh saki."
        } catch (e: SecurityException) {
            "SMS padhne ki permission nahi mili hai."
        }
    }

    private fun askGeminiFast(prompt: String) {
        val apiKey = getSavedApiKey()
        if (apiKey.isEmpty()) {
            speak("Kripya pehle app kholkar apni Gemini API key save karein.")
            return
        }

        val langInstruction = if (getLanguageMode() == "EN") {
            "Reply in simple English."
        } else {
            "Reply in natural Hindi or Hinglish."
        }

        thread {
            val models = listOf(
                "gemini-3-flash-preview",
                "gemini-2.5-flash",
                "gemini-2.5-flash-lite"
            )
            var successReply: String? = null
            var lastErrorCode = 0
            var lastExceptionMsg = ""
            val host = "generativelanguage" + ".googleapis.com"

            for (model in models) {
                try {
                    val fullUrl = "https://$host/v1beta/models/$model:generateContent?key=$apiKey"
                    val url = URL(fullUrl)
                    val conn = url.openConnection() as HttpURLConnection
                    conn.requestMethod = "POST"
                    conn.setRequestProperty("Content-Type", "application/json")
                    conn.connectTimeout = 8000
                    conn.readTimeout = 10000
                    conn.doOutput = true

                    val fullPrompt = "Your name is Devshree. Give a very short, direct answer in 1-2 lines without markdown stars (*). $langInstruction Question: $prompt"

                    val jsonBody = JSONObject().apply {
                        put("contents", JSONArray().apply {
                            put(JSONObject().apply {
                                put("parts", JSONArray().apply {
                                    put(JSONObject().put("text", fullPrompt))
                                })
                            })
                        })
                        put("generationConfig", JSONObject().apply {
                            put("maxOutputTokens", 150)
                            put("temperature", 0.5)
                        })
                    }

                    OutputStreamWriter(conn.outputStream).use { it.write(jsonBody.toString()) }
                    lastErrorCode = conn.responseCode

                    if (lastErrorCode == 200) {
                        val responseText = conn.inputStream.bufferedReader().readText()
                        val jsonResponse = JSONObject(responseText)
                        successReply = jsonResponse.getJSONArray("candidates")
                            .getJSONObject(0)
                            .getJSONObject("content")
                            .getJSONArray("parts")
                            .getJSONObject(0)
                            .getString("text")
                            .replace("*", "")
                            .trim()
                        break
                    }
                } catch (e: Exception) {
                    lastExceptionMsg = e.javaClass.simpleName
                    e.printStackTrace()
                }
            }

            mainHandler.post {
                if (!successReply.isNullOrEmpty()) {
                    speak(successReply)
                } else if (lastErrorCode == 400 || lastErrorCode == 403) {
                    speak("Aapki Gemini API key galat hai ya block hai, kripya nayi key daalein.")
                } else if (lastErrorCode == 429) {
                    speak("API key ki free limit poori ho gayi hai, thodi der baad try karein.")
                } else if (lastErrorCode != 0) {
                    speak("Server error code $lastErrorCode aaya hai.")
                } else {
                    speak("Internet connection error $lastExceptionMsg aaya hai, kripya mobile data check karein.")
                }
            }
        }
    }

    private fun speak(text: String) {
        isSpeaking = true
        val params = Bundle()
        val utteranceId = System.currentTimeMillis().toString()
        tts.speak(text, TextToSpeech.QUEUE_FLUSH, params, utteranceId)
    }

    private fun startForegroundNotification() {
        val channelId = "DevshreeChannel"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(channelId, "Devshree Voice Assistant", NotificationManager.IMPORTANCE_LOW)
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }

        val wakeIntent = Intent(this, DevshreeService::class.java).apply {
            action = ACTION_WAKE_UP
        }
        val pendingWakeIntent = PendingIntent.getService(
            this, 0, wakeIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notification: Notification = NotificationCompat.Builder(this, channelId)
            .setContentTitle("Devshree Active")
            .setContentText("Tap here to talk anytime (even during YouTube)")
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentIntent(pendingWakeIntent)
            .build()

        try {
            startForeground(1, notification)
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    override fun onDestroy() {
        isRunning = false
        speechRecognizer?.destroy()
        tts.stop()
        tts.shutdown()
        audioManager.mode = AudioManager.MODE_NORMAL
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
