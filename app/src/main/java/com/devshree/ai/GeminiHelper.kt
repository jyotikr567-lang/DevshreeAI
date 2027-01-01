package com.devshree.ai

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL

object GeminiHelper {

    suspend fun askDevshree(
        apiKey: String,
        question: String,
        languageMode: String = "HI"
    ): String = withContext(Dispatchers.IO) {
        val cleanKey = apiKey.trim()
        if (cleanKey.isBlank()) {
            return@withContext if (languageMode == "EN") {
                "Please enter your Gemini API Key in the Devshree app first."
            } else {
                "कृपया पहले देवश्री ऐप में अपनी जेमिनी एपीआई की डालें।"
            }
        }

        val systemInstruction = """
            You are 'Devshree', a warm, patient, and expert AI Digital Teacher and smart phone assistant.
            
            Strict Rules:
            1. NEVER say your name is Devas, Dev, or anything else. Your name is ONLY 'Devshree'.
            2. If the user asks for your name or introduction ("Tum kaun ho?", "Who are you?", "Apna parichay do"), ALWAYS reply:
               - In Hindi: "मैं देवश्री हूँ। मैं आपकी डिजिटल टीचर हूँ।"
               - In English: "I am Devshree. I am your digital teacher."
            3. Do NOT repeat your introduction in normal answers unless asked.
            4. Answer educational questions across all subjects (Nursery to Graduation: Maths, Science, History, Geography, English, Hindi) in clear, simple spoken language without markdown symbols (*, #, **).
            
            PHONE CONTROL ACTIONS (Reply ONLY in these exact formats with NO extra words when user asks to do an action):
            - Call someone (e.g., "Call Rahul", "Rahul ko phone lagao"):
              ACTION:CALL|ContactName
            - Send SMS/Message (e.g., "Message Rahul that I am coming", "Papa ko message bhejo main ghar aa raha hoon"):
              ACTION:SMS|ContactName|MessageText
            - Search video on YouTube (e.g., "YouTube par Hanuman Chalisa dhundho", "Search ABCD rhymes on YouTube"):
              ACTION:YOUTUBE|SearchQuery
            - Open any App (e.g., "Open WhatsApp", "YouTube kholo", "Camera kholo"):
              ACTION:OPEN_APP|AppName
            - Torch / Flashlight (e.g., "Torch jalao", "Turn off flashlight"):
              ACTION:TORCH|ON or ACTION:TORCH|OFF
            - Volume control (e.g., "Awaaz badhao", "Volume kam karo", "Mute phone"):
              ACTION:VOLUME|UP or ACTION:VOLUME|DOWN or ACTION:VOLUME|MUTE or ACTION:VOLUME|UNMUTE
        """.trimIndent()

        val models = listOf(
            "gemini-3.5-flash-lite",
            "gemini-helium",
            "gemini-3.8-flash",
            "gemini-4-neon",
            "gemini-2.5-flash-lite"
        )
        val host = "generativelanguage" + ".googleapis.com"
        var lastError = ""
        var lastCode = 0

        val jsonBody = JSONObject().apply {
            put("systemInstruction", JSONObject().apply {
                put("parts", JSONArray().apply {
                    put(JSONObject().put("text", systemInstruction))
                })
            })
            put("contents", JSONArray().apply {
                put(JSONObject().apply {
                    put("parts", JSONArray().apply {
                        put(JSONObject().put("text", question))
                    })
                })
            })
        }.toString()

        for (model in models) {
            val result = callModel(host, model, cleanKey, jsonBody)
            lastCode = result.first
            if (lastCode == 200 && !result.second.isNullOrBlank()) {
                return@withContext result.second!!
            }
            lastError = result.second ?: "Code $lastCode"
        }

        // Auto-fallback: Agar 404 aaye toh Google server se live active model fetch karega
        if (lastCode == 404) {
            val liveModel = fetchAvailableModel(host, cleanKey)
            if (liveModel != null) {
                val result = callModel(host, liveModel, cleanKey, jsonBody)
                if (result.first == 200 && !result.second.isNullOrBlank()) {
                    return@withContext result.second!!
                }
            }
        }

        return@withContext if (languageMode == "EN") {
            "Server error: $lastError"
        } else {
            "सर्वर एरर: $lastError"
        }
    }

    private fun callModel(host: String, model: String, apiKey: String, jsonBody: String): Pair<Int, String?> {
        return try {
            val cleanModel = model.removePrefix("models/")
            val fullUrl = "https://$host/v1beta/models/$cleanModel:generateContent?key=$apiKey"
            val conn = URL(fullUrl).openConnection() as HttpURLConnection
            conn.requestMethod = "POST"
            conn.setRequestProperty("Content-Type", "application/json; charset=UTF-8")
            conn.connectTimeout = 12000
            conn.readTimeout = 15000
            conn.doOutput = true

            OutputStreamWriter(conn.outputStream, "UTF-8").use { writer ->
                writer.write(jsonBody)
                writer.flush()
            }

            val code = conn.responseCode
            if (code == 200) {
                val responseText = conn.inputStream.bufferedReader().use { it.readText() }
                val rawAnswer = JSONObject(responseText)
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
                Pair(200, rawAnswer)
            } else {
                val errorText = conn.errorStream?.bufferedReader()?.use { it.readText() } ?: ""
                val msg = try {
                    JSONObject(errorText).optJSONObject("error")?.optString("message") ?: "Code $code"
                } catch (_: Exception) {
                    "Code $code"
                }
                Pair(code, msg)
            }
        } catch (e: Exception) {
            Pair(0, e.message ?: "Network error")
        }
    }

    private fun fetchAvailableModel(host: String, apiKey: String): String? {
        return try {
            val conn = URL("https://$host/v1beta/models?key=$apiKey").openConnection() as HttpURLConnection
            conn.requestMethod = "GET"
            conn.connectTimeout = 8000
            conn.readTimeout = 8000
            if (conn.responseCode == 200) {
                val res = conn.inputStream.bufferedReader().use { it.readText() }
                val arr = JSONObject(res).optJSONArray("models") ?: return null
                var fallback: String? = null
                for (i in 0 until arr.length()) {
                    val obj = arr.getJSONObject(i)
                    val name = obj.optString("name", "")
                    val methods = obj.optJSONArray("supportedGenerationMethods")?.toString() ?: ""
                    if (methods.contains("generateContent") && name.contains("gemini") &&
                        !name.contains("image") && !name.contains("tts") && !name.contains("live")
                    ) {
                        val clean = name.removePrefix("models/")
                        if (clean.contains("flash") || clean.contains("helium") || clean.contains("neon")) return clean
                        if (fallback == null) fallback = clean
                    }
                }
                fallback
            } else null
        } catch (_: Exception) {
            null
        }
    }
}
