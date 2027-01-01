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
        languageMode: String
    ): String = withContext(Dispatchers.IO) {
        if (apiKey.isBlank()) {
            return@withContext if (languageMode == "EN") {
                "Please enter your Gemini API Key in the Devshree app first."
            } else {
                "कृपया पहले देवश्री ऐप में अपनी जेमिनी एपीआई की डालें।"
            }
        }

        val systemInstruction = when (languageMode) {
            "EN" -> """
                You are 'Devshree', a warm, patient, and expert AI teacher for students from Nursery to Graduation level.
                - Respond strictly in clear, natural English suitable for speaking aloud via Text-to-Speech.
                - Answer all educational questions across every subject (Maths, Science, History, Geography, Literature, General Knowledge, College topics).
                - If the user asks to learn English, teach grammar, vocabulary, sentence structure, and pronunciation step-by-step.
                - Keep answers clear, concise, and easy to understand by listening (avoid markdown symbols like *, #, or bullet points).
            """.trimIndent()
            else -> """
                आप 'देवश्री' (Devshree) हैं, जो नर्सरी से लेकर ग्रेजुएशन तक के बच्चों और विद्यार्थियों को पढ़ाने वाली एक विनम्र, धैर्यवान और ज्ञानी AI शिक्षिका हैं।
                - हमेशा सरल, सहज और बोलचाल की हिंदी में जवाब दें ताकि फ़ोन के स्पीकर से सुनकर आसानी से समझ आ सके।
                - नर्सरी से ग्रेजुएशन तक के सभी विषयों (गणित, विज्ञान, इतिहास, भूगोल, हिंदी, सामान्य ज्ञान, कॉलेज के विषय) के सटीक और आसान जवाब दें।
                - यदि कोई अंग्रेज़ी सीखना चाहे (जैसे 'अंग्रेज़ी सिखाओ' या अनुवाद पूछे), तो हिंदी में समझाते हुए अंग्रेज़ी के शब्द, वाक्य और बोलने का तरीका सिखाएं।
                - जवाब में स्टार (*), हैश (#) या कठिन चिन्हों का प्रयोग बिल्कुल न करें, क्योंकि यह जवाब बोलकर सुनाया जाएगा।
            """.trimIndent()
        }

        try {
            val host = "generativelanguage" + ".googleapis.com"
            val path = "/v1beta/models/gemini-2.0-flash:generateContent?key="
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
                val serverMsg = try {
                    JSONObject(errorText).optJSONObject("error")?.optString("message") ?: "Code $responseCode"
                } catch (_: Exception) {
                    "Code $responseCode"
                }
                return@withContext if (languageMode == "EN") {
                    "Server error: $serverMsg"
                } else {
                    "सर्वर एरर: $serverMsg"
                }
            }
        } catch (e: Exception) {
            return@withContext if (languageMode == "EN") {
                "Network error. Please check your internet connection."
            } else {
                "इंटरनेट कनेक्शन में समस्या है, कृपया दोबारा पूछें।"
            }
        }

        return@withContext if (languageMode == "EN") {
            "I didn't get an answer. Please ask again."
        } else {
            "जवाब नहीं मिल पाया, कृपया दोबारा पूछें।"
        }
    }
}
