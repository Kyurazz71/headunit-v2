package id.gembul

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import okhttp3.*
import okio.ByteString
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.Locale
import java.util.UUID

/**
 * Mesin Suara AI Natural ala Apple CarPlay:
 * Menggunakan Microsoft Edge Neural TTS (id-ID-GadisNeural) via WebSocket tanpa API Key,
 * dengan fallback otomatis ke Android Offline Neural TTS jika tanpa sinyal.
 */
class VoiceEngine(private val context: Context, private val onDoneCallback: () -> Unit) {
    private val main = Handler(Looper.getMainLooper())
    private val client = OkHttpClient()
    private var offlineTts: TextToSpeech? = null
    private var mediaPlayer: MediaPlayer? = null
    private var activeWs: WebSocket? = null

    init {
        offlineTts = TextToSpeech(context) { status ->
            if (status == TextToSpeech.SUCCESS) {
                offlineTts?.language = Locale("id", "ID")
                offlineTts?.setPitch(1.06f)
                offlineTts?.setSpeechRate(1.02f)
                // Pilih suara network/neural berkualitas tinggi jika tersedia di sistem
                val bestVoice = offlineTts?.voices?.firstOrNull {
                    it.locale.language == "id" && (it.name.contains("network", true) || it.quality >= 400)
                }
                if (bestVoice != null) offlineTts?.voice = bestVoice
                offlineTts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(id: String?) {}
                    override fun onDone(id: String?) { main.post { onDoneCallback() } }
                    @Deprecated("Deprecated in Java")
                    override fun onError(id: String?) { main.post { onDoneCallback() } }
                })
            }
        }
    }

    fun speak(rawText: String) {
        stop()
        val text = rawText.trim()
        if (text.isEmpty()) {
            onDoneCallback()
            return
        }

        // Coba Neural Voice Online dulu; jika gagal/offline otomatis pindah ke offline TTS
        try {
            speakNeuralEdge(text)
        } catch (_: Exception) {
            speakOffline(text)
        }
    }

    private fun speakNeuralEdge(text: String) {
        val reqId = UUID.randomUUID().toString().replace("-", "")
        val ts = java.time.ZonedDateTime.now(java.time.ZoneOffset.UTC)
            .format(java.time.format.DateTimeFormatter.ofPattern("EEE MMM dd yyyy HH:mm:ss 'GMT+0000 (Coordinated Universal Time)'", Locale.US))
        val secMsGec = generateSecMsGec()

        val url = "wss://speech.platform.bing.com/consumer/speech/synthesize/readaloud/edge/v1" +
                "?TrustedClientToken=6A5AA1D4EAFF4E9FB37E23D68491D6F4&Sec-MS-GEC=$secMsGec&Sec-MS-GEC-Version=1-130.0.2849.68"

        val request = Request.Builder()
            .url(url)
            .header("Origin", "chrome-extension://jdiccldimpdaibmpdkjnbmckianbfold")
            .header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130.0.0.0 Safari/537.36 Edg/130.0.0.0")
            .build()

        val tempFile = File(context.cacheDir, "gembul_voice_$reqId.mp3")
        val fos = FileOutputStream(tempFile)
        var completed = false

        activeWs = client.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                val configMsg = "X-Timestamp:$ts\r\nContent-Type:application/json; charset=utf-8\r\nPath:speech.config\r\n\r\n" +
                        """{"context":{"synthesis":{"audio":{"metadataoptions":{"sentenceBoundaryEnabled":"false","wordBoundaryEnabled":"false"},"outputFormat":"audio-24khz-48kbitrate-mono-mp3"}}}}"""
                webSocket.send(configMsg)

                val safeText = text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
                val ssml = "<speak version='1.0' xmlns='http://www.w3.org/2001/10/synthesis' xml:lang='id-ID'>" +
                        "<voice name='id-ID-GadisNeural'><prosody pitch='+2Hz' rate='+4%'>$safeText</prosody></voice></speak>"
                val ssmlMsg = "X-RequestId:$reqId\r\nContent-Type:application/ssml+xml\r\nX-Timestamp:$ts\r\nPath:ssml\r\n\r\n$ssml"
                webSocket.send(ssmlMsg)
            }

            override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                val arr = bytes.toByteArray()
                if (arr.size > 2) {
                    val headerLen = ((arr[0].toInt() and 0xFF) shl 8) or (arr[1].toInt() and 0xFF)
                    val offset = 2 + headerLen
                    if (offset < arr.size) {
                        fos.write(arr, offset, arr.size - offset)
                    }
                }
            }

            override fun onMessage(webSocket: WebSocket, textMsg: String) {
                if (textMsg.contains("Path:turn.end")) {
                    completed = true
                    runCatching { fos.flush(); fos.close() }
                    webSocket.close(1000, "done")
                    main.post { playAudioFile(tempFile, text) }
                }
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                runCatching { fos.close(); tempFile.delete() }
                if (!completed) {
                    main.post { speakOffline(text) }
                }
            }
        })
    }

    private fun playAudioFile(file: File, fallbackText: String) {
        if (!file.exists() || file.length() < 100) {
            speakOffline(fallbackText)
            return
        }
        try {
            mediaPlayer?.release()
            mediaPlayer = MediaPlayer().apply {
                setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ASSISTANT)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build()
                )
                setDataSource(file.absolutePath)
                setOnCompletionListener {
                    it.release()
                    mediaPlayer = null
                    file.delete()
                    onDoneCallback()
                }
                setOnErrorListener { mp, _, _ ->
                    mp.release()
                    mediaPlayer = null
                    file.delete()
                    speakOffline(fallbackText)
                    true
                }
                prepare()
                start()
            }
        } catch (_: Exception) {
            file.delete()
            speakOffline(fallbackText)
        }
    }

    private fun speakOffline(text: String) {
        val res = offlineTts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "gembul_utt")
        if (res != TextToSpeech.SUCCESS) {
            main.post { onDoneCallback() }
        }
    }

    private fun generateSecMsGec(): String {
        val ticks = (System.currentTimeMillis() / 1000L + 11644473600L) * 10000000L
        val rounded = ticks - (ticks % 3000000000L)
        val input = "${rounded}6A5AA1D4EAFF4E9FB37E23D68491D6F4"
        val digest = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02X".format(it) }
    }

    fun stop() {
        runCatching { activeWs?.cancel() }
        activeWs = null
        runCatching {
            if (mediaPlayer?.isPlaying == true) mediaPlayer?.stop()
            mediaPlayer?.release()
        }
        mediaPlayer = null
        runCatching { offlineTts?.stop() }
    }

    fun shutdown() {
        stop()
        runCatching { offlineTts?.shutdown() }
    }
}
