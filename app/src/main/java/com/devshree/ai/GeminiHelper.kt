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
        if (apiKey.isBlank()) {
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

        val models = listOf("gemini-2.5-flash", "gemini-2.5-flash-lite")
        var lastError = ""

        for (model in models) {
            try {
                val host = "generativelanguage" + ".googleapis.com"
                val path = "/v1beta/models/$model:generateContent?key="
                val fullUrl = "https://" + host + path + apiKey.trim()
                val url = URL(fullUrl)

                val conn = url.openConnection() as HttpURLConnection
                conn.requestMethod = "POST"
                conn.setRequestProperty("Content-Type", "application/json; charset=UTF-8")
                conn.connectTimeout = 15000
                conn.readTimeout = 20000
                conn.doOutput = true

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
                }

                OutputStreamWriter(conn.outputStream, "UTF-8").use { writer ->
                    writer.write(jsonBody.toString())
                    writer.flush()
                }

                val responseCode = conn.responseCode
                if (responseCode == 200) {
                    val responseText = conn.inputStream.bufferedReader().use { it.readText() }
                    val jsonResponse = JSONObject(responseText)
                    val candidates = jsonResponse.optJSONArray("candidates")
                    if (candidates != null && candidates.length() > 0) {
                        val content = candidates.getJSONObject(0).optJSONObject("content")
                        val parts = content?.optJSONArray("parts")
                        if (parts != null && parts.length() > 0) {
                            val rawAnswer = parts.getJSONObject(0).optString("text", "")
                            return@withContext rawAnswer
                                .replace("**", "")
                                .replace("*", "")
                                .replace("#", "")
                                .trim()
                        }
                    }
                } else {
                    val errorText = conn.errorStream?.bufferedReader()?.use { it.readText() } ?: ""
                    lastError = try {
                        JSONObject(errorText).optJSONObject("error")?.optString("message") ?: "Code $responseCode"
                    } catch (e: Exception) {
                        "Code $responseCode"
                    }
                }
            } catch (e: Exception) {
                lastError = e.message ?: "Network error"
            }
        }

        return@withContext if (languageMode == "EN") {
            "Server error: $lastError"
        } else {
            "सर्वर एरर: $lastError"
        }
    }
}
