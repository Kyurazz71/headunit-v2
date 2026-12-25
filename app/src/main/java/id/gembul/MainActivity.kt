package id.gembul

import android.Manifest.permission.RECORD_AUDIO
import android.accessibilityservice.AccessibilityService
import android.app.AlertDialog
import android.app.SearchManager
import android.content.*
import android.graphics.Bitmap
import android.hardware.camera2.CameraCharacteristics
import android.location.LocationListener
import android.location.LocationManager
import android.media.MediaMetadata
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.net.Uri
import android.os.*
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
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import java.net.URL
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

data class AppShortcut(val pkg: String, val label: String, val icon: Bitmap?)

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

    // Reactive UI States (Jetpack Compose)
    private var timeText by mutableStateOf("00:00")
    private var dateText by mutableStateOf("")
    private var statusText by mutableStateOf("Bilang: "Halo Gembul"")
    private var speedKmh by mutableIntStateOf(0)
    private var isPlaying by mutableStateOf(false)
    private var songTitle by mutableStateOf("Tidak ada media aktif")
    private var songArtist by mutableStateOf("Putar musik atau YouTube")
    private var albumArt by mutableStateOf<Bitmap?>(null)
    private var isListening by mutableStateOf(false)
    private var isSpeaking by mutableStateOf(false)
    private var isAwake by mutableStateOf(false)
    private var standbyEnabled by mutableStateOf(true)
    private var cameraEnabled by mutableStateOf(false)
    private var clockStyle by mutableIntStateOf(0)
    private var appShortcuts by mutableStateOf<List<AppShortcut>>(emptyList())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        cameraEnabled = prefs.getBoolean("cam", false)
        clockStyle = prefs.getInt("style", 0)

        voiceEngine = VoiceEngine(this) {
            isSpeaking = false
            listen()
        }

        refreshShortcuts()

        setContent {
            CarPlayDashboard(
                timeText = timeText,
                dateText = dateText,
                statusText = statusText,
                speedKmh = speedKmh,
                isPlaying = isPlaying,
                songTitle = songTitle,
                songArtist = songArtist,
                albumArt = albumArt,
                isListening = isListening,
                isSpeaking = isSpeaking,
                isAwake = isAwake,
                cameraEnabled = cameraEnabled,
                clockStyle = clockStyle,
                shortcuts = appShortcuts,
                onCycleClock = {
                    clockStyle = (clockStyle + 1) % 3
                    prefs.edit().putInt("style", clockStyle).apply()
                },
                onTalkClick = {
                    standbyEnabled = true
                    isAwake = true
                    say("Iya Bos? Gembul siap bantu.")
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
                onSplitDuo = { startDuoSplitScreen() },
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
        handleIncomingIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIncomingIntent(intent)
    }

    private fun handleIncomingIntent(i: Intent?) {
        if (i?.getStringExtra("action") == "talk") {
            standbyEnabled = true
            isAwake = true
            say("Iya Bos? Mau ke mana atau putar lagu apa?")
        }
    }

    private val tickRunnable: Runnable = object : Runnable {
        override fun run() {
            val now = Date()
            timeText = SimpleDateFormat("HH:mm", Locale.getDefault()).format(now)
            dateText = SimpleDateFormat("EEEE, d MMM yyyy", Locale("id", "ID")).format(now)

            runCatching {
                val controller = getSystemService(MediaSessionManager::class.java)
                    .getActiveSessions(ComponentName(this@MainActivity, Media::class.java))
                    .firstOrNull()
                val m = controller?.metadata
                val state = controller?.playbackState?.state
                isPlaying = state == PlaybackState.STATE_PLAYING
                if (m != null) {
                    val t = m.getString(MediaMetadata.METADATA_KEY_TITLE)
                    val a = m.getString(MediaMetadata.METADATA_KEY_ARTIST)
                    if (!t.isNullOrBlank()) songTitle = t
                    if (!a.isNullOrBlank()) songArtist = a
                    val bmp = m.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)
                        ?: m.getBitmap(MediaMetadata.METADATA_KEY_ART)
                    if (bmp != null) albumArt = bmp
                }
            }
            main.postDelayed(this, 900)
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
                val canvas = android.graphics.Canvas(bmp)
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
        lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000L, 0f, LocationListener {
            speedKmh = (it.speed * 3.6f).toInt()
        })
        gpsStarted = true
    }

    override fun onStart() {
        super.onStart()
        visible = true
        startGps()
        // Matikan floating bubble saat kembali ke layar penuh Gembul
        stopService(Intent(this, Bubble::class.java))
        listen()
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
        listen()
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
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            statusText = "Pengenal suara tidak tersedia"
            return
        }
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
        main.postDelayed(listenLater, 750)
    }

    private fun heard(text: String) {
        var cmd = text
        if (!isAwake) {
            val wake = Regex("(halo|hallo|hai) (gembul|gembel|kembul)").find(text) ?: return
            cmd = text.substring(wake.range.last + 1).trim()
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
            "dua aplikasi" in c || "2 aplikasi" in c || "split" in c -> {
                say("Siap Bos, membuka mode dua aplikasi!")
                startDuoSplitScreen()
            }
            "lagu berikut" in c || "next" in c || "ganti lagu" in c -> {
                mediaKey(KeyEvent.KEYCODE_MEDIA_NEXT)
                say("Oke, ganti lagu berikutnya.")
            }
            "lagu sebelum" in c -> {
                mediaKey(KeyEvent.KEYCODE_MEDIA_PREVIOUS)
                say("Mundur ke lagu sebelumnya, Bos.")
            }
            "pause" in c || "stop" in c || "berhenti" in c -> {
                mediaKey(KeyEvent.KEYCODE_MEDIA_PAUSE)
                say("Musik dijeda dulu.")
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
            if (Settings.canDrawOverlays(this)) {
                startService(Intent(this, Bubble::class.java))
            }
            startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_LAUNCH_ADJACENT))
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
                Regex(""videoId":"([\w-]{11})"").find(con.getInputStream().bufferedReader().readText())?.groupValues?.get(1)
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

    /**
     * Mode 2 Aplikasi Otomatis Split Screen + Floating Bubble Mengambang (HyperOS / Xiaomi Pad 6):
     * 1. Cek izin overlay & aksesibilitas
     * 2. Nyalakan Floating Bubble Gembul agar tetap melayang di layar
     * 3. Buka Maps -> Trigger Split Screen HyperOS -> Buka YouTube di sisi sebelahnya
     */
    private fun startDuoSplitScreen() {
        if (!Settings.canDrawOverlays(this)) {
            say("Izinkan dulu tampilan mengambang di atas aplikasi lain, Bos.")
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
            return
        }
        val accService = Split.me ?: run {
            say("Aktifkan dulu layanan aksesibilitas Gembul, Bos.")
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            return
        }
        val first = appIntent("maps") ?: return pick("maps")
        val second = appIntent("youtube") ?: return pick("youtube")

        // 1. Munculkan Floating Bubble Gembul agar tidak tertutup
        startService(Intent(this, Bubble::class.java))

        // 2. Buka aplikasi pertama (Maps)
        first.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        accService.startActivity(first)

        // 3. Paksa Split Screen di HyperOS setelah Maps tampil (1.2 detik)
        main.postDelayed({
            accService.performGlobalAction(AccessibilityService.GLOBAL_ACTION_TOGGLE_SPLIT_SCREEN)
        }, 1200)

        // 4. Luncurkan aplikasi kedua (YouTube) ke panel split screen sebelahnya (2.3 detik)
        main.postDelayed({
            second.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_LAUNCH_ADJACENT)
            accService.startActivity(second)
        }, 2300)
    }

    private fun showSettingsDialog() {
        val items = arrayOf(
            if (cameraEnabled) "Kamera USB: Matikan" else "Kamera USB: Nyalakan",
            if (standbyEnabled) "Gembul Siaga: Matikan" else "Gembul Siaga: Nyalakan",
            "Pilih Aplikasi Peta (Maps)",
            "Pilih Aplikasi Video (YouTube)",
            "Pilih Aplikasi Musik (Spotify)",
            "Izin Judul & Sampul Musik",
            "Izin Mode 2 Aplikasi (Aksesibilitas)",
            "Izin Floating Bubble (Tampil di Atas Aplikasi)"
        )
        AlertDialog.Builder(this)
            .setTitle("Pengaturan Gembul CarPlay")
            .setItems(items) { _, which ->
                when (which) {
                    0 -> {
                        cameraEnabled = !cameraEnabled
                        prefs.edit().putBoolean("cam", cameraEnabled).apply()
                    }
                    1 -> {
                        standbyEnabled = !standbyEnabled
                        ear?.cancel()
                        statusText = if (standbyEnabled) "Bilang: "Halo Gembul"" else "Gembul tidur"
                        listen()
                    }
                    2 -> pick("maps")
                    3 -> pick("youtube")
                    4 -> pick("spotify")
                    5 -> startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
                    6 -> startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                    7 -> startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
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
// UI JETPACK COMPOSE ALA APPLE CARPLAY (3D GLASSMORPHISM, ANIMASI & VISUALIZER)
// ============================================================================

@Composable
fun CarPlayDashboard(
    timeText: String,
    dateText: String,
    statusText: String,
    speedKmh: Int,
    isPlaying: Boolean,
    songTitle: String,
    songArtist: String,
    albumArt: Bitmap?,
    isListening: Boolean,
    isSpeaking: Boolean,
    isAwake: Boolean,
    cameraEnabled: Boolean,
    clockStyle: Int,
    shortcuts: List<AppShortcut>,
    onCycleClock: () -> Unit,
    onTalkClick: () -> Unit,
    onOpenSlot: (String) -> Unit,
    onLaunchPkg: (String) -> Unit,
    onAddApp: () -> Unit,
    onSplitDuo: () -> Unit,
    onOpenAllApps: () -> Unit,
    onOpenSettings: () -> Unit,
    onMediaPrev: () -> Unit,
    onMediaPlayPause: () -> Unit,
    onMediaNext: () -> Unit
) {
    // Ambient Background yang hidup & berubah lembut
    val infiniteTransition = rememberInfiniteTransition(label = "bgAnim")
    val glowShift by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(9000, easing = LinearEasing), RepeatMode.Reverse),
        label = "glowShift"
    )

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.linearGradient(
                    colors = listOf(
                        Color(0xFF050814),
                        Color(0xFF0B1736),
                        Color(0xFF070C1E)
                    ),
                    start = Offset(0f, 0f),
                    end = Offset(1200f + glowShift * 400f, 900f)
                )
            )
            .padding(14.dp)
    ) {
        // Ambient Blur dari Sampul Album jika ada
        if (albumArt != null) {
            Image(
                bitmap = albumArt.asImageBitmap(),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxSize()
                    .alpha(0.22f)
                    .blur(65.dp)
            )
        }

        Row(
            modifier = Modifier.fillMaxSize(),
            horizontalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // 1. SIDE DOCK VERTIKAL KIRI (GAYA APPLE CARPLAY)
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

            // 2. KONTEN UTAMA (SPLIT DASHBOARD + BOTTOM SHELF)
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight(),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                // BAGIAN ATAS: PANEL KIRI (RADAR / NAVIGASI / KAMERA) + PANEL KANAN (JAM & MEDIA)
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    // PANEL KIRI (56%): LIVE RADAR / 3D ROAD / USB CAMERA
                    GlassCard(
                        modifier = Modifier
                            .weight(1.35f)
                            .fillMaxHeight()
                    ) {
                        Box(modifier = Modifier.fillMaxSize()) {
                            if (cameraEnabled) {
                                UsbCameraPreview(modifier = Modifier.fillMaxSize())
                            } else {
                                AnimatedCockpitRoad(
                                    speedKmh = speedKmh,
                                    isNavigating = isPlaying,
                                    modifier = Modifier.fillMaxSize()
                                )
                            }

                            // Badge Navigasi Cepat di Pojok Kiri Atas Panel
                            Row(
                                modifier = Modifier
                                    .align(Alignment.TopStart)
                                    .padding(16.dp)
                                    .clip(RoundedCornerShape(16.dp))
                                    .background(Color(0x9909132B))
                                    .border(1.dp, Color(0x4438BDF8), RoundedCornerShape(16.dp))
                                    .clickable { onOpenSlot("maps") }
                                    .padding(horizontal = 14.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Navigation,
                                    contentDescription = null,
                                    tint = Color(0xFF38BDF8),
                                    modifier = Modifier.size(20.dp)
                                )
                                Text(
                                    text = if (cameraEnabled) "Kamera USB Aktif" else "Buka Peta Navigasi",
                                    color = Color.White,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }
                    }

                    // PANEL KANAN (44%): KARTU JAM + AI ORB & KARTU MEDIA ANIMASI
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight(),
                        verticalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        // KARTU ATAS: JAM DIGITAL BESAR & STATUS AI
                        GlassCard(
                            modifier = Modifier
                                .weight(0.95f)
                                .fillMaxWidth()
                                .clickable { onCycleClock() }
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(16.dp),
                                verticalArrangement = Arrangement.Center,
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                val clockColor = when (clockStyle) {
                                    1 -> Color(0xFF38BDF8)
                                    2 -> Color(0xFFFB923C)
                                    else -> Color.White
                                }
                                Text(
                                    text = timeText,
                                    fontSize = 62.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = clockColor,
                                    letterSpacing = (-1).sp
                                )
                                Text(
                                    text = dateText,
                                    fontSize = 14.sp,
                                    color = Color(0xFF94A3B8),
                                    fontWeight = FontWeight.Medium
                                )
                                Spacer(modifier = Modifier.height(10.dp))
                                // Pill Status AI dengan Animasi Gelombang
                                Row(
                                    modifier = Modifier
                                        .clip(CircleShape)
                                        .background(Color(0x3338BDF8))
                                        .border(1.dp, Color(0x5538BDF8), CircleShape)
                                        .padding(horizontal = 14.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    AiWaveMini(active = isListening || isSpeaking || isAwake)
                                    Text(
                                        text = statusText,
                                        color = Color(0xFFE0F2FE),
                                        fontSize = 13.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }

                        // KARTU BAWAH: PEMUTAR MUSIK / YOUTUBE DENGAN PIRINGAN BERPUTAR & VISUALIZER
                        MediaPlayerCard(
                            modifier = Modifier
                                .weight(1.15f)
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

                // BAGIAN BAWAH: RAK APLIKASI (APP DOCK) + TOMBOL SPLIT SCREEN 2 APLIKASI
                GlassCard(
                    modifier = Modifier
                        .height(86.dp)
                        .fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        // Tombol Unggulan: Mode 2 Aplikasi Split Screen + Floating Bubble
                        SpringButton(onClick = onSplitDuo) {
                            Row(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(18.dp))
                                    .background(
                                        Brush.horizontalGradient(
                                            listOf(Color(0xFF0284C7), Color(0xFF2563EB))
                                        )
                                    )
                                    .padding(horizontal = 16.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(Icons.Rounded.Splitscreen, null, tint = Color.White, modifier = Modifier.size(22.dp))
                                Column {
                                    Text("Mode 2 Aplikasi", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                                    Text("Split + Mengambang", color = Color(0xFFBAE6FD), fontSize = 10.sp)
                                }
                            }
                        }

                        // Deretan Ikon Aplikasi Favorit
                        LazyRow(
                            modifier = Modifier.weight(1f),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            items(shortcuts) { item ->
                                SpringButton(onClick = { onLaunchPkg(item.pkg) }) {
                                    Column(
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        modifier = Modifier.width(64.dp)
                                    ) {
                                        if (item.icon != null) {
                                            Image(
                                                bitmap = item.icon.asImageBitmap(),
                                                contentDescription = item.label,
                                                modifier = Modifier
                                                    .size(44.dp)
                                                    .clip(RoundedCornerShape(12.dp))
                                            )
                                        }
                                        Spacer(modifier = Modifier.height(3.dp))
                                        Text(
                                            text = item.label,
                                            color = Color.White,
                                            fontSize = 11.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                            }
                        }

                        // Tombol Tambah Pintasan (+)
                        SpringButton(onClick = onAddApp) {
                            Box(
                                modifier = Modifier
                                    .size(48.dp)
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(Color(0x22FFFFFF)),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(Icons.Rounded.Add, contentDescription = "Tambah", tint = Color.White)
                            }
                        }
                    }
                }
            }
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
            .width(78.dp)
            .fillMaxHeight()
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(vertical = 14.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = timeText,
                color = Color.White,
                fontWeight = FontWeight.Bold,
                fontSize = 16.sp
            )

            Column(
                verticalArrangement = Arrangement.spacedBy(14.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                DockIconButton(Icons.Rounded.Map, Color(0xFF38BDF8), onOpenMaps)
                DockIconButton(Icons.Rounded.PlayCircleFilled, Color(0xFFF87171), onOpenYoutube)
                DockIconButton(Icons.Rounded.MusicNote, Color(0xFF4ADE80), onOpenSpotify)
                DockIconButton(Icons.Rounded.Apps, Color.White, onOpenAllApps)
                DockIconButton(Icons.Rounded.Settings, Color(0xFF94A3B8), onOpenSettings)
            }

            // AI ORB GEMBUL BERDENYUT (ALA SIRI / CARPLAY)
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
                .size(50.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(Color(0x1FFFFFFF)),
            contentAlignment = Alignment.Center
        ) {
            Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(26.dp))
        }
    }
}

@Composable
fun AiOrbButton(active: Boolean, onClick: () -> Unit) {
    val inf = rememberInfiniteTransition(label = "orb")
    val pulse by inf.animateFloat(
        initialValue = 0.92f,
        targetValue = if (active) 1.16f else 1.02f,
        animationSpec = infiniteRepeatable(tween(if (active) 550 else 1500), RepeatMode.Reverse),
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
                .size(54.dp)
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
                    modifier = Modifier.size(24.dp)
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
    // Rotasi Piringan Album saat Musik / YouTube Berjalan
    val inf = rememberInfiniteTransition(label = "disc")
    val discAngle by inf.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(tween(12000, easing = LinearEasing)),
        label = "discAngle"
    )

    GlassCard(modifier = modifier) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(16.dp),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                // Piringan Sampul Album Berputar
                Box(
                    modifier = Modifier
                        .size(72.dp)
                        .rotate(if (isPlaying) discAngle else 0f)
                        .clip(CircleShape)
                        .background(Color(0xFF1E293B))
                        .border(2.dp, Color(0x5538BDF8), CircleShape),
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
                            modifier = Modifier.size(40.dp)
                        )
                    }
                    // Lubang tengah piringan vinyl
                    Box(
                        modifier = Modifier
                            .size(14.dp)
                            .clip(CircleShape)
                            .background(Color(0xFF090F22))
                    )
                }

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = title,
                        color = Color.White,
                        fontWeight = FontWeight.Bold,
                        fontSize = 16.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = artist,
                        color = Color(0xFF94A3B8),
                        fontSize = 13.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    // Audio Spectrum Visualizer Real-Time
                    AudioVisualizerBars(isPlaying = isPlaying)
                }
            }

            // Tombol Kontrol Media Membal (Spring)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically
            ) {
                SpringButton(onClick = onPrev) {
                    Icon(Icons.Rounded.SkipPrevious, null, tint = Color.White, modifier = Modifier.size(34.dp))
                }
                SpringButton(onClick = onPlayPause) {
                    Box(
                        modifier = Modifier
                            .size(52.dp)
                            .clip(CircleShape)
                            .background(Color.White),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                            contentDescription = null,
                            tint = Color(0xFF090F22),
                            modifier = Modifier.size(32.dp)
                        )
                    }
                }
                SpringButton(onClick = onNext) {
                    Icon(Icons.Rounded.SkipNext, null, tint = Color.White, modifier = Modifier.size(34.dp))
                }
            }
        }
    }
}

@Composable
fun AudioVisualizerBars(isPlaying: Boolean) {
    val inf = rememberInfiniteTransition(label = "viz")
    val barCount = 14
    val heights = (0 until barCount).map { idx ->
        inf.animateFloat(
            initialValue = 0.2f,
            targetValue = if (isPlaying) 1f else 0.22f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 320 + (idx % 5) * 90, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse
            ),
            label = "bar$idx"
        )
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(20.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.Bottom
    ) {
        heights.forEach { anim ->
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight(anim.value)
                    .clip(RoundedCornerShape(3.dp))
                    .background(
                        Brush.verticalGradient(
                            listOf(Color(0xFF38BDF8), Color(0xFF818CF8))
                        )
                    )
            )
        }
    }
}

@Composable
fun AiWaveMini(active: Boolean) {
    val inf = rememberInfiniteTransition(label = "aiWave")
    val scale by inf.animateFloat(
        initialValue = 0.5f,
        targetValue = if (active) 1.4f else 0.7f,
        animationSpec = infiniteRepeatable(tween(450), RepeatMode.Reverse),
        label = "aiWaveScale"
    )
    Box(
        modifier = Modifier
            .size(10.dp)
            .scale(scale)
            .clip(CircleShape)
            .background(if (active) Color(0xFF38BDF8) else Color(0xFF64748B))
    )
}

/**
 * Animasi Jalan 3D Perspektif + Speedometer Busur Neon + Radar Mobil
 */
@Composable
fun AnimatedCockpitRoad(speedKmh: Int, isNavigating: Boolean, modifier: Modifier = Modifier) {
    val inf = rememberInfiniteTransition(label = "road")
    val animSpeed = if (speedKmh > 0) (1200 - (speedKmh * 6).coerceAtMost(950)) else 2600
    val phase by inf.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(animSpeed, easing = LinearEasing)),
        label = "roadPhase"
    )
    val radarSweep by inf.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(tween(3500, easing = LinearEasing)),
        label = "radar"
    )

    Box(modifier = modifier) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height
            val cx = w / 2f
            val horizon = h * 0.44f

            // Langit & Aspal Gradien
            drawRect(
                brush = Brush.verticalGradient(
                    0.0f to Color(0xFF04091A),
                    0.44f to Color(0xFF0D2859),
                    1.0f to Color(0xFF050A18)
                )
            )

            // Cakrawala Glow
            drawLine(
                color = Color(0xAA38BDF8),
                start = Offset(0f, horizon),
                end = Offset(w, horizon),
                strokeWidth = 3f
            )

            // Garis Perspektif Jalan 3D
            for (i in -4..4) {
                val alpha = 1f - (kotlin.math.abs(i) / 5f)
                drawLine(
                    color = Color(0xFF38BDF8).copy(alpha = alpha * 0.55f),
                    start = Offset(cx, horizon),
                    end = Offset(cx + i * w * 0.24f, h),
                    strokeWidth = if (i == 0) 5f else 3f
                )
            }

            // Garis Melintang Bergerak (Efek Melaju Maju)
            for (i in 0..6) {
                val t = ((i + phase) / 7f)
                val y = horizon + (h - horizon) * (t * t)
                val halfSpan = w * t * 0.65f
                drawLine(
                    color = Color(0xFF38BDF8).copy(alpha = t * 0.7f),
                    start = Offset(cx - halfSpan, y),
                    end = Offset(cx + halfSpan, y),
                    strokeWidth = 2f + t * 3f
                )
            }

            // Radar Pulse di sekitar mobil
            val radarRadius = h * 0.26f
            val radAngle = radarSweep * (PI / 180.0)
            drawCircle(
                color = Color(0x2238BDF8),
                radius = radarRadius,
                center = Offset(cx, h * 0.76f),
                style = Stroke(width = 2f)
            )
            drawLine(
                color = Color(0x8838BDF8),
                start = Offset(cx, h * 0.76f),
                end = Offset(
                    cx + (cos(radAngle) * radarRadius).toFloat(),
                    h * 0.76f + (sin(radAngle) * radarRadius * 0.45f).toFloat()
                ),
                strokeWidth = 3f
            )

            // Siluet Mobil Futuristik + Lampu Rem Merah Neon
            val carW = w * 0.16f
            val carH = h * 0.11f
            val carTop = h * 0.72f
            drawRoundRect(
                color = Color(0xFF1E293B),
                topLeft = Offset(cx - carW / 2, carTop),
                size = androidx.compose.ui.geometry.Size(carW, carH),
                cornerRadius = androidx.compose.ui.geometry.CornerRadius(16f, 16f)
            )
            drawRoundRect(
                color = Color(0xFF38BDF8),
                topLeft = Offset(cx - carW / 2, carTop),
                size = androidx.compose.ui.geometry.Size(carW, carH),
                cornerRadius = androidx.compose.ui.geometry.CornerRadius(16f, 16f),
                style = Stroke(width = 3f)
            )
            // Lampu LED Belakang
            drawRect(
                color = Color(0xFFEF4444),
                topLeft = Offset(cx - carW * 0.42f, carTop + carH * 0.35f),
                size = androidx.compose.ui.geometry.Size(carW * 0.24f, 6f)
            )
            drawRect(
                color = Color(0xFFEF4444),
                topLeft = Offset(cx + carW * 0.18f, carTop + carH * 0.35f),
                size = androidx.compose.ui.geometry.Size(carW * 0.24f, 6f)
            )

            // Busur Speedometer Digital di Bagian Atas
            val arcSize = h * 0.34f
            val arcTopLeft = Offset(cx - arcSize / 2, h * 0.08f)
            drawArc(
                color = Color(0x33FFFFFF),
                startAngle = 150f,
                sweepAngle = 240f,
                useCenter = false,
                topLeft = arcTopLeft,
                size = androidx.compose.ui.geometry.Size(arcSize, arcSize),
                style = Stroke(width = 12f, cap = StrokeCap.Round)
            )
            val sweep = 240f * (speedKmh / 180f).coerceIn(0.03f, 1f)
            drawArc(
                brush = Brush.horizontalGradient(listOf(Color(0xFF38BDF8), Color(0xFF818CF8))),
                startAngle = 150f,
                sweepAngle = sweep,
                useCenter = false,
                topLeft = arcTopLeft,
                size = androidx.compose.ui.geometry.Size(arcSize, arcSize),
                style = Stroke(width = 12f, cap = StrokeCap.Round)
            )
        }

        // Angka Speedometer di Tengah Busur
        Column(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = 42.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = "$speedKmh",
                color = Color.White,
                fontSize = 44.sp,
                fontWeight = FontWeight.ExtraBold
            )
            Text(
                text = "KM/JAM",
                color = Color(0xFF38BDF8),
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 1.5.sp
            )
        }
    }
}

@Composable
fun UsbCameraPreview(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val lifecycleOwner = androidx.compose.ui.platform.LocalLifecycleOwner.current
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
            .clip(RoundedCornerShape(26.dp))
            .background(Color(0x990D162C))
            .border(
                width = 1.dp,
                brush = Brush.verticalGradient(
                    listOf(Color(0x44FFFFFF), Color(0x11FFFFFF))
                ),
                shape = RoundedCornerShape(26.dp)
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
