package id.gembul

import android.Manifest.permission.RECORD_AUDIO
import android.app.*
import android.accessibilityservice.AccessibilityService
import android.content.*
import android.graphics.*
import android.media.*
import android.net.Uri
import android.os.*
import android.provider.MediaStore
import android.provider.Settings
import android.speech.*
import android.speech.tts.*
import android.view.*
import android.widget.*
import java.util.Locale
import java.util.Date
import java.text.SimpleDateFormat
import java.net.URL
import java.net.URLEncoder
import android.graphics.drawable.GradientDrawable
import android.content.res.Configuration
import android.location.*
import android.media.session.*
import androidx.activity.ComponentActivity
import androidx.camera.core.*
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.camera.camera2.interop.Camera2CameraInfo
import android.hardware.camera2.CameraCharacteristics

class MainActivity : ComponentActivity() {
    private val main = Handler(Looper.getMainLooper())
    private val prefs by lazy { getSharedPreferences("gembul", MODE_PRIVATE) }
    private val slots = linkedMapOf(
        "maps" to "com.google.android.apps.maps",
        "youtube" to "com.google.android.youtube",
        "spotify" to "com.spotify.music")
    private lateinit var status: TextView
    private lateinit var clock: TextClock
    private var tts: TextToSpeech? = null
    private var ear: SpeechRecognizer? = null
    private var visible = false
    private var standby = true
    private var awake = false
    private var speaking = false
    private val listenLater = Runnable { listen() }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        build()
        tts = TextToSpeech(this) {
            if (it != TextToSpeech.SUCCESS) return@TextToSpeech
            tts?.language = Locale("id", "ID")
            tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(id: String?) {}
                override fun onDone(id: String?) { main.post { speaking = false; listen() } }
                @Deprecated("Deprecated in Java")
                override fun onError(id: String?) { onDone(id) }
            })
            say(listOf("Halo Bos! Sabuk dulu, baru gaya.", "Gembul siap, Bos. Gas pelan-pelan.").random())
        }
        requestPermissions(arrayOf(RECORD_AUDIO, "android.permission.CAMERA", "android.permission.ACCESS_FINE_LOCATION", "android.permission.ACCESS_COARSE_LOCATION"), 1)
        tick.run()
    }

    private lateinit var road: Road
    private lateinit var date: TextView
    private lateinit var song: TextView
    private lateinit var art: ImageView
    private lateinit var video: PreviewView
    private var speed = 0
    private var gps = false

    private fun dp(n: Int) = (n * resources.displayMetrics.density).toInt()
    private fun bg(a: Int, b: Int) = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(a, b)).apply { cornerRadius = dp(18).toFloat() }
    private fun box(vertical: Boolean) = LinearLayout(this).apply {
        orientation = if (vertical) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER; background = bg(0xFF15408A.toInt(), 0xFF0A1B45.toInt()); setPadding(dp(8), dp(8), dp(8), dp(8))
    }
    private fun label(t: String, size: Float) = TextView(this).apply { text = t; textSize = size; setTextColor(Color.WHITE); gravity = Gravity.CENTER }
    private fun icon(t: String, size: Float, f: () -> Unit) = label(t, size).apply { setPadding(dp(14), dp(8), dp(14), dp(8)); setOnClickListener { f() } }
    private fun lp(w: Int, h: Int, weight: Float = 0f) = LinearLayout.LayoutParams(w, h, weight).apply { setMargins(dp(5), dp(5), dp(5), dp(5)) }

    private fun build() {
        val c = resources.configuration
        val wide = c.screenWidthDp > c.screenHeightDp * 1.25
        val side = box(!wide.not())
        val items = listOf<Pair<String, () -> Unit>>(
            "📍" to { open("maps") }, "🎙" to { talk() }, "▦" to { allApps { launchPkg(it) } },
            "♫" to { open("spotify") }, "⚙" to { settings() })
        items.forEach { (t, f) -> side.addView(icon(t, 26f, f), LinearLayout.LayoutParams(if (wide) -1 else 0, if (wide) 0 else -2, 1f)) }

        val hero = FrameLayout(this)
        road = Road(this); road.speed = speed
        video = PreviewView(this).apply { implementationMode = PreviewView.ImplementationMode.COMPATIBLE; visibility = View.GONE }
        hero.addView(road); hero.addView(video)

        val time = box(true)
        clock = TextClock(this).apply { format24Hour = "HH:mm"; format12Hour = "HH:mm"; gravity = Gravity.CENTER
            setOnClickListener { prefs.edit().putInt("style", (prefs.getInt("style", 0) + 1) % 3).apply(); styleClock() } }
        date = label("", 15f); status = label("Bilang: Halo Gembul", 15f)
        time.addView(clock); time.addView(date); time.addView(status)

        val music = box(false)
        art = ImageView(this)
        val info = box(true).apply { background = null }
        song = label("Belum ada musik", 16f).apply { maxLines = 2 }
        val keys = LinearLayout(this).apply { gravity = Gravity.CENTER }
        keys.addView(icon("⏮", 24f) { mediaKey(KeyEvent.KEYCODE_MEDIA_PREVIOUS) })
        keys.addView(icon("⏯", 28f) { mediaKey(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE) })
        keys.addView(icon("⏭", 24f) { mediaKey(KeyEvent.KEYCODE_MEDIA_NEXT) })
        info.addView(song); info.addView(keys)
        music.addView(info, lp(0, -2, 1f)); music.addView(art, lp(dp(72), dp(72)))

        val shelf = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        val extra = prefs.getStringSet("extra", emptySet())!!
        (slots.keys.map { pkg(it) } + extra).forEach { p ->
            val info2 = runCatching { packageManager.getApplicationInfo(p, 0) }.getOrNull() ?: return@forEach
            val item = box(true).apply { background = null; setOnClickListener { launchPkg(p) } }
            item.addView(ImageView(this).apply { setImageDrawable(packageManager.getApplicationIcon(info2)) }, dp(52), dp(52))
            item.addView(label(packageManager.getApplicationLabel(info2).toString(), 12f).apply { maxLines = 1 }, dp(72), -2)
            shelf.addView(item)
        }
        shelf.addView(icon("＋", 30f) { allApps { p -> prefs.edit().putStringSet("extra", extra + p).apply(); build() } })
        shelf.addView(icon("⧉", 30f) { duo() })
        val apps = box(false)
        apps.addView(HorizontalScrollView(this).apply { addView(shelf) })

        val root = LinearLayout(this).apply { setPadding(dp(6), dp(6), dp(6), dp(6)); fitsSystemWindows = true
            background = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(0xFF07102B.toInt(), 0xFF0B2A63.toInt(), 0xFF050814.toInt())) }
        val body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        if (wide) {
            val top = LinearLayout(this); val bottom = LinearLayout(this)
            top.addView(hero, lp(0, -1, 2f)); top.addView(time, lp(0, -1, 1f))
            bottom.addView(music, lp(0, -1, 1f)); bottom.addView(apps, lp(0, -1, 1f))
            body.addView(top, LinearLayout.LayoutParams(-1, 0, 1.7f)); body.addView(bottom, LinearLayout.LayoutParams(-1, 0, 1f))
            root.addView(side, lp(dp(68), -1)); root.addView(body, LinearLayout.LayoutParams(0, -1, 1f))
            setContentView(root)
        } else {
            body.addView(hero, lp(-1, dp(210))); body.addView(time, lp(-1, -2)); body.addView(music, lp(-1, -2))
            body.addView(apps, lp(-1, -2)); body.addView(side, lp(-1, -2))
            root.addView(ScrollView(this).apply { addView(body) })
            setContentView(root)
        }
        styleClock()
        camera()
    }

    private fun styleClock() {
        val s = prefs.getInt("style", 0)
        clock.textSize = listOf(56f, 48f, 52f)[s]
        clock.setTextColor(listOf(Color.WHITE, Color.CYAN, Color.rgb(255, 160, 60))[s])
        clock.typeface = listOf(Typeface.DEFAULT_BOLD, Typeface.MONOSPACE, Typeface.SERIF)[s]
    }

    override fun onConfigurationChanged(n: Configuration) { super.onConfigurationChanged(n); build() }

    private val tick: Runnable = object : Runnable {
        override fun run() {
            date.text = SimpleDateFormat("EEEE, d MMM yyyy", Locale("id", "ID")).format(Date())
            val m = runCatching { getSystemService(MediaSessionManager::class.java)
                .getActiveSessions(ComponentName(this@MainActivity, Media::class.java)).firstOrNull()?.metadata }.getOrNull()
            if (m != null) {
                song.text = "${m.getString(MediaMetadata.METADATA_KEY_TITLE) ?: ""}\n${m.getString(MediaMetadata.METADATA_KEY_ARTIST) ?: ""}"
                art.setImageBitmap(m.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART) ?: m.getBitmap(MediaMetadata.METADATA_KEY_ART))
            }
            main.postDelayed(this, 1000)
        }
    }

    private fun startGps() {
        if (gps || checkSelfPermission("android.permission.ACCESS_FINE_LOCATION") != 0) return
        val l = getSystemService(LocationManager::class.java)
        if (LocationManager.GPS_PROVIDER !in l.allProviders) return
        l.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000L, 0f, LocationListener { speed = (it.speed * 3.6f).toInt(); road.speed = speed })
        gps = true
    }

    private fun camera() {
        if (checkSelfPermission("android.permission.CAMERA") != 0) return
        val f = ProcessCameraProvider.getInstance(this)
        f.addListener({
            runCatching {
                val p = f.get(); p.unbindAll()
                if (!prefs.getBoolean("cam", false)) return@runCatching
                val usb = p.availableCameraInfos.firstOrNull { Camera2CameraInfo.from(it)
                    .getCameraCharacteristic(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_EXTERNAL }
                if (usb == null) { status.text = "Kamera USB tidak terdeteksi"; return@runCatching }
                video.visibility = View.VISIBLE
                val v = Preview.Builder().build().also { it.setSurfaceProvider(video.surfaceProvider) }
                p.bindToLifecycle(this, CameraSelector.Builder().addCameraFilter { l -> l.filter { it == usb } }.build(), v)
            }.onFailure { status.text = "Kamera gagal dibuka" }
        }, mainExecutor)
    }

    private fun talk() { standby = true; awake = true; say("Iya Bos?") }

    private fun settings() {
        val items = arrayOf("Kamera: nyalakan/matikan", "Gembul siaga: nyalakan/matikan", "Pilih aplikasi YouTube",
            "Izin judul & sampul musik", "Izin mode 2 aplikasi (aksesibilitas)")
        AlertDialog.Builder(this).setTitle("Pengaturan").setItems(items) { _, n ->
            when (n) {
                0 -> { prefs.edit().putBoolean("cam", !prefs.getBoolean("cam", false)).apply(); build() }
                1 -> { standby = !standby; ear?.cancel(); status.text = if (standby) "Bilang: Halo Gembul" else "Gembul tidur"; listen() }
                2 -> pick("youtube")
                3 -> startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
                4 -> startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            }
        }.show()
    }

    override fun onStart(id: String?) {}
                override fun onDone(id: String?) { main.post { speaking = false; listen() } }
                @Deprecated("Deprecated in Java")
                override fun onError(id: String?) { onDone(id) }
            })
            say(listOf("Halo Bos! Sabuk dulu, baru gaya.", "Gembul siap, Bos. Gas pelan-pelan.").random())
        }
        requestPermissions(arrayOf(RECORD_AUDIO, "android.permission.CAMERA", "android.permission.ACCESS_FINE_LOCATION", "android.permission.ACCESS_COARSE_LOCATION"), 1)
        tick.run()
    }

    private fun styleClock() {
        val s = prefs.getInt("style", 0)
        clock.textSize = listOf(110f, 96f, 88f)[s]
        clock.setTextColor(listOf(Color.CYAN, Color.rgb(255, 120, 40), Color.WHITE)[s])
        clock.typeface = listOf(Typeface.create("sans-serif-thin", Typeface.NORMAL), Typeface.MONOSPACE, Typeface.SERIF)[s]
    }

    override fun onStart() { super.onStart(); visible = true; startGps(); stopService(Intent(this, Bubble::class.java)); listen() }
    override fun onStop() { visible = false; awake = false; ear?.cancel(); super.onStop() }
    override fun onDestroy() { main.removeCallbacks(listenLater); main.removeCallbacks(tick); ear?.destroy(); tts?.shutdown(); super.onDestroy() }
    override fun onRequestPermissionsResult(c: Int, p: Array<out String>, r: IntArray) { super.onRequestPermissionsResult(c, p, r); listen(); startGps(); camera() }

    private fun say(text: String) {
        status.text = text
        speaking = true
        ear?.cancel()
        if (tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "g") != TextToSpeech.SUCCESS) speaking = false
    }

    private fun listen() {
        main.removeCallbacks(listenLater)
        if (!visible || !standby || speaking || checkSelfPermission(RECORD_AUDIO) != 0) return
        if (!SpeechRecognizer.isRecognitionAvailable(this)) { status.text = "Pengenal suara belum tersedia"; return }
        if (ear == null) ear = SpeechRecognizer.createSpeechRecognizer(this).apply {
            setRecognitionListener(object : RecognitionListener {
                override fun onResults(r: Bundle) {
                    r.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.let { heard(it.lowercase()) }
                    retry()
                }
                override fun onError(e: Int) { retry() }
                override fun onReadyForSpeech(p: Bundle?) {}
                override fun onBeginningOfSpeech() {}
                override fun onRmsChanged(v: Float) {}
                override fun onBufferReceived(b: ByteArray?) {}
                override fun onEndOfSpeech() {}
                override fun onPartialResults(p: Bundle?) {}
                override fun onEvent(t: Int, p: Bundle?) {}
            })
        }
        ear?.startListening(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE, "id-ID"))
    }
    private fun retry() { main.removeCallbacks(listenLater); main.postDelayed(listenLater, 800) }

    private fun heard(text: String) {
        var cmd = text
        if (!awake) {
            val wake = Regex("(halo|hallo|hai) (gembul|gembel|kembul)").find(text) ?: return
            cmd = text.substring(wake.range.last + 1).trim()
            if (cmd.isEmpty()) { awake = true; say(listOf("Hadir, Bos!", "Iya Bos? Gembul nyimak.").random()); return }
        }
        awake = false
        command(cmd)
    }

    private fun command(c: String) {
        fun after(vararg words: String) = words.firstOrNull { it in c }?.let { c.substringAfter(it).trim() }?.takeIf { it.isNotEmpty() }
        val place = after("arahkan aku ke ", "arahkan ke ", "antar aku ke ", "antar ke ", "aku mau ke ")
        val find = after("carikan ", "cari ")
        val song = after("putarkan musik ", "putarkan lagu ", "putar musik ", "putar lagu ", "putar ")
        when {
            "lagu berikut" in c || "next" in c || "ganti lagu" in c -> { mediaKey(KeyEvent.KEYCODE_MEDIA_NEXT); say("Oke, skip!") }
            "lagu sebelum" in c -> { mediaKey(KeyEvent.KEYCODE_MEDIA_PREVIOUS); say("Mundur satu, Bos.") }
            "pause" in c || "stop" in c -> { mediaKey(KeyEvent.KEYCODE_MEDIA_PAUSE); say("Sst, diam dulu.") }
            place != null -> { view("google.navigation:q=" + Uri.encode(place), "maps"); say("Gas ke $place! Gembul ikut.") }
            find != null -> { view("geo:0,0?q=" + Uri.encode(find), "maps"); say("Gembul cariin $find.") }
            song != null -> {
                val key = if ("spotify" in c) "spotify" else "youtube"
                val q = song.replace(Regex("\\b(di|buka|youtube|spotify|musik|lagu|dong)\\b"), " ").trim()
                when {
                    q.isEmpty() -> { open(key); say("Dibuka, Bos!") }
                    key == "spotify" -> { launch(Intent(MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH).setPackage(pkg(key)).putExtra(SearchManager.QUERY, q)); say("Siap, Spotify!") }
                    else -> { playYoutube(q); say("Siap, Gembul cariin $q.") }
                }
            }
            slots.keys.any { it in c } -> { open(slots.keys.first { it in c }); say("Dibuka, Bos!") }
            else -> say("Hah? Ulangi dong, Bos.")
        }
    }

    private fun pkg(key: String) = prefs.getString(key, slots[key])!!
    private fun appIntent(key: String) = packageManager.getLaunchIntentForPackage(pkg(key))
    private fun view(uri: String, key: String) = launch(Intent(Intent.ACTION_VIEW, Uri.parse(uri)).setPackage(pkg(key)))
    private fun open(key: String) {
        appIntent(key)?.let { launch(it) } ?: run { pick(key) }
    }
    private fun launch(i: Intent) {
        try { startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_LAUNCH_ADJACENT)) }
        catch (e: Exception) { Toast.makeText(this, "Aplikasi tidak bisa menerima perintah ini", Toast.LENGTH_LONG).show() }
    }

    // Cari video pertama, lalu buka tautan tontonnya (bukan tautan pencarian)
    private fun playYoutube(q: String) {
        Thread {
            val id = runCatching {
                val con = URL("https://www.youtube.com/results?search_query=" + URLEncoder.encode(q, "UTF-8")).openConnection()
                con.setRequestProperty("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64)")
                con.connectTimeout = 8000; con.readTimeout = 8000
                Regex("\"videoId\":\"([\\w-]{11})\"").find(con.getInputStream().bufferedReader().readText())?.groupValues?.get(1)
            }.getOrNull()
            main.post { if (id != null) view("https://www.youtube.com/watch?v=$id", "youtube") else open("youtube") }
        }.start()
    }

    private fun launchPkg(p: String) { packageManager.getLaunchIntentForPackage(p)?.let { launch(it) } }

    private fun duo() {
        val s = Split.me ?: run { say("Aktifkan dulu aksesibilitas Gembul, Bos."); startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)); return }
        val first = appIntent("maps") ?: return pick("maps")
        val second = appIntent("youtube") ?: return pick("youtube")
        val h = Handler(Looper.getMainLooper())
        s.startActivity(first.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        h.postDelayed({ s.performGlobalAction(AccessibilityService.GLOBAL_ACTION_TOGGLE_SPLIT_SCREEN) }, 2000)
        h.postDelayed({ s.startActivity(second.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_LAUNCH_ADJACENT)) }, 3500)
    }

    private fun allApps(done: (String) -> Unit) {
        val q = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val list = packageManager.queryIntentActivities(q, 0)
            .map { it.loadLabel(packageManager).toString() to it.activityInfo.packageName }.sortedBy { it.first.lowercase() }
        AlertDialog.Builder(this).setTitle("Pilih aplikasi")
            .setItems(list.map { it.first }.toTypedArray()) { _, n -> done(list[n].second) }.show()
    }

    private fun pick(key: String) = allApps { prefs.edit().putString(key, it).apply(); build() }
}
