package com.devshree.ai

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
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
import androidx.core.content.ContextCompat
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
    private var isDeepSleep = false
    private var isSpeaking = false
    private var isBeepMuted = false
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
        startForegroundNotification("Devshree Sun Rahi Hai ('Devshree' bolein)")

        audioManager = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        audioManager.mode = AudioManager.MODE_NORMAL

        tts = TextToSpeech(this, this)
        initSpeechRecognizer()
    }

    private fun muteBeepSound() {
        if (!isBeepMuted) {
            try {
                audioManager.adjustStreamVolume(AudioManager.STREAM_NOTIFICATION, AudioManager.ADJUST_MUTE, 0)
                audioManager.adjustStreamVolume(AudioManager.STREAM_SYSTEM, AudioManager.ADJUST_MUTE, 0)
                isBeepMuted = true
            } catch (_: Exception) {}
        }
    }

    private fun unmuteBeepSound() {
        if (isBeepMuted) {
            try {
                audioManager.adjustStreamVolume(AudioManager.STREAM_NOTIFICATION, AudioManager.ADJUST_UNMUTE, 0)
                audioManager.adjustStreamVolume(AudioManager.STREAM_SYSTEM, AudioManager.ADJUST_UNMUTE, 0)
                isBeepMuted = false
            } catch (_: Exception) {}
        }
    }

    private fun releaseMicCompletely() {
        mainHandler.post {
            try {
                speechRecognizer?.stopListening()
                speechRecognizer?.cancel()
                speechRecognizer?.destroy()
                speechRecognizer = null
            } catch (_: Exception) {
                speechRecognizer = null
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                isRunning = false
                isInConversation = false
                isDeepSleep = false
                unmuteBeepSound()
                releaseMicCompletely()
                tts.stop()
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_WAKE_UP -> {
                isRunning = true
                isDeepSleep = false
                isInConversation = true
                noMatchCount = 0
                startForegroundNotification("Devshree Active Hai - Boliye...")
                initSpeechRecognizer()
                speak("Ji, main Devshree hoon, aapki digital teacher. Bataiye?")
            }
            ACTION_START -> {
                isRunning = true
                isDeepSleep = false
                startForegroundNotification("Devshree Sun Rahi Hai ('Devshree' bolein)")
                startFastListening()
            }
        }
        return START_STICKY
    }

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            tts.language = Locale("hi", "IN")
            tts.setSpeechRate(1.0f)

            tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) {
                    isSpeaking = true
                    mainHandler.post {
                        try {
                            speechRecognizer?.cancel()
                        } catch (_: Exception) {}
                    }
                }

                override fun onDone(utteranceId: String?) {
                    isSpeaking = false
                    if (!isDeepSleep && isRunning) {
                        mainHandler.postDelayed({ startFastListening() }, 500)
                    }
                }

                override fun onError(utteranceId: String?) {
                    isSpeaking = false
                    if (!isDeepSleep && isRunning) {
                        mainHandler.postDelayed({ startFastListening() }, 500)
                    }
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
        if (!isRunning || isSpeaking || isDeepSleep) return
        mainHandler.post {
            try {
                if (audioManager.isMusicActive) {
                    enterDeepSleep("Media chal raha hai - Jagane ke liye yahan tap karein")
                    return@post
                }

                if (speechRecognizer == null) {
                    speechRecognizer = SpeechRecognizer.createSpeechRecognizer(this)
                    speechRecognizer?.setRecognitionListener(recognitionListener)
                }

                muteBeepSound()
                speechRecognizer?.cancel()

                val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE, "hi-IN")
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, "hi-IN")
                    putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 5)
                    putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                    putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 1600L)
                    putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 1300L)
                    putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_MINIMUM_LENGTH_MILLIS, 1500L)
                }
                speechRecognizer?.startListening(intent)
            } catch (e: Exception) {
                e.printStackTrace()
                mainHandler.postDelayed({ startFastListening() }, 1000)
            }
        }
    }

    private fun enterDeepSleep(reasonText: String) {
        isInConversation = false
        isDeepSleep = true
        unmuteBeepSound()
        releaseMicCompletely()
        startForegroundNotification(reasonText)
    }

    private val recognitionListener = object : RecognitionListener {
        override fun onReadyForSpeech(params: Bundle?) {}
        override fun onBeginningOfSpeech() {}
        override fun onRmsChanged(rmsdB: Float) {}
        override fun onBufferReceived(buffer: ByteArray?) {}
        override fun onEndOfSpeech() {}

        override fun onPartialResults(partialResults: Bundle?) {
            if (isDeepSleep || !isRunning) return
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
                startForegroundNotification("Devshree Active Hai - Boliye...")
                speak("Ji, main Devshree hoon, aapki digital teacher. Bataiye?")
            }
        }

        override fun onResults(results: Bundle?) {
            if (isSpeaking || isDeepSleep || !isRunning) return
            val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
            val finalText = matches?.firstOrNull { text ->
                wakeWordsList.any { w -> text.lowercase().contains(w) }
            } ?: matches?.firstOrNull()?.trim() ?: ""

            if (finalText.isBlank()) {
                startFastListening()
                return
            }

            val lowerText = finalText.lowercase().trim()
            val wordCount = lowerText.split(Regex("\\s+")).size
            noMatchCount = 0

            if (isExactWakeWord(lowerText)) {
                isInConversation = true
                startForegroundNotification("Devshree Active Hai - Boliye...")
                speak("Ji, main Devshree hoon, aapki digital teacher. Bataiye?")
                return
            }

            if (!isInConversation) {
                if (isWakeWordDetected(lowerText)) {
                    isInConversation = true
                    startForegroundNotification("Devshree Active Hai - Boliye...")
                    val stripped = stripWakeWord(finalText)
                    if (stripped.isBlank()) {
                        speak("Ji, main Devshree hoon, aapki digital teacher. Bataiye?")
                    } else {
                        routeCommand(stripped)
                    }
                } else {
                    startFastListening()
                }
                return
            }

            if (isEndConversationCommand(lowerText) && wordCount <= 5) {
                isInConversation = false
                startForegroundNotification("Sleep Mode - 'Devshree' bolein ya tap karein")
                speak("Theek hai, zaroorat ho toh Devshree boliyega.")
                return
            }

            if (isInterruptCommand(lowerText) && wordCount <= 3) {
                speak("Ji, main sun rahi hoon, aage boliye?")
                return
            }

            val cleanQuery = stripWakeWord(finalText)
            if (cleanQuery.isBlank()) {
                speak("Ji, boliye?")
            } else {
                routeCommand(cleanQuery)
            }
        }

        override fun onError(error: Int) {
            if (!isRunning || isSpeaking || isDeepSleep) return
            if (error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY || error == SpeechRecognizer.ERROR_CLIENT) {
                initSpeechRecognizer()
            }
            if (isInConversation) {
                noMatchCount++
                if (noMatchCount >= 6) {
                    isInConversation = false
                    noMatchCount = 0
                    startForegroundNotification("Sleep Mode - 'Devshree' bolein")
                }
            }
            mainHandler.postDelayed({ startFastListening() }, 400)
        }

        override fun onEvent(eventType: Int, params: Bundle?) {}
    }

    private fun isEndConversationCommand(text: String): Boolean {
        val exitWords = listOf(
            "that's all", "thats all", "that is all", "that soul",
            "bye", "goodbye", "good bye", "bye bye", "बाय", "बाई",
            "we are done", "we're done", "were done", "i am done", "i'm done", "done",
            "bas", "bas karo", "ho gaya", "kaam ho gaya", "बस", "हो गया",
            "ruko", "ab ruk jao", "chup", "chup ho jao", "रुको", "चुप",
            "stop", "stop listening", "sleep", "so jao", "सो जाओ",
            "thank you devshree", "thanks devshree",
            "shukriya", "dhanyawad", "शुक्रिया", "धन्यवाद",
            "alvida", "अलविदा", "good night"
        )
        return exitWords.any { text.contains(it) }
    }

    private fun isInterruptCommand(text: String): Boolean {
        val stopWords = listOf("stop", "bas", "ruko", "chup", "quiet", "hold on", "wait", "रुकिए", "बस", "रुको", "चुप")
        return stopWords.any { text.contains(it) }
    }

    private val wakeWordsList = listOf(
        "devshree",
        "hey devshree",
        "ye devshree",
        "a devshree",
        "dev shri",
        "hey dev shri",
        "ye dev shri",
        "a dev shri",
        "devshri",
        "देवश्री",
        "हे देवश्री",
        "ये देवश्री",
        "ए देवश्री",
        "देव श्री"
    )

    private fun isWakeWordDetected(text: String): Boolean {
        return wakeWordsList.any { text.contains(it) }
    }

    private fun isExactWakeWord(text: String): Boolean {
        val clean = text.replace(Regex("[^a-zA-Z0-9\\u0900-\\u097F\\s]"), "").trim()
        return wakeWordsList.any { it == clean }
    }

    private fun stripWakeWord(text: String): String {
        var result = text.trim()
        for (word in wakeWordsList) {
            if (result.lowercase().startsWith(word)) {
                result = result.substring(word.length).trim()
                break
            }
        }
        return result
    }

    private fun routeCommand(query: String) {
        val lower = query.lowercase()

        when {
            lower.contains("last call") || lower.contains("aakhiri call") || lower.contains("kiska phone aaya") -> {
                speak(getLastCallInfo())
            }
            (lower.contains("message") || lower.contains("sms") || lower.contains("मैसेज")) &&
                    (lower.contains("padho") || lower.contains("read") || lower.contains("batao") || lower.contains("पढ़ो")) -> {
                speak(readLastSms())
            }
            else -> {
                val quickCallTarget = extractQuickCallTarget(query)
                if (quickCallTarget != null) {
                    val found = findBestContactMatch(quickCallTarget)
                    if (found != null) {
                        enterDeepSleep("Call chal rahi hai - Wapas jagane ke liye tap karein")
                        speak("${found.first} ko call laga rahi hoon.")
                        dialNumber(found.second)
                        return
                    }
                }
                askGeminiFast(query)
            }
        }
    }

    private fun extractQuickCallTarget(query: String): String? {
        val lower = query.lowercase().trim()
        if (lower.contains("message") || lower.contains("sms") || lower.contains("मैसेज") || lower.contains("संदेश")) {
            return null
        }
        val patterns = listOf(
            Regex("^call\\s+(?:to\\s+)?(.+)$", RegexOption.IGNORE_CASE),
            Regex("^dial\\s+(.+)$", RegexOption.IGNORE_CASE),
            Regex("^(.+?)\\s+(?:ko|ka)\\s+(?:call|phone)\\s+(?:karo|lagao|laga do|milao)$", RegexOption.IGNORE_CASE),
            Regex("^(.+?)\\s+(?:को|का)\\s+(?:कॉल|फोन|फ़ोन)\\s+(?:करो|लगाओ|लगा दो|मिलाओ)$")
        )
        for (p in patterns) {
            val match = p.find(query.trim())
            if (match != null) {
                val rawName = match.groupValues[1].trim()
                if (rawName.isNotEmpty() && rawName.split(Regex("\\s+")).size <= 3) {
                    return rawName
                }
            }
        }
        return null
    }

    private fun transliterateHindiToEnglish(input: String): String {
        val map = mapOf(
            'अ' to "a", 'आ' to "aa", 'इ' to "i", 'ई' to "ee", 'उ' to "u", 'ऊ' to "oo",
            'ए' to "e", 'ऐ' to "ai", 'ओ' to "o", 'औ' to "au",
            'क' to "k", 'ख' to "kh", 'ग' to "g", 'घ' to "gh",
            'च' to "ch", 'छ' to "chh", 'ज' to "j", 'झ' to "jh",
            'ट' to "t", 'ठ' to "th", 'ड' to "d", 'ढ' to "dh", 'ण' to "n",
            'त' to "t", 'थ' to "th", 'द' to "d", 'ध' to "dh", 'न' to "n",
            'प' to "p", 'फ' to "f", 'ब' to "b", 'भ' to "bh", 'म' to "m",
            'य' to "y", 'र' to "r", 'ल' to "l", 'व' to "v",
            'श' to "sh", 'ष' to "sh", 'स' to "s", 'ह' to "h",
            'ा' to "a", 'ि' to "i", 'ी' to "ee", 'ु' to "u", 'ू' to "oo",
            'े' to "e", 'ै' to "ai", 'ो' to "o", 'ौ' to "au",
            'ं' to "n", 'ँ' to "n", 'ः' to "h", '्' to ""
        )
        val sb = StringBuilder()
        for (i in input.indices) {
            val ch = input[i]
            val mapped = map[ch]
            if (mapped != null) {
                sb.append(mapped)
                if (ch in 'क'..'ह' && i + 1 < input.length) {
                    val next = input[i + 1]
                    if (next in 'क'..'ह') sb.append('a')
                }
            } else {
                sb.append(ch)
            }
        }
        return sb.toString()
    }

    private fun getPhoneticKey(raw: String): String {
        val roman = transliterateHindiToEnglish(raw).lowercase().replace(Regex("[^a-z]"), "")
        if (roman.isEmpty()) return ""
        return roman
            .replace("ph", "f").replace("bh", "b").replace("gh", "g").replace("kh", "k")
            .replace("th", "t").replace("dh", "d").replace("sh", "s").replace("ch", "c")
            .replace("w", "v").replace("z", "j").replace("q", "k")
            .replace(Regex("[aeiouy]"), "")
            .replace(Regex("(.)\\1+"), "$1")
    }

    @SuppressLint("Range")
    private fun findBestContactMatch(spokenTarget: String): Pair<String, String>? {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) {
            return null
        }
        val cleanTarget = spokenTarget
            .replace(Regex("\\b(ji|bhai|sir|madam|ko|ka|ki|ke|जी|भाई|को|का)\\b", RegexOption.IGNORE_CASE), "")
            .trim()
        if (cleanTarget.isEmpty()) return null

        val romanTarget = transliterateHindiToEnglish(cleanTarget).lowercase().trim()
        val targetPhonetic = getPhoneticKey(cleanTarget)

        var exactMatch: Pair<String, String>? = null
        var startsWithMatch: Pair<String, String>? = null
        var containsMatch: Pair<String, String>? = null
        var phoneticMatch: Pair<String, String>? = null

        try {
            val cursor = contentResolver.query(
                ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                arrayOf(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME, ContactsContract.CommonDataKinds.Phone.NUMBER),
                null, null, null
            )
            cursor?.use {
                while (it.moveToNext()) {
                    val displayName = it.getString(it.getColumnIndex(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME)) ?: continue
                    val phoneNumber = it.getString(it.getColumnIndex(ContactsContract.CommonDataKinds.Phone.NUMBER)) ?: continue

                    val contactRoman = transliterateHindiToEnglish(displayName).lowercase().trim()
                    val contactWords = contactRoman.split(Regex("\\s+"))

                    if (displayName.equals(cleanTarget, ignoreCase = true) || contactRoman == romanTarget) {
                        exactMatch = Pair(displayName, phoneNumber)
                        break
                    }
                    if (startsWithMatch == null && (contactRoman.startsWith(romanTarget) || contactWords.any { w -> w.startsWith(romanTarget) })) {
                        startsWithMatch = Pair(displayName, phoneNumber)
                    }
                    if (containsMatch == null && romanTarget.length >= 3 && contactRoman.contains(romanTarget)) {
                        containsMatch = Pair(displayName, phoneNumber)
                    }
                    if (phoneticMatch == null && targetPhonetic.length >= 2) {
                        val contactFullPhonetic = getPhoneticKey(displayName)
                        val contactFirstWordPhonetic = getPhoneticKey(contactWords.firstOrNull() ?: "")
                        if (contactFullPhonetic == targetPhonetic || contactFirstWordPhonetic == targetPhonetic) {
                            phoneticMatch = Pair(displayName, phoneNumber)
                        }
                    }
                }
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }
        return exactMatch ?: startsWithMatch ?: containsMatch ?: phoneticMatch
    }

    private fun executeCallByNameOrNumber(target: String) {
        val cleanedName = target.trim()
        if (cleanedName.isEmpty()) {
            speak("Kisko call karna hai, naam ya number batayein.")
            return
        }
        val digits = cleanedName.replace(Regex("[^0-9+]"), "")
        if (digits.length >= 10) {
            enterDeepSleep("Call chal rahi hai - Wapas jagane ke liye tap karein")
            speak("$digits par call laga rahi hoon.")
            dialNumber(digits)
            return
        }
        val contactMatch = findBestContactMatch(cleanedName)
        if (contactMatch != null) {
            enterDeepSleep("Call chal rahi hai - Wapas jagane ke liye tap karein")
            speak("${contactMatch.first} ko call laga rahi hoon.")
            dialNumber(contactMatch.second)
            return
        }
        val callLogNumber = findNumberInCallLog(cleanedName)
        if (callLogNumber != null) {
            enterDeepSleep("Call chal rahi hai - Wapas jagane ke liye tap karein")
            speak("Call history se $cleanedName ko call laga rahi hoon.")
            dialNumber(callLogNumber)
            return
        }
        speak("Maaf kijiyega, $cleanedName ka number contacts mein nahi mila.")
    }

    @SuppressLint("Range")
    private fun findNumberInCallLog(nameQuery: String): String? {
        return try {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.READ_CALL_LOG) != PackageManager.PERMISSION_GRANTED) {
                return null
            }
            val romanQuery = transliterateHindiToEnglish(nameQuery).lowercase()
            val cursor = contentResolver.query(
                CallLog.Calls.CONTENT_URI,
                arrayOf(CallLog.Calls.CACHED_NAME, CallLog.Calls.NUMBER),
                null, null, "${CallLog.Calls.DATE} DESC"
            )
            cursor?.use {
                while (it.moveToNext()) {
                    val cached = it.getString(it.getColumnIndex(CallLog.Calls.CACHED_NAME)) ?: continue
                    val num = it.getString(it.getColumnIndex(CallLog.Calls.NUMBER)) ?: continue
                    val cachedRoman = transliterateHindiToEnglish(cached).lowercase()
                    if (cachedRoman.contains(romanQuery) || getPhoneticKey(cached) == getPhoneticKey(nameQuery)) {
                        return num
                    }
                }
            }
            null
        } catch (_: Exception) {
            null
        }
    }

    @SuppressLint("Range")
    private fun getLastCallInfo(): String {
        return try {
            val cursor = contentResolver.query(
                CallLog.Calls.CONTENT_URI,
                arrayOf(CallLog.Calls.CACHED_NAME, CallLog.Calls.NUMBER),
                null, null, "${CallLog.Calls.DATE} DESC"
            )
            cursor?.use {
                if (it.moveToFirst()) {
                    val name = it.getString(it.getColumnIndex(CallLog.Calls.CACHED_NAME))
                    val num = it.getString(it.getColumnIndex(CallLog.Calls.NUMBER))
                    val caller = if (name.isNullOrBlank()) num else name
                    "Aakhiri call $caller ka tha."
                } else "Call history mein koi call nahi hai."
            } ?: "Call history nahi padh saki."
        } catch (_: SecurityException) {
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
        } catch (_: SecurityException) {
            speak("Call karne ki permission Settings mein jaakar allow karein.")
        }
    }

    @Suppress("DEPRECATION")
    private fun executeSendSms(recipient: String, messageBody: String) {
        val namePart = recipient.trim()
        val bodyPart = messageBody.trim()
        if (namePart.isEmpty() || bodyPart.isEmpty()) {
            speak("Message bhejne ke liye naam aur sandesh dono batayein.")
            return
        }
        val digits = namePart.replace(Regex("[^0-9+]"), "")
        val contactMatch = if (digits.length >= 10) Pair(digits, digits) else findBestContactMatch(namePart)
        val number = contactMatch?.second ?: findNumberInCallLog(namePart)
        val finalDisplayName = contactMatch?.first ?: namePart

        if (number == null) {
            speak("$namePart ka number nahi mila, isliye message nahi bhej saki.")
            return
        }
        try {
            val smsManager = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                this.getSystemService(SmsManager::class.java) ?: SmsManager.getDefault()
            } else {
                SmsManager.getDefault()
            }
            smsManager.sendTextMessage(number, null, bodyPart, null, null)
            speak("$finalDisplayName ko message bhej diya gaya hai.")
        } catch (_: Exception) {
            speak("Message bhejne mein dikkat aayi, kripya SMS permission check karein.")
        }
    }

    @SuppressLint("Range")
    private fun readLastSms(): String {
        return try {
            val cursor = contentResolver.query(
                Telephony.Sms.Inbox.CONTENT_URI,
                arrayOf(Telephony.Sms.ADDRESS, Telephony.Sms.BODY),
                null, null, "${Telephony.Sms.DATE} DESC"
            )
            cursor?.use {
                if (it.moveToFirst()) {
                    val sender = it.getString(it.getColumnIndex(Telephony.Sms.ADDRESS))
                    val body = it.getString(it.getColumnIndex(Telephony.Sms.BODY))
                    "Aakhiri message $sender ka hai: $body"
                } else "Inbox mein koi message nahi hai."
            } ?: "Message nahi padh saki."
        } catch (_: SecurityException) {
            "SMS padhne ki permission nahi mili hai."
        }
    }

    private fun tryCallGeminiModel(host: String, model: String, apiKey: String, jsonBody: String): Pair<Int, String?> {
        return try {
            val cleanModel = model.removePrefix("models/")
            val fullUrl = "https://$host/v1beta/models/$cleanModel:generateContent?key=$apiKey"
            val conn = URL(fullUrl).openConnection() as HttpURLConnection
            conn.requestMethod = "POST"
            conn.setRequestProperty("Content-Type", "application/json; charset=UTF-8")
            conn.connectTimeout = 10000
            conn.readTimeout = 12000
            conn.doOutput = true

            OutputStreamWriter(conn.outputStream, "UTF-8").use {
                it.write(jsonBody)
                it.flush()
            }

            val code = conn.responseCode
            if (code == 200) {
                val responseText = conn.inputStream.bufferedReader().use { it.readText() }
                val reply = JSONObject(responseText)
                    .getJSONArray("candidates")
                    .getJSONObject(0)
                    .getJSONObject("content")
                    .getJSONArray("parts")
                    .getJSONObject(0)
                    .getString("text")
                    .replace("**", "")
                    .replace("*", "")
                    .replace("#", "")
                    .trim()
                Pair(200, reply)
            } else {
                Pair(code, null)
            }
        } catch (_: Exception) {
            Pair(0, null)
        }
    }

    private fun fetchAvailableModelFromServer(host: String, apiKey: String): String? {
        return try {
            val listUrl = URL("https://$host/v1beta/models?key=$apiKey")
            val conn = listUrl.openConnection() as HttpURLConnection
            conn.requestMethod = "GET"
            conn.connectTimeout = 8000
            conn.readTimeout = 8000
            if (conn.responseCode == 200) {
                val res = conn.inputStream.bufferedReader().use { it.readText() }
                val modelsArr = JSONObject(res).optJSONArray("models") ?: return null
                var fallbackModel: String? = null
                for (i in 0 until modelsArr.length()) {
                    val mObj = modelsArr.getJSONObject(i)
                    val name = mObj.optString("name", "")
                    val methods = mObj.optJSONArray("supportedGenerationMethods")?.toString() ?: ""
                    if (methods.contains("generateContent") && name.contains("gemini") &&
                        !name.contains("image") && !name.contains("tts") && !name.contains("live")
                    ) {
                        val clean = name.removePrefix("models/")
                        if (clean.contains("flash") || clean.contains("helium") || clean.contains("neon")) return clean
                        if (fallbackModel == null) fallbackModel = clean
                    }
                }
                fallbackModel
            } else null
        } catch (_: Exception) {
            null
        }
    }

    private fun askGeminiFast(prompt: String) {
        val apiKey = getSavedApiKey()
        if (apiKey.isEmpty()) {
            speak("Kripya pehle app kholkar apni Gemini API key save karein.")
            return
        }

        val langInstruction = if (getLanguageMode() == "EN") {
            "Reply in clear, simple English."
        } else {
            "Reply in natural, simple Hindi or Hinglish."
        }

        val systemRules = """
            You are 'Devshree', a smart AI Digital Teacher and voice assistant.
            STRICT RULES:
            1. NEVER say your name is Devas, Dev, or anything else. Your name is ONLY 'Devshree'.
            2. If user asks your name or introduction ("Tum kaun ho?", "Who are you?"), reply ONLY: "Main Devshree hoon. Main aapki digital teacher hoon." (or in English: "I am Devshree. I am your digital teacher.").
            3. Keep educational answers clear, simple, and short (2-3 lines) without markdown symbols (* or #).
            4. If user wants to CALL someone (e.g., 'Rahul ko call lagao' or 'Call Rahul'), reply ONLY:
               ACTION:CALL|ContactNameInEnglish
            5. If user wants to send SMS/MESSAGE (e.g., 'Rahul ko message bhejo ki main raste mein hoon'), reply ONLY:
               ACTION:SMS|ContactNameInEnglish|MessageText
            6. If user wants to search a video on YouTube (e.g., 'YouTube par Hanuman Chalisa dhundho' or 'Search ABCD rhymes on YouTube'), reply ONLY:
               ACTION:YOUTUBE|SearchQuery
            7. If user wants to open an app (e.g., 'YouTube kholo', 'Open WhatsApp'), reply ONLY:
               ACTION:OPEN_APP|AppName
            8. If user wants to turn torch/flashlight ON or OFF, reply ONLY:
               ACTION:TORCH|ON or ACTION:TORCH|OFF
            9. If user wants to change volume, reply ONLY:
               ACTION:VOLUME|UP or ACTION:VOLUME|DOWN or ACTION:VOLUME|MUTE or ACTION:VOLUME|UNMUTE
            10. $langInstruction
        """.trimIndent()

        thread {
            val models = listOf(
                "gemini-3.5-flash-lite",
                "gemini-helium",
                "gemini-3.8-flash",
                "gemini-4-neon",
                "gemini-2.5-flash-lite"
            )
            var successReply: String? = null
            var lastErrorCode = 0
            var lastExceptionMsg = ""
            val host = "generativelanguage" + ".googleapis.com"

            val jsonBody = JSONObject().apply {
                put("systemInstruction", JSONObject().apply {
                    put("parts", JSONArray().apply {
                        put(JSONObject().put("text", systemRules))
                    })
                })
                put("contents", JSONArray().apply {
                    put(JSONObject().apply {
                        put("parts", JSONArray().apply {
                            put(JSONObject().put("text", prompt))
                        })
                    })
                })
                put("generationConfig", JSONObject().apply {
                    put("maxOutputTokens", 220)
                    put("temperature", 0.4)
                })
            }.toString()

            for (model in models) {
                try {
                    val result = tryCallGeminiModel(host, model, apiKey, jsonBody)
                    lastErrorCode = result.first
                    if (lastErrorCode == 200 && !result.second.isNullOrEmpty()) {
                        successReply = result.second
                        break
                    }
                } catch (e: Exception) {
                    lastExceptionMsg = e.javaClass.simpleName
                }
            }

            if (successReply == null && lastErrorCode == 404) {
                val detectedModel = fetchAvailableModelFromServer(host, apiKey)
                if (!detectedModel.isNullOrEmpty()) {
                    val result = tryCallGeminiModel(host, detectedModel, apiKey, jsonBody)
                    lastErrorCode = result.first
                    if (lastErrorCode == 200) {
                        successReply = result.second
                    }
                }
            }

            mainHandler.post {
                if (!successReply.isNullOrEmpty()) {
                    val reply = successReply!!
                    when {
                        reply.startsWith("ACTION:CALL|") -> {
                            val name = reply.removePrefix("ACTION:CALL|").trim()
                            executeCallByNameOrNumber(name)
                        }
                        reply.startsWith("ACTION:SMS|") -> {
                            val parts = reply.removePrefix("ACTION:SMS|").split("|", limit = 2)
                            if (parts.size == 2) {
                                executeSendSms(parts[0], parts[1])
                            } else {
                                speak("Message bhejne ke liye naam aur sandesh dono batayein.")
                            }
                        }
                        reply.startsWith("ACTION:YOUTUBE|") -> {
                            val query = reply.removePrefix("ACTION:YOUTUBE|").trim()
                            val opened = PhoneActionHelper.searchYouTube(this@DevshreeService, query)
                            if (opened) {
                                enterDeepSleep("YouTube chal raha hai - Jagane ke liye tap karein")
                                speak("YouTube par $query khol rahi hoon.")
                            } else {
                                speak("YouTube kholne mein dikkat aayi.")
                            }
                        }
                        reply.startsWith("ACTION:OPEN_APP|") -> {
                            val appName = reply.removePrefix("ACTION:OPEN_APP|").trim()
                            val opened = PhoneActionHelper.openApp(this@DevshreeService, appName)
                            if (opened) {
                                if (appName.lowercase().contains("youtube") || appName.lowercase().contains("video") || appName.lowercase().contains("spotify")) {
                                    enterDeepSleep("$appName chal raha hai - Jagane ke liye tap karein")
                                }
                                speak("$appName khol rahi hoon.")
                            } else {
                                speak("Mujhe phone mein $appName app nahi mili.")
                            }
                        }
                        reply.startsWith("ACTION:TORCH|") -> {
                            val state = reply.removePrefix("ACTION:TORCH|").trim().uppercase()
                            val done = PhoneActionHelper.toggleTorch(this@DevshreeService, state == "ON")
                            if (done) {
                                speak(if (state == "ON") "Torch on kar di hai." else "Torch band kar di hai.")
                            } else {
                                speak("Torch control karne mein dikkat aayi.")
                            }
                        }
                        reply.startsWith("ACTION:VOLUME|") -> {
                            val action = reply.removePrefix("ACTION:VOLUME|").trim()
                            PhoneActionHelper.controlVolume(this@DevshreeService, action)
                            speak("Awaaz set kar di hai.")
                        }
                        else -> {
                            speak(reply)
                        }
                    }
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
        try {
            speechRecognizer?.cancel()
        } catch (_: Exception) {}
        val params = Bundle()
        val utteranceId = System.currentTimeMillis().toString()
        tts.speak(text, TextToSpeech.QUEUE_FLUSH, params, utteranceId)
    }

    private fun startForegroundNotification(statusText: String = "Tap here to talk anytime (even after YouTube)") {
        val channelId = "DevshreeSilentChannelV3"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                channelId,
                "Devshree Digital Teacher",
                NotificationManager.IMPORTANCE_MIN
            ).apply {
                setSound(null, null)
                enableVibration(false)
                setShowBadge(false)
            }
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
            .setContentTitle("Devshree - Digital Teacher")
            .setContentText(statusText)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentIntent(pendingWakeIntent)
            .setSilent(true)
            .setOnlyAlertOnce(true)
            .build()

        try {
            startForeground(1, notification)
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    override fun onDestroy() {
        isRunning = false
        unmuteBeepSound()
        releaseMicCompletely()
        tts.stop()
        tts.shutdown()
        audioManager.mode = AudioManager.MODE_NORMAL
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
