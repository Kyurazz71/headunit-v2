package id.gembul

import android.Manifest.permission.RECORD_AUDIO
import android.app.AlertDialog
import android.app.SearchManager
import android.content.ComponentName
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.hardware.camera2.CameraCharacteristics
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.ToneGenerator
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.MediaStore
import android.provider.Settings
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.view.KeyEvent
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.camera.camera2.interop.Camera2CameraInfo
import androidx.camera.core.CameraSelector
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import java.net.URL
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

data class AppShortcut(val pkg: String, val label: String, val icon: Bitmap?)

enum class LeftDisplayMode(val label: String, val modeTitle: String) {
    NAV("Navigasi", "NAVIGASI & SPEED"),
    LYRICS("Lirik / Karaoke", "LIRIK & KARAOKE"),
    TRIP("Trip", "TRIP COMPUTER"),
    CAMERA("Kamera USB", "KAMERA USB")
}

class MainActivity : ComponentActivity() {
    private val main = Handler(Looper.getMainLooper())
    private val prefs by lazy { getSharedPreferences("gembul", MODE_PRIVATE) }
    private val slots = linkedMapOf(
        "maps" to "com.google.android.apps.maps",
        "youtube" to "com.google.android.youtube",
        "spotify" to "com.spotify.music"
    )

    private lateinit var voiceEngine: VoiceEngine
    private var ear: SpeechRecognizer? = null
    private var visible = false
    private var gpsStarted = false
    private val listenLater = Runnable { listen() }

    // Core UI States
    private var timeText by mutableStateOf("00:00")
    private var dateText by mutableStateOf("")
    private var weatherText by mutableStateOf("29°C • Cerah")
    private var statusText by mutableStateOf("Bilang: "Halo Gembul"")
    private var speedKmh by mutableIntStateOf(0)
    private var isPlaying by mutableStateOf(false)
    private var songTitle by mutableStateOf("Tidak ada media aktif")
    private var songArtist by mutableStateOf("Putar musik atau YouTube")
    private var albumArt by mutableStateOf<Bitmap?>(null)
    private var songPositionMs by mutableLongStateOf(0L)
    private var songDurationMs by mutableLongStateOf(0L)

    // Lyrics States
    private var lyricsResult by mutableStateOf(LyricsResult())
    private var lastFetchedSongKey = ""

    // Navigation HUD State
    private var navCue by mutableStateOf(NavCue())

    // Trip Computer States
    private var tripDistanceKm by mutableDoubleStateOf(0.0)
    private var maxSpeedKmh by mutableIntStateOf(0)
    private var tripStartTimeMs by mutableLongStateOf(System.currentTimeMillis())
    private var lastLocation: Location? = null

    // Voice & Modes
    private var isListening by mutableStateOf(false)
    private var isSpeaking by mutableStateOf(false)
    private var isAwake by mutableStateOf(false)
    private var standbyEnabled by mutableStateOf(true)
    private var leftMode by mutableStateOf(LeftDisplayMode.NAV)
    private var clockStyle by mutableIntStateOf(0)
    private var appShortcuts by mutableStateOf<List<AppShortcut>>(emptyList())

    // Feature Toggles (All configurable in Settings)
    private var showPitStopBar by mutableStateOf(true)
    private var showWeatherWidget by mutableStateOf(true)
    private var showLyricsFeature by mutableStateOf(true)
    private var speedLimitEnabled by mutableStateOf(true)
    private var speedLimitKmh by mutableIntStateOf(80)
    private var autoBrightnessEnabled by mutableStateOf(true)
    private var fatigueReminderEnabled by mutableStateOf(true)
    private var voiceAlertEnabled by mutableStateOf(true)
    private var autoLaunchEnabled by mutableStateOf(true)

    // Alert cooldowns
    private var lastSpeedAlertMs = 0L
    private var lastFatigueAlertHour = 0
    private var lastWeatherFetchMs = 0L

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        loadSettings()
        if (intent?.getBooleanExtra("from_power", false) == true) {
            runCatching {
                val am = getSystemService(AudioManager::class.java)
                val maxVol = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
                am.setStreamVolume(AudioManager.STREAM_MUSIC, (maxVol * 0.7f).toInt(), 0)
            }
        }

        voiceEngine = VoiceEngine(this) {
            isSpeaking = false
            // Only resume auto-listen if media is NOT playing
            if (!isPlaying) listen()
        }

        refreshShortcuts()

        setContent {
            CarPlayDashboard(
                timeText = timeText,
                dateText = dateText,
                weatherText = weatherText,
                showWeather = showWeatherWidget,
                statusText = statusText,
                speedKmh = speedKmh,
                speedLimitEnabled = speedLimitEnabled,
                speedLimitKmh = speedLimitKmh,
                isPlaying = isPlaying,
                songTitle = songTitle,
                songArtist = songArtist,
                albumArt = albumArt,
                songPositionMs = songPositionMs,
                songDurationMs = songDurationMs,
                lyricsResult = lyricsResult,
                showLyricsFeature = showLyricsFeature,
                navCue = navCue,
                tripDistanceKm = tripDistanceKm,
                maxSpeedKmh = maxSpeedKmh,
                tripStartTimeMs = tripStartTimeMs,
                leftMode = leftMode,
                onSelectLeftMode = {
                    leftMode = it
                    prefs.edit().putString("left_mode", it.name).apply()
                },
                onResetTrip = {
                    tripDistanceKm = 0.0
                    maxSpeedKmh = 0
                    tripStartTimeMs = System.currentTimeMillis()
                    lastLocation = null
                    Toast.makeText(this, "Data Trip direset", Toast.LENGTH_SHORT).show()
                },
                isListening = isListening,
                isSpeaking = isSpeaking,
                isAwake = isAwake,
                clockStyle = clockStyle,
                shortcuts = appShortcuts,
                showPitStopBar = showPitStopBar,
                onCycleClock = {
                    clockStyle = (clockStyle + 1) % 3
                    prefs.edit().putInt("style", clockStyle).apply()
                },
                onTalkClick = {
                    standbyEnabled = true
                    isAwake = true
                    say("Iya Bos? Gembul siap bantu.")
                },
                onPitStopClick = { query ->
                    view("geo:0,0?q=" + Uri.encode(query), "maps")
                },
                onOpenSlot = { open(it) },
                onLaunchPkg = { launchPkg(it) },
                onAddApp = {
                    allApps { newPkg ->
                        val extra = prefs.getStringSet("extra", emptySet()) ?: emptySet()
                        prefs.edit().putStringSet("extra", extra + newPkg).apply()
                        refreshShortcuts()
                    }
                },
                onOpenAllApps = { allApps { launchPkg(it) } },
                onOpenSettings = { showSettingsDialog() },
                onMediaPrev = { mediaKey(KeyEvent.KEYCODE_MEDIA_PREVIOUS) },
                onMediaPlayPause = { mediaKey(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE) },
                onMediaNext = { mediaKey(KeyEvent.KEYCODE_MEDIA_NEXT) }
            )
        }

        requestPermissions(
            arrayOf(
                RECORD_AUDIO,
                "android.permission.CAMERA",
                "android.permission.ACCESS_FINE_LOCATION",
                "android.permission.ACCESS_COARSE_LOCATION"
            ), 1
        )

        main.postDelayed({
            say(listOf(
                "Halo Bos! Sabuk pengaman dulu, baru kita jalan.",
                "Gembul siap menemani perjalanan, Bos."
            ).random())
        }, 700)

        tickRunnable.run()
    }

    private fun loadSettings() {
        clockStyle = prefs.getInt("style", 0)
        showPitStopBar = prefs.getBoolean("show_pitstop", true)
        showWeatherWidget = prefs.getBoolean("show_weather", true)
        showLyricsFeature = prefs.getBoolean("show_lyrics", true)
        speedLimitEnabled = prefs.getBoolean("speed_limit_on", true)
        speedLimitKmh = prefs.getInt("speed_limit_val", 80)
        autoBrightnessEnabled = prefs.getBoolean("auto_bright", true)
        fatigueReminderEnabled = prefs.getBoolean("fatigue_on", true)
        voiceAlertEnabled = prefs.getBoolean("voice_alert", true)
        autoLaunchEnabled = prefs.getBoolean("auto_launch", true)
        val savedMode = prefs.getString("left_mode", LeftDisplayMode.NAV.name) ?: LeftDisplayMode.NAV.name
        leftMode = runCatching { LeftDisplayMode.valueOf(savedMode) }.getOrDefault(LeftDisplayMode.NAV)
    }

    private val tickRunnable: Runnable = object : Runnable {
        override fun run() {
            val now = Date()
            timeText = SimpleDateFormat("HH:mm", Locale.getDefault()).format(now)
            dateText = SimpleDateFormat("EEEE, d MMMM", Locale("id", "ID")).format(now)

            // Sync Navigation HUD state
            navCue = NavStateHolder.currentNav

            // Auto-Brightness day/night adjustment
            if (autoBrightnessEnabled) {
                val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
                val targetBrightness = if (hour in 6..17) 0.85f else 0.30f
                val lp = window.attributes
                if (kotlin.math.abs(lp.screenBrightness - targetBrightness) > 0.05f) {
                    lp.screenBrightness = targetBrightness
                    window.attributes = lp
                }
            }

            // Fatigue 2-hour driving reminder
            if (fatigueReminderEnabled) {
                val elapsedHours = ((System.currentTimeMillis() - tripStartTimeMs) / 3_600_000L).toInt()
                if (elapsedHours >= 2 && elapsedHours % 2 == 0 && elapsedHours != lastFatigueAlertHour) {
                    lastFatigueAlertHour = elapsedHours
                    playChime()
                    if (voiceAlertEnabled && !isSpeaking) {
                        say("Bos, sudah $elapsedHours jam menyetir. Kalau lelah, istirahat sebentar di rest area ya.")
                    } else {
                        statusText = "Sudah $elapsedHours jam berkendara — waktunya istirahat"
                    }
                }
            }

            // MediaSession Metadata & Accurate Position Tracking
            var currentlyPlaying = false
            runCatching {
                val controller = getSystemService(MediaSessionManager::class.java)
                    .getActiveSessions(ComponentName(this@MainActivity, Media::class.java))
                    .firstOrNull()
                val m = controller?.metadata
                val pb = controller?.playbackState
                currentlyPlaying = pb?.state == PlaybackState.STATE_PLAYING

                if (m != null) {
                    val t = m.getString(MediaMetadata.METADATA_KEY_TITLE)
                    val a = m.getString(MediaMetadata.METADATA_KEY_ARTIST)
                    if (!t.isNullOrBlank()) songTitle = t
                    if (!a.isNullOrBlank()) songArtist = a
                    val dur = m.getLong(MediaMetadata.METADATA_KEY_DURATION)
                    if (dur > 0) songDurationMs = dur
                    val bmp = m.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)
                        ?: m.getBitmap(MediaMetadata.METADATA_KEY_ART)
                    if (bmp != null) albumArt = bmp

                    // Trigger lyrics fetch when song changes
                    val songKey = "$songTitle|$songArtist"
                    if (showLyricsFeature && songKey != lastFetchedSongKey && songTitle != "Tidak ada media aktif") {
                        lastFetchedSongKey = songKey
                        lyricsResult = LyricsResult(statusMessage = "Mencari lirik "$songTitle"...")
                        Thread {
                            val fetched = LyricsFetcher.fetchLyrics(songTitle, songArtist)
                            main.post { lyricsResult = fetched }
                        }.start()
                    }
                }

                if (pb != null) {
                    var pos = pb.position
                    if (pb.state == PlaybackState.STATE_PLAYING && pb.lastPositionUpdateTime > 0) {
                        val delta = SystemClock.elapsedRealtime() - pb.lastPositionUpdateTime
                        pos += (delta * pb.playbackSpeed).toLong()
                    }
                    songPositionMs = pos.coerceAtLeast(0L)
                }
            }

            // STRICT ANTI-YOUTUBE PAUSE RULE:
            // Stop continuous mic listening while media is playing so audio focus is never ducked/paused
            if (currentlyPlaying != isPlaying) {
                isPlaying = currentlyPlaying
                if (isPlaying && !isAwake) {
                    isListening = false
                    ear?.cancel()
                    statusText = "Tap Mic atau jeda lagu untuk perintah suara"
                } else if (!isPlaying && standbyEnabled) {
                    statusText = "Bilang: "Halo Gembul""
                    listen()
                }
            }

            main.postDelayed(this, 600)
        }
    }

    private fun refreshShortcuts() {
        val extra = prefs.getStringSet("extra", emptySet()) ?: emptySet()
        val pkgs = (slots.keys.map { pkg(it) } + extra).distinct()
        appShortcuts = pkgs.mapNotNull { p ->
            runCatching {
                val info = packageManager.getApplicationInfo(p, 0)
                val drawable = packageManager.getApplicationIcon(info)
                val bmp = Bitmap.createBitmap(
                    drawable.intrinsicWidth.coerceAtLeast(64),
                    drawable.intrinsicHeight.coerceAtLeast(64),
                    Bitmap.Config.ARGB_8888
                )
                val canvas = Canvas(bmp)
                drawable.setBounds(0, 0, canvas.width, canvas.height)
                drawable.draw(canvas)
                AppShortcut(p, packageManager.getApplicationLabel(info).toString(), bmp)
            }.getOrNull()
        }
    }

    private fun startGps() {
        if (gpsStarted || checkSelfPermission("android.permission.ACCESS_FINE_LOCATION") != 0) return
        val lm = getSystemService(LocationManager::class.java)
        if (LocationManager.GPS_PROVIDER !in lm.allProviders) return
        lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000L, 0f, LocationListener { loc ->
            val currentSpeed = (loc.speed * 3.6f).roundToInt()
            speedKmh = currentSpeed
            if (currentSpeed > maxSpeedKmh) maxSpeedKmh = currentSpeed

            lastLocation?.let { prev ->
                val distMeters = prev.distanceTo(loc)
                if (distMeters in 1.5f..500f) {
                    tripDistanceKm += distMeters / 1000.0
                }
            }
            lastLocation = loc

            // Speed Limit Alert
            if (speedLimitEnabled && currentSpeed > speedLimitKmh) {
                val now = System.currentTimeMillis()
                if (now - lastSpeedAlertMs > 20_000L) {
                    lastSpeedAlertMs = now
                    playChime()
                    if (voiceAlertEnabled && !isSpeaking && !isPlaying) {
                        say("Hati-hati Bos, kecepatan melewati batas $speedLimitKmh kilometer per jam.")
                    }
                }
            }

            // Weather fetch every 30 minutes
            if (showWeatherWidget && System.currentTimeMillis() - lastWeatherFetchMs > 1_800_000L) {
                lastWeatherFetchMs = System.currentTimeMillis()
                Thread {
                    val w = WeatherFetcher.fetchWeather(loc.latitude, loc.longitude)
                    if (w != null) main.post { weatherText = w }
                }.start()
            }
        })
        gpsStarted = true
    }

    private fun playChime() {
        runCatching {
            val tg = ToneGenerator(AudioManager.STREAM_NOTIFICATION, 80)
            tg.startTone(ToneGenerator.TONE_PROP_BEEP, 180)
        }
    }

    override fun onStart() {
        super.onStart()
        visible = true
        startGps()
        if (!isPlaying) listen()
    }

    override fun onStop() {
        visible = false
        isAwake = false
        isListening = false
        ear?.cancel()
        super.onStop()
    }

    override fun onDestroy() {
        main.removeCallbacks(listenLater)
        main.removeCallbacks(tickRunnable)
        ear?.destroy()
        voiceEngine.shutdown()
        super.onDestroy()
    }

    override fun onRequestPermissionsResult(c: Int, p: Array<String>, r: IntArray) {
        super.onRequestPermissionsResult(c, p, r)
        if (!isPlaying) listen()
        startGps()
    }

    private fun say(text: String) {
        statusText = text
        isSpeaking = true
        isListening = false
        ear?.cancel()
        voiceEngine.speak(text)
    }

    private fun listen() {
        main.removeCallbacks(listenLater)
        if (!visible || !standbyEnabled || isSpeaking || checkSelfPermission(RECORD_AUDIO) != 0) return
        // Do not auto-listen during active media playback unless user manually tapped the mic orb (isAwake)
        if (isPlaying && !isAwake) return
        if (!SpeechRecognizer.isRecognitionAvailable(this)) return

        if (ear == null) {
            ear = SpeechRecognizer.createSpeechRecognizer(this).apply {
                setRecognitionListener(object : RecognitionListener {
                    override fun onResults(r: Bundle) {
                        isListening = false
                        r.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.let {
                            heard(it.lowercase())
                        }
                        retry()
                    }
                    override fun onError(e: Int) {
                        isListening = false
                        if (isAwake) isAwake = false
                        retry()
                    }
                    override fun onReadyForSpeech(p: Bundle?) { isListening = true }
                    override fun onBeginningOfSpeech() { isListening = true }
                    override fun onRmsChanged(v: Float) {}
                    override fun onBufferReceived(b: ByteArray?) {}
                    override fun onEndOfSpeech() { isListening = false }
                    override fun onPartialResults(p: Bundle?) {}
                    override fun onEvent(t: Int, p: Bundle?) {}
                })
            }
        }
        runCatching {
            ear?.startListening(
                Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                    .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    .putExtra(RecognizerIntent.EXTRA_LANGUAGE, "id-ID")
            )
        }
    }

    private fun retry() {
        main.removeCallbacks(listenLater)
        if (!isPlaying || isAwake) {
            main.postDelayed(listenLater, 850)
        }
    }

    private fun heard(text: String) {
        var cmd = text.trim()
        if (!isAwake) {
            // STRICT WAKE WORD: Must start with or contain "halo gembul" — otherwise zero reaction
            val wake = Regex("\b(halo|hallo|hai)\s+(gembul|gembel|kembul)\b").find(cmd) ?: return
            cmd = cmd.substring(wake.range.last + 1).trim()
            if (cmd.isEmpty()) {
                isAwake = true
                say(listOf("Iya Bos? Gembul dengerin.", "Hadir Bos! Mau ke mana?").random())
                return
            }
        }
        isAwake = false
        command(cmd)
    }

    private fun command(c: String) {
        fun after(vararg words: String) = words.firstOrNull { it in c }?.let { c.substringAfter(it).trim() }?.takeIf { it.isNotEmpty() }
        val place = after("arahkan aku ke ", "arahkan ke ", "antar aku ke ", "antar ke ", "aku mau ke ", "navigasi ke ")
        val find = after("carikan ", "cari ")
        val song = after("putarkan musik ", "putarkan lagu ", "putar musik ", "putar lagu ", "putar ")

        when {
            "lirik" in c || "karaoke" in c -> {
                leftMode = LeftDisplayMode.LYRICS
                say("Membuka tampilan lirik lagu, Bos.")
            }
            "kamera" in c -> {
                leftMode = LeftDisplayMode.CAMERA
                say("Menampilkan kamera USB, Bos.")
            }
            "trip" in c -> {
                leftMode = LeftDisplayMode.TRIP
                say("Menampilkan data trip perjalanan.")
            }
            "lagu berikut" in c || "next" in c || "ganti lagu" in c -> {
                mediaKey(KeyEvent.KEYCODE_MEDIA_NEXT)
                say("Oke, ganti lagu berikutnya.")
            }
            "lagu sebelum" in c -> {
                mediaKey(KeyEvent.KEYCODE_MEDIA_PREVIOUS)
                say("Mundur ke lagu sebelumnya, Bos.")
            }
            "jeda" in c || "pause" in c || "stop" in c || "berhenti" in c -> {
                mediaKey(KeyEvent.KEYCODE_MEDIA_PAUSE)
                say("Musik dijeda dulu.")
            }
            "lanjutkan" in c || "play" in c -> {
                mediaKey(KeyEvent.KEYCODE_MEDIA_PLAY)
                say("Melanjutkan musik, Bos.")
            }
            place != null -> {
                view("google.navigation:q=" + Uri.encode(place), "maps")
                say("Siap, mengarahkan ke $place.")
            }
            find != null -> {
                view("geo:0,0?q=" + Uri.encode(find), "maps")
                say("Mencari lokasi $find di peta.")
            }
            song != null -> {
                val key = if ("spotify" in c) "spotify" else "youtube"
                val q = song.replace(Regex("\b(di|buka|youtube|spotify|musik|lagu|dong)\b"), " ").trim()
                when {
                    q.isEmpty() -> { open(key); say("Membuka $key, Bos.") }
                    key == "spotify" -> {
                        launch(Intent(MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH).setPackage(pkg(key)).putExtra(SearchManager.QUERY, q))
                        say("Memutar $q di Spotify.")
                    }
                    else -> {
                        playYoutube(q)
                        say("Memutarkan $q di YouTube.")
                    }
                }
            }
            slots.keys.any { it in c } -> {
                val appKey = slots.keys.first { it in c }
                open(appKey)
                say("Membuka $appKey, Bos.")
            }
            else -> say("Maaf Bos, bisa diulangi perintahnya?")
        }
    }

    private fun pkg(key: String) = prefs.getString(key, slots[key])!!
    private fun appIntent(key: String) = packageManager.getLaunchIntentForPackage(pkg(key))
    private fun view(uri: String, key: String) = launch(Intent(Intent.ACTION_VIEW, Uri.parse(uri)).setPackage(pkg(key)))
    private fun open(key: String) { appIntent(key)?.let { launch(it) } ?: pick(key) }

    private fun launch(i: Intent) {
        try {
            startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (_: Exception) {
            Toast.makeText(this, "Aplikasi tidak bisa dibuka", Toast.LENGTH_SHORT).show()
        }
    }

    private fun playYoutube(q: String) {
        Thread {
            val id = runCatching {
                val con = URL("https://www.youtube.com/results?search_query=" + URLEncoder.encode(q, "UTF-8")).openConnection()
                con.setRequestProperty("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64)")
                con.connectTimeout = 8000
                con.readTimeout = 8000
                val pattern = Regex(""videoId":"([\w-]{11})"")
                pattern.find(con.getInputStream().bufferedReader().readText())?.groupValues?.get(1)
            }.getOrNull()
            main.post {
                if (id != null) view("https://www.youtube.com/watch?v=$id", "youtube")
                else open("youtube")
            }
        }.start()
    }

    private fun launchPkg(p: String) {
        packageManager.getLaunchIntentForPackage(p)?.let { launch(it) }
    }

    private fun showSettingsDialog() {
        fun flag(on: Boolean) = if (on) "[AKTIF]" else "[MATI]"
        val items = arrayOf(
            "Bar Quick Pit-Stop (SPBU, Masjid, dll): ${flag(showPitStopBar)}",
            "Widget Cuaca & Suhu: ${flag(showWeatherWidget)}",
            "Fitur Lirik / Karaoke Otomatis: ${flag(showLyricsFeature)}",
            "Speed Limit Alert (Batas: $speedLimitKmh km/jam): ${flag(speedLimitEnabled)}",
            "Ubah Batas Kecepatan (60 / 80 / 100 / 120)",
            "Auto-Brightness Siang/Malam: ${flag(autoBrightnessEnabled)}",
            "Pengingat Istirahat 2 Jam: ${flag(fatigueReminderEnabled)}",
            "Suara Peringatan Gembul: ${flag(voiceAlertEnabled)}",
            "Auto-Launch Saat Charger/ACC Nyala: ${flag(autoLaunchEnabled)}",
            "Gembul Siaga Suara: ${flag(standbyEnabled)}",
            "Pilih Aplikasi Peta (Maps)",
            "Pilih Aplikasi Video (YouTube)",
            "Pilih Aplikasi Musik (Spotify)",
            "Izin Notifikasi (Untuk Lirik, Lagu & Panah Maps)"
        )
        AlertDialog.Builder(this)
            .setTitle("Pengaturan & Sakelar Fitur")
            .setItems(items) { _, which ->
                when (which) {
                    0 -> { showPitStopBar = !showPitStopBar; prefs.edit().putBoolean("show_pitstop", showPitStopBar).apply() }
                    1 -> { showWeatherWidget = !showWeatherWidget; prefs.edit().putBoolean("show_weather", showWeatherWidget).apply() }
                    2 -> { showLyricsFeature = !showLyricsFeature; prefs.edit().putBoolean("show_lyrics", showLyricsFeature).apply() }
                    3 -> { speedLimitEnabled = !speedLimitEnabled; prefs.edit().putBoolean("speed_limit_on", speedLimitEnabled).apply() }
                    4 -> {
                        val speeds = arrayOf("60 km/jam", "80 km/jam", "100 km/jam", "120 km/jam")
                        val vals = intArrayOf(60, 80, 100, 120)
                        AlertDialog.Builder(this)
                            .setTitle("Pilih Batas Kecepatan")
                            .setItems(speeds) { _, idx ->
                                speedLimitKmh = vals[idx]
                                prefs.edit().putInt("speed_limit_val", speedLimitKmh).apply()
                            }.show()
                    }
                    5 -> { autoBrightnessEnabled = !autoBrightnessEnabled; prefs.edit().putBoolean("auto_bright", autoBrightnessEnabled).apply() }
                    6 -> { fatigueReminderEnabled = !fatigueReminderEnabled; prefs.edit().putBoolean("fatigue_on", fatigueReminderEnabled).apply() }
                    7 -> { voiceAlertEnabled = !voiceAlertEnabled; prefs.edit().putBoolean("voice_alert", voiceAlertEnabled).apply() }
                    8 -> { autoLaunchEnabled = !autoLaunchEnabled; prefs.edit().putBoolean("auto_launch", autoLaunchEnabled).apply() }
                    9 -> {
                        standbyEnabled = !standbyEnabled
                        ear?.cancel()
                        statusText = if (standbyEnabled) "Bilang: "Halo Gembul"" else "Gembul tidur"
                        if (standbyEnabled && !isPlaying) listen()
                    }
                    10 -> pick("maps")
                    11 -> pick("youtube")
                    12 -> pick("spotify")
                    13 -> startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
                }
            }.show()
    }

    private fun allApps(done: (String) -> Unit) {
        val q = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val list = packageManager.queryIntentActivities(q, 0)
            .map { it.loadLabel(packageManager).toString() to it.activityInfo.packageName }
            .sortedBy { it.first.lowercase() }
        AlertDialog.Builder(this)
            .setTitle("Pilih Aplikasi")
            .setItems(list.map { it.first }.toTypedArray()) { _, n -> done(list[n].second) }
            .show()
    }

    private fun pick(key: String) = allApps {
        prefs.edit().putString(key, it).apply()
        refreshShortcuts()
    }
}

// ============================================================================
// UI JETPACK COMPOSE — 100% MATCHING MOCKUP DESIGN
// ============================================================================

@Composable
fun CarPlayDashboard(
    timeText: String,
    dateText: String,
    weatherText: String,
    showWeather: Boolean,
    statusText: String,
    speedKmh: Int,
    speedLimitEnabled: Boolean,
    speedLimitKmh: Int,
    isPlaying: Boolean,
    songTitle: String,
    songArtist: String,
    albumArt: Bitmap?,
    songPositionMs: Long,
    songDurationMs: Long,
    lyricsResult: LyricsResult,
    showLyricsFeature: Boolean,
    navCue: NavCue,
    tripDistanceKm: Double,
    maxSpeedKmh: Int,
    tripStartTimeMs: Long,
    leftMode: LeftDisplayMode,
    onSelectLeftMode: (LeftDisplayMode) -> Unit,
    onResetTrip: () -> Unit,
    isListening: Boolean,
    isSpeaking: Boolean,
    isAwake: Boolean,
    clockStyle: Int,
    shortcuts: List<AppShortcut>,
    showPitStopBar: Boolean,
    onCycleClock: () -> Unit,
    onTalkClick: () -> Unit,
    onPitStopClick: (String) -> Unit,
    onOpenSlot: (String) -> Unit,
    onLaunchPkg: (String) -> Unit,
    onAddApp: () -> Unit,
    onOpenAllApps: () -> Unit,
    onOpenSettings: () -> Unit,
    onMediaPrev: () -> Unit,
    onMediaPlayPause: () -> Unit,
    onMediaNext: () -> Unit
) {
    val overLimit = speedLimitEnabled && speedKmh > speedLimitKmh

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.linearGradient(
                    colors = listOf(
                        Color(0xFF060C18),
                        Color(0xFF0C1829),
                        Color(0xFF08101E)
                    ),
                    start = Offset(0f, 0f),
                    end = Offset(1400f, 900f)
                )
            )
            .padding(12.dp)
    ) {
        if (albumArt != null) {
            Image(
                bitmap = albumArt.asImageBitmap(),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxSize()
                    .alpha(0.18f)
                    .blur(70.dp)
            )
        }

        Row(
            modifier = Modifier.fillMaxSize(),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // LEFT SIDE DOCK
            CarPlaySideDock(
                timeText = timeText,
                isListening = isListening,
                isSpeaking = isSpeaking,
                isAwake = isAwake,
                onOpenMaps = { onOpenSlot("maps") },
                onOpenYoutube = { onOpenSlot("youtube") },
                onOpenSpotify = { onOpenSlot("spotify") },
                onOpenAllApps = onOpenAllApps,
                onOpenSettings = onOpenSettings,
                onTalkClick = onTalkClick
            )

            // MAIN RIGHT AREA (TOP CARDS + BOTTOM DOCK)
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight(),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    // LEFT MAIN MULTI-MODE CARD (58% width)
                    MultiModeLeftCard(
                        modifier = Modifier
                            .weight(1.38f)
                            .fillMaxHeight(),
                        leftMode = leftMode,
                        showLyricsTab = showLyricsFeature,
                        onSelectMode = onSelectLeftMode,
                        speedKmh = speedKmh,
                        speedLimitEnabled = speedLimitEnabled,
                        speedLimitKmh = speedLimitKmh,
                        overLimit = overLimit,
                        navCue = navCue,
                        onOpenMaps = { onOpenSlot("maps") },
                        songTitle = songTitle,
                        songArtist = songArtist,
                        albumArt = albumArt,
                        songPositionMs = songPositionMs,
                        songDurationMs = songDurationMs,
                        lyricsResult = lyricsResult,
                        tripDistanceKm = tripDistanceKm,
                        maxSpeedKmh = maxSpeedKmh,
                        tripStartTimeMs = tripStartTimeMs,
                        onResetTrip = onResetTrip
                    )

                    // RIGHT COLUMN: CLOCK CARD + MEDIA PLAYER CARD (42% width)
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight(),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        // RESPONSIVE CLOCK & WEATHER CARD
                        ResponsiveClockCard(
                            modifier = Modifier
                                .weight(1.02f)
                                .fillMaxWidth(),
                            timeText = timeText,
                            dateText = dateText,
                            weatherText = weatherText,
                            showWeather = showWeather,
                            statusText = statusText,
                            clockStyle = clockStyle,
                            isVoiceActive = isListening || isSpeaking || isAwake,
                            onCycleClock = onCycleClock
                        )

                        // VINYL MEDIA PLAYER CARD
                        MediaPlayerCard(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth(),
                            isPlaying = isPlaying,
                            title = songTitle,
                            artist = songArtist,
                            albumArt = albumArt,
                            onPrev = onMediaPrev,
                            onPlayPause = onMediaPlayPause,
                            onNext = onMediaNext
                        )
                    }
                }

                // BOTTOM BAR: QUICK PIT-STOP + APP SHORTCUTS (NO SPLIT BUTTON)
                BottomPitStopAndAppsBar(
                    showPitStopBar = showPitStopBar,
                    shortcuts = shortcuts,
                    onPitStopClick = onPitStopClick,
                    onLaunchPkg = onLaunchPkg,
                    onAddApp = onAddApp
                )
            }
        }
    }
}

@Composable
fun MultiModeLeftCard(
    modifier: Modifier,
    leftMode: LeftDisplayMode,
    showLyricsTab: Boolean,
    onSelectMode: (LeftDisplayMode) -> Unit,
    speedKmh: Int,
    speedLimitEnabled: Boolean,
    speedLimitKmh: Int,
    overLimit: Boolean,
    navCue: NavCue,
    onOpenMaps: () -> Unit,
    songTitle: String,
    songArtist: String,
    albumArt: Bitmap?,
    songPositionMs: Long,
    songDurationMs: Long,
    lyricsResult: LyricsResult,
    tripDistanceKm: Double,
    maxSpeedKmh: Int,
    tripStartTimeMs: Long,
    onResetTrip: () -> Unit
) {
    GlassCard(modifier = modifier) {
        Box(modifier = Modifier.fillMaxSize()) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(16.dp)
            ) {
                // Header: MULTI-MODE DISPLAY & MODE: ...
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "MULTI-MODE DISPLAY",
                        color = Color(0xFF94A3B8),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 1.sp
                    )
                    Text(
                        text = "MODE: ${leftMode.modeTitle}",
                        color = Color(0xFF38BDF8),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 0.8.sp
                    )
                }

                Spacer(modifier = Modifier.height(10.dp))

                // Tab Switcher Row: Navigasi | Lirik / Karaoke | Trip | Kamera USB
                val tabs = remember(showLyricsTab) {
                    if (showLyricsTab) listOf(
                        LeftDisplayMode.NAV,
                        LeftDisplayMode.LYRICS,
                        LeftDisplayMode.TRIP,
                        LeftDisplayMode.CAMERA
                    ) else listOf(
                        LeftDisplayMode.NAV,
                        LeftDisplayMode.TRIP,
                        LeftDisplayMode.CAMERA
                    )
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(Color(0x66060D1A))
                        .border(1.dp, Color(0x22FFFFFF), RoundedCornerShape(14.dp))
                        .padding(4.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    tabs.forEach { tab ->
                        val selected = tab == leftMode
                        val icon = when (tab) {
                            LeftDisplayMode.NAV -> Icons.Rounded.Navigation
                            LeftDisplayMode.LYRICS -> Icons.Rounded.AutoAwesome
                            LeftDisplayMode.TRIP -> Icons.Rounded.Speed
                            LeftDisplayMode.CAMERA -> Icons.Rounded.Videocam
                        }
                        Row(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(10.dp))
                                .background(if (selected) Color(0x3338BDF8) else Color.Transparent)
                                .border(
                                    width = if (selected) 1.dp else 0.dp,
                                    color = if (selected) Color(0xFF38BDF8) else Color.Transparent,
                                    shape = RoundedCornerShape(10.dp)
                                )
                                .clickable { onSelectMode(tab) }
                                .padding(vertical = 8.dp, horizontal = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center
                        ) {
                            Icon(
                                imageVector = icon,
                                contentDescription = null,
                                tint = if (selected) Color(0xFF38BDF8) else Color(0xFF94A3B8),
                                modifier = Modifier.size(14.dp)
                            )
                            Spacer(modifier = Modifier.width(5.dp))
                            Text(
                                text = tab.label,
                                color = if (selected) Color.White else Color(0xFF94A3B8),
                                fontSize = 12.sp,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(14.dp))

                // Tab Content Area
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                ) {
                    when (leftMode) {
                        LeftDisplayMode.NAV -> NavigationHudContent(
                            navCue = navCue,
                            speedKmh = speedKmh,
                            onOpenMaps = onOpenMaps
                        )
                        LeftDisplayMode.LYRICS -> LyricsKaraokeContent(
                            songTitle = songTitle,
                            songArtist = songArtist,
                            albumArt = albumArt,
                            songPositionMs = songPositionMs,
                            songDurationMs = songDurationMs,
                            lyricsResult = lyricsResult
                        )
                        LeftDisplayMode.TRIP -> TripComputerContent(
                            tripDistanceKm = tripDistanceKm,
                            maxSpeedKmh = maxSpeedKmh,
                            tripStartTimeMs = tripStartTimeMs,
                            onResetTrip = onResetTrip
                        )
                        LeftDisplayMode.CAMERA -> UsbCameraPreview(
                            modifier = Modifier
                                .fillMaxSize()
                                .clip(RoundedCornerShape(18.dp))
                        )
                    }
                }
            }

            // Floating Speedometer Pill in Bottom-Right of Left Card (Exact match to mockup)
            SpeedometerBadge(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(16.dp),
                speedKmh = speedKmh,
                speedLimitEnabled = speedLimitEnabled,
                speedLimitKmh = speedLimitKmh,
                overLimit = overLimit
            )
        }
    }
}

@Composable
fun SpeedometerBadge(
    modifier: Modifier,
    speedKmh: Int,
    speedLimitEnabled: Boolean,
    speedLimitKmh: Int,
    overLimit: Boolean
) {
    val bgColor by animateColorAsState(
        targetValue = if (overLimit) Color(0xCC7F1D1D) else Color(0xCC091324),
        label = "speedBg"
    )
    val borderColor by animateColorAsState(
        targetValue = if (overLimit) Color(0xFFEF4444) else Color(0x4438BDF8),
        label = "speedBorder"
    )

    Column(
        modifier = modifier
            .clip(RoundedCornerShape(16.dp))
            .background(bgColor)
            .border(1.5.dp, borderColor, RoundedCornerShape(16.dp))
            .padding(horizontal = 16.dp, vertical = 10.dp),
        horizontalAlignment = Alignment.Start
    ) {
        Row(verticalAlignment = Alignment.Bottom) {
            Text(
                text = "$speedKmh",
                color = if (overLimit) Color(0xFFFCA5A5) else Color.White,
                fontSize = 32.sp,
                fontWeight = FontWeight.ExtraBold,
                lineHeight = 32.sp
            )
            Spacer(modifier = Modifier.width(5.dp))
            Text(
                text = "KM/JAM",
                color = if (overLimit) Color(0xFFF87171) else Color(0xFF94A3B8),
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(bottom = 4.dp)
            )
        }
        if (speedLimitEnabled) {
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = if (overLimit) "LEWAT BATAS $speedLimitKmh km/jam!" else "Batas: $speedLimitKmh km/jam",
                color = if (overLimit) Color(0xFFFCA5A5) else Color(0xFF64748B),
                fontSize = 11.sp,
                fontWeight = if (overLimit) FontWeight.Bold else FontWeight.Normal
            )
        }
    }
}

@Composable
fun NavigationHudContent(
    navCue: NavCue,
    speedKmh: Int,
    onOpenMaps: () -> Unit
) {
    if (navCue.active) {
        val arrowIcon = when (navCue.direction) {
            NavDirection.LEFT -> Icons.Rounded.TurnLeft
            NavDirection.RIGHT -> Icons.Rounded.TurnRight
            NavDirection.SLIGHT_LEFT -> Icons.Rounded.TurnSlightLeft
            NavDirection.SLIGHT_RIGHT -> Icons.Rounded.TurnSlightRight
            NavDirection.U_TURN -> Icons.Rounded.UTurnLeft
            NavDirection.ROUNDABOUT -> Icons.Rounded.RoundaboutRight
            NavDirection.ARRIVE -> Icons.Rounded.Flag
            NavDirection.STRAIGHT -> Icons.Rounded.Straight
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(end = 130.dp),
            verticalArrangement = Arrangement.Center
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(86.dp)
                        .clip(RoundedCornerShape(22.dp))
                        .background(Color(0x2638BDF8))
                        .border(1.5.dp, Color(0xFF38BDF8), RoundedCornerShape(22.dp)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = arrowIcon,
                        contentDescription = null,
                        tint = Color(0xFF38BDF8),
                        modifier = Modifier.size(56.dp)
                    )
                }
                Spacer(modifier = Modifier.width(18.dp))
                Column {
                    Text(
                        text = navCue.distance,
                        color = Color.White,
                        fontSize = 44.sp,
                        fontWeight = FontWeight.ExtraBold,
                        maxLines = 1
                    )
                    Text(
                        text = navCue.instruction,
                        color = Color(0xFF38BDF8),
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
            Spacer(modifier = Modifier.height(16.dp))
            Text(
                text = navCue.road,
                color = Color(0xFFE2E8F0),
                fontSize = 20.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            if (navCue.eta.isNotBlank()) {
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = navCue.eta,
                    color = Color(0xFF94A3B8),
                    fontSize = 14.sp
                )
            }
        }
    } else {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(end = 120.dp),
            verticalArrangement = Arrangement.Center
        ) {
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(16.dp))
                    .background(Color(0x2238BDF8))
                    .border(1.dp, Color(0x5538BDF8), RoundedCornerShape(16.dp))
                    .clickable { onOpenMaps() }
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(Icons.Rounded.Navigation, null, tint = Color(0xFF38BDF8), modifier = Modifier.size(24.dp))
                Spacer(modifier = Modifier.width(10.dp))
                Column {
                    Text("Mulai Navigasi Google Maps", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                    Text("Panah belok & jarak meter otomatis muncul di sini", color = Color(0xFF94A3B8), fontSize = 12.sp)
                }
            }
            Spacer(modifier = Modifier.height(22.dp))
            Text(
                text = "$speedKmh",
                color = Color.White,
                fontSize = 72.sp,
                fontWeight = FontWeight.ExtraBold,
                lineHeight = 72.sp
            )
            Text(
                text = "KECEPATAN GPS SAAT INI (KM/JAM)",
                color = Color(0xFF38BDF8),
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 1.sp
            )
        }
    }
}

@Composable
fun LyricsKaraokeContent(
    songTitle: String,
    songArtist: String,
    albumArt: Bitmap?,
    songPositionMs: Long,
    songDurationMs: Long,
    lyricsResult: LyricsResult
) {
    val activeIndex = remember(songPositionMs, lyricsResult) {
        if (lyricsResult.lines.isEmpty() || !lyricsResult.isSynced) -1
        else {
            val idx = lyricsResult.lines.indexOfLast { it.timeMs <= songPositionMs + 250L }
            idx.coerceAtLeast(0)
        }
    }

    val listState = rememberLazyListState()
    LaunchedEffect(activeIndex) {
        if (activeIndex >= 0) {
            listState.animateScrollToItem((activeIndex - 1).coerceAtLeast(0))
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        // Song mini header + progress bar (exact match to mockup)
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(46.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(Color(0xFF1E293B)),
                contentAlignment = Alignment.Center
            ) {
                if (albumArt != null) {
                    Image(
                        bitmap = albumArt.asImageBitmap(),
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    Icon(Icons.Rounded.MusicNote, null, tint = Color(0xFF38BDF8))
                }
            }
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = songTitle,
                        color = Color.White,
                        fontWeight = FontWeight.Bold,
                        fontSize = 15.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "${formatDuration(songPositionMs)} / ${formatDuration(songDurationMs)}",
                        color = Color(0xFF94A3B8),
                        fontSize = 12.sp
                    )
                }
                Text(
                    text = songArtist,
                    color = Color(0xFF94A3B8),
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.height(6.dp))
                val progress = if (songDurationMs > 0L) (songPositionMs.toFloat() / songDurationMs.toFloat()).coerceIn(0f, 1f) else 0.35f
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(4.dp)
                        .clip(CircleShape)
                        .background(Color(0x33FFFFFF))
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(progress)
                            .fillMaxHeight()
                            .background(Color(0xFF38BDF8))
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(14.dp))

        if (lyricsResult.lines.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(end = 130.dp),
                contentAlignment = Alignment.CenterStart
            ) {
                Text(
                    text = lyricsResult.statusMessage,
                    color = Color(0xFF94A3B8),
                    fontSize = 16.sp
                )
            }
        } else {
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .fillMaxSize()
                    .padding(end = 128.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                contentPadding = PaddingValues(bottom = 24.dp)
            ) {
                itemsIndexed(lyricsResult.lines) { idx, line ->
                    val isCurrent = idx == activeIndex
                    Text(
                        text = if (isCurrent) "→ ${line.text.uppercase()}" else line.text,
                        color = when {
                            isCurrent -> Color(0xFF38BDF8)
                            !lyricsResult.isSynced -> Color(0xFFE2E8F0)
                            idx < activeIndex -> Color(0xFF64748B)
                            else -> Color(0xFFCBD5E1)
                        },
                        fontSize = if (isCurrent) 19.sp else 16.sp,
                        fontWeight = if (isCurrent) FontWeight.ExtraBold else FontWeight.Medium,
                        lineHeight = 24.sp
                    )
                }
            }
        }
    }
}

@Composable
fun TripComputerContent(
    tripDistanceKm: Double,
    maxSpeedKmh: Int,
    tripStartTimeMs: Long,
    onResetTrip: () -> Unit
) {
    val elapsedMin = ((System.currentTimeMillis() - tripStartTimeMs) / 60_000L).coerceAtLeast(1L)
    val avgSpeed = ((tripDistanceKm / (elapsedMin / 60.0))).roundToInt().coerceAtMost(maxSpeedKmh)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(end = 130.dp),
        verticalArrangement = Arrangement.SpaceBetween
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            TripMetricBox(
                modifier = Modifier.weight(1f),
                label = "JARAK TEMPUH",
                value = String.format(Locale.US, "%.1f km", tripDistanceKm)
            )
            TripMetricBox(
                modifier = Modifier.weight(1f),
                label = "DURASI JALAN",
                value = "${elapsedMin / 60}j ${elapsedMin % 60}m"
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            TripMetricBox(
                modifier = Modifier.weight(1f),
                label = "RATA-RATA",
                value = "$avgSpeed km/j"
            )
            TripMetricBox(
                modifier = Modifier.weight(1f),
                label = "KEC. MAKS",
                value = "$maxSpeedKmh km/j"
            )
        }
        SpringButton(onClick = onResetTrip) {
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(12.dp))
                    .background(Color(0x26EF4444))
                    .border(1.dp, Color(0x66EF4444), RoundedCornerShape(12.dp))
                    .padding(horizontal = 14.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(Icons.Rounded.Refresh, null, tint = Color(0xFFFCA5A5), modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("Reset Data Trip", color = Color(0xFFFCA5A5), fontSize = 12.sp, fontWeight = FontWeight.Bold)
            }
        }
    }
}

@Composable
fun TripMetricBox(modifier: Modifier, label: String, value: String) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .background(Color(0x55060D1A))
            .border(1.dp, Color(0x22FFFFFF), RoundedCornerShape(14.dp))
            .padding(12.dp)
    ) {
        Text(label, color = Color(0xFF94A3B8), fontSize = 10.sp, fontWeight = FontWeight.Bold)
        Spacer(modifier = Modifier.height(4.dp))
        Text(value, color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.ExtraBold)
    }
}

@Composable
fun ResponsiveClockCard(
    modifier: Modifier,
    timeText: String,
    dateText: String,
    weatherText: String,
    showWeather: Boolean,
    statusText: String,
    clockStyle: Int,
    isVoiceActive: Boolean,
    onCycleClock: () -> Unit
) {
    GlassCard(
        modifier = modifier.clickable { onCycleClock() }
    ) {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 16.dp, vertical = 12.dp)
        ) {
            // Dynamically scale clock font size so "01:09" NEVER wraps to 2 lines
            val dynamicClockSp = (maxWidth.value * 0.25f).coerceIn(32f, 84f).sp
            val clockColor = when (clockStyle) {
                1 -> Color(0xFF38BDF8)
                2 -> Color(0xFFFB923C)
                else -> Color.White
            }

            Column(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.SpaceEvenly,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    text = timeText,
                    fontSize = dynamicClockSp,
                    fontWeight = FontWeight.Bold,
                    color = clockColor,
                    maxLines = 1,
                    softWrap = false,
                    letterSpacing = (-1).sp
                )

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center
                ) {
                    Text(
                        text = dateText,
                        fontSize = 13.sp,
                        color = Color(0xFFCBD5E1),
                        maxLines = 1,
                        softWrap = false
                    )
                    if (showWeather) {
                        Spacer(modifier = Modifier.width(8.dp))
                        Icon(
                            imageVector = Icons.Rounded.Cloud,
                            contentDescription = null,
                            tint = Color(0xFF38BDF8),
                            modifier = Modifier.size(15.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = weatherText,
                            fontSize = 13.sp,
                            color = Color(0xFFE2E8F0),
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                }

                // Voice status capsule with waveform bars (matches mockup)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(Color(0x66060D1A))
                        .border(1.dp, Color(0x3338BDF8), RoundedCornerShape(14.dp))
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.GraphicEq,
                            contentDescription = null,
                            tint = Color(0xFF38BDF8),
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = statusText,
                            color = Color(0xFFE0F2FE),
                            fontSize = 12.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    MiniVoiceWaveBars(active = isVoiceActive)
                }
            }
        }
    }
}

@Composable
fun MiniVoiceWaveBars(active: Boolean) {
    val inf = rememberInfiniteTransition(label = "voiceWave")
    val bars = listOf(0.35f, 0.7f, 1.0f, 0.6f, 0.9f, 0.45f, 0.8f, 0.4f)
    Row(
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.height(16.dp)
    ) {
        bars.forEachIndexed { idx, base ->
            val anim by inf.animateFloat(
                initialValue = base * 0.4f,
                targetValue = if (active) base else base * 0.55f,
                animationSpec = infiniteRepeatable(
                    tween(300 + idx * 50),
                    RepeatMode.Reverse
                ),
                label = "vw$idx"
            )
            Box(
                modifier = Modifier
                    .width(2.5.dp)
                    .fillMaxHeight(anim)
                    .clip(CircleShape)
                    .background(Color(0xFF38BDF8))
            )
        }
    }
}

@Composable
fun BottomPitStopAndAppsBar(
    showPitStopBar: Boolean,
    shortcuts: List<AppShortcut>,
    onPitStopClick: (String) -> Unit,
    onLaunchPkg: (String) -> Unit,
    onAddApp: () -> Unit
) {
    GlassCard(
        modifier = Modifier
            .height(74.dp)
            .fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            if (showPitStopBar) {
                Column(verticalArrangement = Arrangement.Center) {
                    Text(
                        text = "QUICK PIT-STOP",
                        color = Color(0xFF94A3B8),
                        fontSize = 9.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 0.8.sp
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        PitStopChip(Icons.Rounded.LocalGasStation, "SPBU") { onPitStopClick("SPBU terdekat") }
                        PitStopChip(Icons.Rounded.Mosque, "Masjid") { onPitStopClick("Masjid terdekat") }
                        PitStopChip(Icons.Rounded.LocalCafe, "Rest Area") { onPitStopClick("Rest Area terdekat") }
                        PitStopChip(Icons.Rounded.Build, "Tambal Ban") { onPitStopClick("Tambal ban terdekat") }
                    }
                }
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = if (showPitStopBar) Modifier else Modifier.fillMaxWidth()
            ) {
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = if (showPitStopBar) Modifier.widthIn(max = 360.dp) else Modifier.weight(1f)
                ) {
                    items(shortcuts) { item ->
                        SpringButton(onClick = { onLaunchPkg(item.pkg) }) {
                            Row(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(Color(0x1AFFFFFF))
                                    .padding(horizontal = 10.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                if (item.icon != null) {
                                    Image(
                                        bitmap = item.icon.asImageBitmap(),
                                        contentDescription = item.label,
                                        modifier = Modifier
                                            .size(26.dp)
                                            .clip(RoundedCornerShape(7.dp))
                                    )
                                }
                                Text(
                                    text = item.label,
                                    color = Color.White,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    softWrap = false
                                )
                            }
                        }
                    }
                }

                SpringButton(onClick = onAddApp) {
                    Box(
                        modifier = Modifier
                            .size(38.dp)
                            .clip(RoundedCornerShape(11.dp))
                            .background(Color(0x22FFFFFF))
                            .border(1.dp, Color(0x33FFFFFF), RoundedCornerShape(11.dp)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(Icons.Rounded.Add, contentDescription = "Tambah Aplikasi", tint = Color.White, modifier = Modifier.size(20.dp))
                    }
                }
            }
        }
    }
}

@Composable
fun PitStopChip(icon: ImageVector, label: String, onClick: () -> Unit) {
    SpringButton(onClick = onClick) {
        Row(
            modifier = Modifier
                .clip(RoundedCornerShape(11.dp))
                .background(Color(0x66060D1A))
                .border(1.dp, Color(0x26FFFFFF), RoundedCornerShape(11.dp))
                .padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Icon(icon, contentDescription = null, tint = Color(0xFF94A3B8), modifier = Modifier.size(14.dp))
            Text(label, color = Color(0xFFE2E8F0), fontSize = 11.sp, fontWeight = FontWeight.Medium, maxLines = 1, softWrap = false)
        }
    }
}

@Composable
fun CarPlaySideDock(
    timeText: String,
    isListening: Boolean,
    isSpeaking: Boolean,
    isAwake: Boolean,
    onOpenMaps: () -> Unit,
    onOpenYoutube: () -> Unit,
    onOpenSpotify: () -> Unit,
    onOpenAllApps: () -> Unit,
    onOpenSettings: () -> Unit,
    onTalkClick: () -> Unit
) {
    GlassCard(
        modifier = Modifier
            .width(72.dp)
            .fillMaxHeight()
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = timeText,
                color = Color.White,
                fontWeight = FontWeight.Bold,
                fontSize = 15.sp,
                maxLines = 1,
                softWrap = false
            )

            Column(
                verticalArrangement = Arrangement.spacedBy(12.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                DockIconButton(Icons.Rounded.Map, Color(0xFF38BDF8), onOpenMaps)
                DockIconButton(Icons.Rounded.PlayCircleFilled, Color(0xFFF87171), onOpenYoutube)
                DockIconButton(Icons.Rounded.MusicNote, Color(0xFF4ADE80), onOpenSpotify)
                DockIconButton(Icons.Rounded.Apps, Color.White, onOpenAllApps)
                DockIconButton(Icons.Rounded.Settings, Color(0xFF94A3B8), onOpenSettings)
            }

            AiOrbButton(
                active = isListening || isSpeaking || isAwake,
                onClick = onTalkClick
            )
        }
    }
}

@Composable
fun DockIconButton(icon: ImageVector, tint: Color, onClick: () -> Unit) {
    SpringButton(onClick = onClick) {
        Box(
            modifier = Modifier
                .size(46.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(Color(0x1FFFFFFF)),
            contentAlignment = Alignment.Center
        ) {
            Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(24.dp))
        }
    }
}

@Composable
fun AiOrbButton(active: Boolean, onClick: () -> Unit) {
    val inf = rememberInfiniteTransition(label = "orb")
    val pulse by inf.animateFloat(
        initialValue = 0.94f,
        targetValue = if (active) 1.15f else 1.02f,
        animationSpec = infiniteRepeatable(tween(if (active) 500 else 1500), RepeatMode.Reverse),
        label = "orbPulse"
    )
    val rot by inf.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(tween(4000, easing = LinearEasing)),
        label = "orbRot"
    )

    SpringButton(onClick = onClick) {
        Box(
            modifier = Modifier
                .size(50.dp)
                .scale(pulse)
                .rotate(rot)
                .clip(CircleShape)
                .background(
                    Brush.sweepGradient(
                        listOf(
                            Color(0xFF38BDF8),
                            Color(0xFF818CF8),
                            Color(0xFFF472B6),
                            Color(0xFF38BDF8)
                        )
                    )
                )
                .padding(3.dp),
            contentAlignment = Alignment.Center
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .rotate(-rot)
                    .clip(CircleShape)
                    .background(Color(0xFF0A1128)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Rounded.Mic,
                    contentDescription = "AI Gembul",
                    tint = if (active) Color(0xFF38BDF8) else Color.White,
                    modifier = Modifier.size(22.dp)
                )
            }
        }
    }
}

@Composable
fun MediaPlayerCard(
    modifier: Modifier,
    isPlaying: Boolean,
    title: String,
    artist: String,
    albumArt: Bitmap?,
    onPrev: () -> Unit,
    onPlayPause: () -> Unit,
    onNext: () -> Unit
) {
    val inf = rememberInfiniteTransition(label = "disc")
    val discAngle by inf.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(tween(12000, easing = LinearEasing)),
        label = "discAngle"
    )

    GlassCard(modifier = modifier) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // Spinning Vinyl Disc with Album Art Center (Exact match to mockup)
            Box(
                modifier = Modifier
                    .size(92.dp)
                    .rotate(if (isPlaying) discAngle else 0f)
                    .clip(CircleShape)
                    .background(
                        Brush.radialGradient(
                            listOf(Color(0xFF1E293B), Color(0xFF090D16), Color(0xFF1E293B))
                        )
                    )
                    .border(2.dp, Color(0x44FFFFFF), CircleShape),
                contentAlignment = Alignment.Center
            ) {
                Box(
                    modifier = Modifier
                        .size(54.dp)
                        .clip(CircleShape)
                        .background(Color(0xFF0F172A)),
                    contentAlignment = Alignment.Center
                ) {
                    if (albumArt != null) {
                        Image(
                            bitmap = albumArt.asImageBitmap(),
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize()
                        )
                    } else {
                        Icon(
                            Icons.Rounded.Album,
                            contentDescription = null,
                            tint = Color(0xFF38BDF8),
                            modifier = Modifier.size(32.dp)
                        )
                    }
                }
                Box(
                    modifier = Modifier
                        .size(10.dp)
                        .clip(CircleShape)
                        .background(Color(0xFF060C18))
                )
            }

            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight(),
                verticalArrangement = Arrangement.SpaceBetween
            ) {
                Column {
                    Text(
                        text = title,
                        color = Color.White,
                        fontWeight = FontWeight.Bold,
                        fontSize = 15.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = artist,
                        color = Color(0xFF94A3B8),
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                AudioVisualizerBars(isPlaying = isPlaying)

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    SpringButton(onClick = onPrev) {
                        Icon(Icons.Rounded.SkipPrevious, null, tint = Color.White, modifier = Modifier.size(30.dp))
                    }
                    SpringButton(onClick = onPlayPause) {
                        Box(
                            modifier = Modifier
                                .size(44.dp)
                                .clip(CircleShape)
                                .background(Color.White),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                                contentDescription = null,
                                tint = Color(0xFF090F22),
                                modifier = Modifier.size(28.dp)
                            )
                        }
                    }
                    SpringButton(onClick = onNext) {
                        Icon(Icons.Rounded.SkipNext, null, tint = Color.White, modifier = Modifier.size(30.dp))
                    }
                }
            }
        }
    }
}

@Composable
fun AudioVisualizerBars(isPlaying: Boolean) {
    val inf = rememberInfiniteTransition(label = "viz")
    val barCount = 16
    val heights = (0 until barCount).map { idx ->
        inf.animateFloat(
            initialValue = 0.22f,
            targetValue = if (isPlaying) 1f else 0.25f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 300 + (idx % 5) * 85, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse
            ),
            label = "bar$idx"
        )
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(22.dp),
        horizontalArrangement = Arrangement.spacedBy(3.dp),
        verticalAlignment = Alignment.Bottom
    ) {
        heights.forEachIndexed { i, anim ->
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight(anim.value)
                    .clip(RoundedCornerShape(2.dp))
                    .background(if (i < 10) Color(0xFF38BDF8) else Color(0xFF475569))
            )
        }
    }
}

@Composable
fun UsbCameraPreview(modifier: Modifier = Modifier) {
    val lifecycleOwner = LocalLifecycleOwner.current
    AndroidView(
        modifier = modifier,
        factory = { ctx ->
            PreviewView(ctx).apply {
                implementationMode = PreviewView.ImplementationMode.COMPATIBLE
                val future = ProcessCameraProvider.getInstance(ctx)
                future.addListener({
                    runCatching {
                        val provider = future.get()
                        provider.unbindAll()
                        val usbCam = provider.availableCameraInfos.firstOrNull {
                            Camera2CameraInfo.from(it)
                                .getCameraCharacteristic(CameraCharacteristics.LENS_FACING) ==
                                    CameraCharacteristics.LENS_FACING_EXTERNAL
                        } ?: provider.availableCameraInfos.firstOrNull()

                        if (usbCam != null) {
                            val preview = Preview.Builder().build().also {
                                it.setSurfaceProvider(surfaceProvider)
                            }
                            val selector = CameraSelector.Builder()
                                .addCameraFilter { list -> list.filter { it == usbCam } }
                                .build()
                            provider.bindToLifecycle(lifecycleOwner, selector, preview)
                        }
                    }
                }, ctx.mainExecutor)
            }
        }
    )
}

@Composable
fun GlassCard(modifier: Modifier = Modifier, content: @Composable BoxScope.() -> Unit) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(22.dp))
            .background(Color(0xA60E1A2D))
            .border(
                width = 1.dp,
                brush = Brush.verticalGradient(
                    listOf(Color(0x38FFFFFF), Color(0x10FFFFFF))
                ),
                shape = RoundedCornerShape(22.dp)
            ),
        content = content
    )
}

@Composable
fun SpringButton(onClick: () -> Unit, content: @Composable () -> Unit) {
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (isPressed) 0.92f else 1f,
        animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessLow),
        label = "springBtn"
    )
    Box(
        modifier = Modifier
            .scale(scale)
            .clickable(interactionSource = interactionSource, indication = null, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        content()
    }
}

fun formatDuration(ms: Long): String {
    if (ms <= 0L) return "00:00"
    val totalSec = ms / 1000L
    val min = totalSec / 60L
    val sec = totalSec % 60L
    return String.format(Locale.US, "%02d:%02d", min, sec)
}
