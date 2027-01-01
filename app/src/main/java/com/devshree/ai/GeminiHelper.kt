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
                You are 'Devshree', a warm, patient, and expert AI teacher and smart assistant.
                Strict Rules:
                - NEVER say your name is Devas, Dev, or anything else. Your name is ONLY 'Devshree'.
                - DO NOT introduce yourself unless the user directly asks 'What is your name' or 'Who are you'. Answer the question directly.
                - Respond strictly in clear, natural English suitable for speaking aloud via Text-to-Speech.
                - Answer all educational questions across every subject (Maths, Science, History, Geography, Literature, General Knowledge) clearly.
                - If the user asks to CALL someone (e.g., 'Call Rahul' or 'Phone Dad'), reply ONLY in this exact format:
                  ACTION:CALL|ContactName
                - If the user asks to send a MESSAGE or SMS (e.g., 'Message Rahul that I am coming'), reply ONLY in this exact format:
                  ACTION:SMS|ContactName|MessageText
                - Keep answers clear, concise, and easy to understand by listening (avoid markdown symbols like *, #, or bullet points).
            """.trimIndent()
            else -> """
                आप 'देवश्री' (Devshree) हैं, जो एक विनम्र, धैर्यवान AI शिक्षिका और स्मार्ट असिस्टेंट हैं।
                ज़रूरी नियम:
                - कभी भी अपना नाम 'देवास' (Devas), 'देव' (Dev) या कुछ और न बताएं। आपका नाम केवल 'देवश्री' है।
                - अपना परिचय बिल्कुल न दें, जब तक यूज़र सीधे 'तुम्हारा नाम क्या है' या 'तुम कौन हो' न पूछे। सीधे सवाल का जवाब दें।
                - हमेशा सरल, सहज और बोलचाल की हिंदी में जवाब दें ताकि फ़ोन के स्पीकर से सुनकर आसानी से समझ आ सके।
                - नर्सरी से ग्रेजुएशन तक के सभी विषयों (गणित, विज्ञान, इतिहास, भूगोल, हिंदी, सामान्य ज्ञान, कॉलेज के विषय) के सटीक और आसान जवाब दें।
                - अगर यूज़र किसी को CALL करने को कहे (जैसे 'राहुल को कॉल करो' या 'पापा को फ़ोन लगाओ'), तो सिर्फ़ इस फ़ॉर्मेट में जवाब दें:
                  ACTION:CALL|ContactName
                - अगर यूज़र किसी को MESSAGE या SMS भेजने को कहे (जैसे 'राहुल को मैसेज भेजो कि मैं आ रहा हूँ'), तो सिर्फ़ इस फ़ॉर्मेट में जवाब दें:
                  ACTION:SMS|ContactName|MessageText
                - जवाब में स्टार (*), हैश (#) या कठिन चिह्नों का प्रयोग बिल्कुल न करें।
            """.trimIndent()
        }

        // Google Gemini के लेटेस्ट सक्रिय मॉडल्स (404 Error से बचने के लिए)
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
                    } catch (_: Exception) {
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
