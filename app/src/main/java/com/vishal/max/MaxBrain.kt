package com.vishal.max

import android.content.Context
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.util.Base64
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.TimeUnit

// ---------------------------------------------------------------
// Dimaag: awaaz -> Gemini (samajhna + tools) -> Cartesia (bolna)
// ---------------------------------------------------------------
class MaxBrain(private val context: Context, private val actions: MaxActions) {

    private val client = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .build()

    private val history = ArrayList<JSONObject>()
    private var lastError: String? = null

    // Service is function ko worker thread par bulati hai
    fun handleSpeech(pcm: ByteArray) {
        lastError = null
        try {
            MaxBus.status.value = "Soch rahi hun..."
            val reply = askGemini(pcm)
            if (reply.isNotBlank()) {
                speak(reply)
            }
        } catch (e: Exception) {
            lastError = "Network ya API error"
        } finally {
            MaxBus.level.value = 0f
            MaxBus.status.value = lastError ?: "Sun rahi hun..."
            MaxBus.busy.value = false
        }
    }

    // Call aane jaisi announcement ke liye
    fun announce(text: String) {
        MaxBus.busy.value = true
        lastError = null
        try {
            speak(text)
        } catch (e: Exception) {
            lastError = "Awaaz chalane mein error"
        } finally {
            MaxBus.level.value = 0f
            MaxBus.status.value = lastError ?: "Sun rahi hun..."
            MaxBus.busy.value = false
        }
    }

    // ---------------- Gemini ----------------
    private fun askGemini(pcm: ByteArray): String {
        val key = MaxPrefs.get(context, MaxPrefs.GEMINI_KEY, "")
        if (key.isBlank()) {
            lastError = "Settings mein Gemini key daliye"
            return ""
        }

        val wav = pcmToWav(pcm, 16000)
        val audioPart = JSONObject()
        audioPart.put(
            "inline_data",
            JSONObject()
                .put("mime_type", "audio/wav")
                .put("data", Base64.encodeToString(wav, Base64.NO_WRAP))
        )
        val userContent = JSONObject()
        userContent.put("role", "user")
        userContent.put("parts", JSONArray().put(audioPart))

        val contents = JSONArray()
        for (h in history) {
            contents.put(h)
        }
        contents.put(userContent)

        var finalText = ""
        for (round in 0 until 4) {
            val resp = callGemini(key, contents) ?: break
            val candidate = resp.optJSONArray("candidates")?.optJSONObject(0)
            val content = candidate?.optJSONObject("content") ?: break
            val parts = content.optJSONArray("parts") ?: break
            contents.put(content)

            val calls = ArrayList<JSONObject>()
            val text = StringBuilder()
            for (i in 0 until parts.length()) {
                val p = parts.getJSONObject(i)
                if (p.has("functionCall")) {
                    calls.add(p.getJSONObject("functionCall"))
                } else if (p.has("text") && !p.optBoolean("thought", false)) {
                    text.append(p.getString("text"))
                }
            }

            if (calls.isEmpty()) {
                finalText = text.toString().trim()
                break
            }

            val responseParts = JSONArray()
            for (c in calls) {
                val name = c.getString("name")
                MaxBus.status.value = "Kaam kar rahi hun..."
                val result = actions.execute(name, c.optJSONObject("args") ?: JSONObject())
                responseParts.put(
                    JSONObject().put(
                        "functionResponse",
                        JSONObject()
                            .put("name", name)
                            .put("response", JSONObject().put("result", result))
                    )
                )
            }
            contents.put(JSONObject().put("role", "user").put("parts", responseParts))
        }

        if (finalText.isNotBlank()) {
            history.add(userContent)
            history.add(
                JSONObject()
                    .put("role", "model")
                    .put("parts", JSONArray().put(JSONObject().put("text", finalText)))
            )
            while (history.size > 6) {
                history.removeAt(0)
            }
        }
        return finalText
    }

    private fun callGemini(key: String, contents: JSONArray): JSONObject? {
        val model = MaxPrefs.get(context, MaxPrefs.GEMINI_MODEL, MaxPrefs.DEFAULT_GEMINI_MODEL)
        val body = JSONObject()
        body.put(
            "systemInstruction",
            JSONObject().put("parts", JSONArray().put(JSONObject().put("text", systemPrompt())))
        )
        body.put("contents", contents)
        body.put("tools", tools())

        val request = Request.Builder()
            .url("https://generativelanguage.googleapis.com/v1beta/models/" + model + ":generateContent")
            .addHeader("x-goog-api-key", key)
            .post(body.toString().toRequestBody("application/json".toMediaType()))
            .build()

        client.newCall(request).execute().use { resp ->
            val text = resp.body?.string() ?: ""
            if (!resp.isSuccessful) {
                lastError = "Gemini error " + resp.code
                return null
            }
            return JSONObject(text)
        }
    }

    private fun systemPrompt(): String {
        val name = MaxPrefs.get(context, MaxPrefs.USER_NAME, "Boss")
        val memory = MaxPrefs.get(context, MaxPrefs.MEMORY, "").trim()
        var p = "Tum Max ho, ek voice assistant jo user ke Android phone par chalti hai. " +
            "User ka naam " + name + " hai, use Boss ya naam se bulao. " +
            "Hamesha Hindi mein, Devanagari lipi mein, bahut chhota jawab do (ek ya do vaakya), " +
            "kyunki jawab bolkar sunaya jayega. Emoji, markdown, list ya symbols mat likho. " +
            "Phone chalane ke kaam ke liye tools use karo, aur tool chalane ke baad ek chhota pushti wala jawab do. " +
            "Agar audio mein saaf baat nahi hai, sirf shor hai ya kuch bola hi nahi gaya, to bilkul khaali jawab do. "
        if (memory.isNotEmpty()) {
            p = p + "User ke baare mein yaad rakhi baatein:\n" + memory
        }
        return p
    }

    // ---------------- tools ----------------
    private fun prop(type: String, description: String): JSONObject {
        return JSONObject().put("type", type).put("description", description)
    }

    private fun props(vararg items: Pair<String, JSONObject>): JSONObject {
        val o = JSONObject()
        for (item in items) {
            o.put(item.first, item.second)
        }
        return o
    }

    private fun req(vararg names: String): JSONArray {
        val a = JSONArray()
        for (n in names) {
            a.put(n)
        }
        return a
    }

    private fun decl(name: String, description: String, properties: JSONObject, required: JSONArray): JSONObject {
        val d = JSONObject().put("name", name).put("description", description)
        if (properties.length() > 0) {
            val schema = JSONObject().put("type", "OBJECT").put("properties", properties)
            if (required.length() > 0) {
                schema.put("required", required)
            }
            d.put("parameters", schema)
        }
        return d
    }

    private fun tools(): JSONArray {
        val d = JSONArray()
        d.put(decl("open_app", "Phone mein koi app kholo", props("app_name" to prop("STRING", "App ka naam")), req("app_name")))
        d.put(decl("play_youtube", "YouTube par kuch search karke kholo", props("query" to prop("STRING", "Kya search karna hai")), req("query")))
        d.put(
            decl(
                "send_whatsapp", "WhatsApp par message bhejo",
                props("contact" to prop("STRING", "Contact ka naam ya number"), "message" to prop("STRING", "Message ka text")),
                req("contact", "message")
            )
        )
        d.put(decl("call_contact", "Kisi ko phone call lagao", props("contact" to prop("STRING", "Contact ka naam ya number")), req("contact")))
        d.put(decl("answer_call", "Aane wala call utha lo", props(), req()))
        d.put(decl("end_or_reject_call", "Call kaat do ya reject karo", props(), req()))
        d.put(decl("set_volume", "Media volume set karo", props("percent" to prop("INTEGER", "0 se 100")), req("percent")))
        d.put(decl("set_brightness", "Screen brightness set karo", props("percent" to prop("INTEGER", "1 se 100")), req("percent")))
        d.put(decl("flashlight", "Torch chalu ya band karo", props("on" to prop("BOOLEAN", "true chalu, false band")), req("on")))
        d.put(decl("read_screen", "Abhi screen par jo likha hai wo padho", props(), req()))
        d.put(
            decl(
                "screen_action", "Screen par kuch karo: tap, type, scroll, back ya home",
                props(
                    "action" to prop("STRING", "click, type, scroll_down, scroll_up, back ya home"),
                    "text" to prop("STRING", "click ke liye button ka text, type ke liye likhne wala text")
                ),
                req("action")
            )
        )
        d.put(decl("read_notifications", "Haal ki notifications padho", props(), req()))
        d.put(decl("music_control", "Music play, pause, next ya previous", props("action" to prop("STRING", "play, pause, next ya previous")), req("action")))
        d.put(decl("remember_note", "User ke baare mein koi baat hamesha ke liye yaad rakho", props("note" to prop("STRING", "Yaad rakhne wali baat")), req("note")))
        return JSONArray().put(JSONObject().put("functionDeclarations", d))
    }

    // ---------------- Cartesia ----------------
    private fun speak(text: String) {
        val key = MaxPrefs.get(context, MaxPrefs.CARTESIA_KEY, "")
        val voice = MaxPrefs.get(context, MaxPrefs.CARTESIA_VOICE, "")
        if (key.isBlank() || voice.isBlank()) {
            lastError = "Settings mein Cartesia key aur voice ID daliye"
            return
        }
        val clean = text.replace("*", "").replace("#", "").trim()
        if (clean.isEmpty()) {
            return
        }

        val body = JSONObject()
        body.put("model_id", MaxPrefs.get(context, MaxPrefs.CARTESIA_MODEL, MaxPrefs.DEFAULT_CARTESIA_MODEL))
        body.put("transcript", clean)
        body.put("voice", JSONObject().put("mode", "id").put("id", voice))
        body.put("language", "hi")
        body.put(
            "output_format",
            JSONObject()
                .put("container", "raw")
                .put("encoding", "pcm_s16le")
                .put("sample_rate", 24000)
        )

        val request = Request.Builder()
            .url("https://api.cartesia.ai/tts/bytes")
            .addHeader("Authorization", "Bearer " + key)
            .addHeader("X-API-Key", key)
            .addHeader("Cartesia-Version", MaxPrefs.get(context, MaxPrefs.CARTESIA_VERSION, MaxPrefs.DEFAULT_CARTESIA_VERSION))
            .post(body.toString().toRequestBody("application/json".toMediaType()))
            .build()

        MaxBus.status.value = "Bol rahi hun..."
        client.newCall(request).execute().use { resp ->
            if (!resp.isSuccessful) {
                lastError = "Cartesia error " + resp.code
                return
            }
            val stream = resp.body?.byteStream() ?: return
            playPcm(stream)
        }
    }

    // 24kHz mono PCM chalata hai aur awaaz ke hisaab se MaxBus.level badalta hai
    private fun playPcm(stream: InputStream) {
        val rate = 24000
        val minBuf = AudioTrack.getMinBufferSize(rate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val track = AudioTrack(
            AudioManager.STREAM_MUSIC,
            rate,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
            minBuf * 2,
            AudioTrack.MODE_STREAM
        )
        track.play()

        val buf = ByteArray(4096)
        var carry = 0
        var framesWritten = 0L
        while (true) {
            val n = stream.read(buf, carry, buf.size - carry)
            if (n < 0) {
                break
            }
            val total = carry + n
            val usable = total - (total % 2)
            if (usable > 0) {
                track.write(buf, 0, usable)
                framesWritten += usable / 2
                var sum = 0.0
                var i = 0
                while (i < usable) {
                    val s = ((buf[i].toInt() and 0xFF) or (buf[i + 1].toInt() shl 8)).toShort().toDouble()
                    sum += s * s
                    i += 2
                }
                val rms = Math.sqrt(sum / (usable / 2))
                MaxBus.level.value = (rms / 8000.0).coerceIn(0.0, 1.0).toFloat()
            }
            if (total % 2 == 1) {
                buf[0] = buf[total - 1]
                carry = 1
            } else {
                carry = 0
            }
        }

        track.stop()
        var waited = 0
        while (track.playbackHeadPosition < framesWritten && waited < 6000) {
            Thread.sleep(50)
            waited += 50
        }
        track.release()
    }

    // ---------------- WAV ----------------
    private fun pcmToWav(pcm: ByteArray, sampleRate: Int): ByteArray {
        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
        header.put("RIFF".toByteArray())
        header.putInt(pcm.size + 36)
        header.put("WAVE".toByteArray())
        header.put("fmt ".toByteArray())
        header.putInt(16)
        header.putShort(1.toShort())
        header.putShort(1.toShort())
        header.putInt(sampleRate)
        header.putInt(sampleRate * 2)
        header.putShort(2.toShort())
        header.putShort(16.toShort())
        header.put("data".toByteArray())
        header.putInt(pcm.size)
        val out = ByteArrayOutputStream()
        out.write(header.array())
        out.write(pcm)
        return out.toByteArray()
    }
}
