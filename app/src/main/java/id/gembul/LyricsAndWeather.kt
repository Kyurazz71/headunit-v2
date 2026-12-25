package id.gembul

import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

data class LyricLine(val timeMs: Long, val text: String)

data class LyricsResult(
    val lines: List<LyricLine> = emptyList(),
    val isSynced: Boolean = false,
    val statusMessage: String = "Menunggu lagu..."
)

object LyricsFetcher {
    private val cache = mutableMapOf<String, LyricsResult>()

    fun cleanTitle(rawTitle: String): String {
        return rawTitle
            .replace(Regex("\([^)]*\)"), "")
            .replace(Regex("\[[^\]]*\]"), "")
            .replace(Regex("(?i)\b(official|music|video|lyric|lyrics|audio|hd|4k|mv|ft\.?|feat\.?)\b.*"), "")
            .replace(Regex("\s+"), " ")
            .trim()
    }

    fun cleanArtist(rawArtist: String): String {
        return rawArtist
            .replace(Regex("(?i)\s*-\s*topic$"), "")
            .replace(Regex("(?i)\b(official|vevo|channel)\b"), "")
            .replace(Regex("\s+"), " ")
            .trim()
    }

    fun fetchLyrics(rawTitle: String, rawArtist: String): LyricsResult {
        val title = cleanTitle(rawTitle)
        val artist = cleanArtist(rawArtist)
        if (title.isBlank() || title == "Tidak ada media aktif") {
            return LyricsResult(statusMessage = "Putar lagu di Spotify atau YouTube")
        }

        val key = "${title.lowercase()}|${artist.lowercase()}"
        cache[key]?.let { return it }

        // 1. Try exact/get endpoint
        val exact = queryLrcLib(
            "https://lrclib.net/api/get?track_name=${enc(title)}&artist_name=${enc(artist)}"
        )
        if (exact != null && exact.lines.isNotEmpty()) {
            cache[key] = exact
            return exact
        }

        // 2. Fallback to search endpoint (handles YouTube titles like "Artist - Title")
        val searchQuery = if (artist.isNotBlank() && !artist.contains("Putar musik", true)) {
            "$artist $title"
        } else {
            title
        }
        val searched = searchLrcLib("https://lrclib.net/api/search?q=${enc(searchQuery)}")
        if (searched != null && searched.lines.isNotEmpty()) {
            cache[key] = searched
            return searched
        }

        val emptyRes = LyricsResult(statusMessage = "Lirik tidak ditemukan untuk "$title"")
        cache[key] = emptyRes
        return emptyRes
    }

    private fun queryLrcLib(urlStr: String): LyricsResult? {
        return runCatching {
            val jsonStr = httpGet(urlStr) ?: return null
            parseTrackJson(JSONObject(jsonStr))
        }.getOrNull()
    }

    private fun searchLrcLib(urlStr: String): LyricsResult? {
        return runCatching {
            val jsonStr = httpGet(urlStr) ?: return null
            val arr = org.json.JSONArray(jsonStr)
            if (arr.length() == 0) return null
            // Prefer item with syncedLyrics
            for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
                if (!obj.optString("syncedLyrics").isNullOrBlank()) {
                    return parseTrackJson(obj)
                }
            }
            parseTrackJson(arr.getJSONObject(0))
        }.getOrNull()
    }

    private fun parseTrackJson(obj: JSONObject): LyricsResult? {
        val synced = obj.optString("syncedLyrics", "")
        if (synced.isNotBlank() && synced != "null") {
            val parsed = parseLrc(synced)
            if (parsed.isNotEmpty()) {
                return LyricsResult(lines = parsed, isSynced = true, statusMessage = "")
            }
        }
        val plain = obj.optString("plainLyrics", "")
        if (plain.isNotBlank() && plain != "null") {
            val lines = plain.lines()
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .mapIndexed { idx, line -> LyricLine(idx * 4000L, line) }
            if (lines.isNotEmpty()) {
                return LyricsResult(lines = lines, isSynced = false, statusMessage = "")
            }
        }
        return null
    }

    private fun parseLrc(lrc: String): List<LyricLine> {
        val regex = Regex("\[(\d{2}):(\d{2})\.(\d{2,3})\](.*)")
        val result = mutableListOf<LyricLine>()
        for (rawLine in lrc.lines()) {
            val m = regex.find(rawLine.trim()) ?: continue
            val min = m.groupValues[1].toLongOrNull() ?: 0L
            val sec = m.groupValues[2].toLongOrNull() ?: 0L
            val msPart = m.groupValues[3]
            val ms = if (msPart.length == 2) (msPart.toLongOrNull() ?: 0L) * 10L else (msPart.toLongOrNull() ?: 0L)
            val lyricText = m.groupValues[4].trim()
            if (lyricText.isNotEmpty()) {
                result.add(LyricLine(min * 60_000L + sec * 1000L + ms, lyricText))
            }
        }
        return result.sortedBy { it.timeMs }
    }

    private fun httpGet(urlStr: String): String? {
        val con = URL(urlStr).openConnection() as HttpURLConnection
        con.setRequestProperty("User-Agent", "GembulCarPlay/4.0 (Android)")
        con.connectTimeout = 6000
        con.readTimeout = 6000
        return if (con.responseCode == 200) {
            con.inputStream.bufferedReader().readText()
        } else null
    }

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")
}

object WeatherFetcher {
    fun fetchWeather(lat: Double, lon: Double): String? {
        return runCatching {
            val url = URL("https://api.open-meteo.com/v1/forecast?latitude=$lat&longitude=$lon&current_weather=true")
            val con = url.openConnection() as HttpURLConnection
            con.connectTimeout = 6000
            con.readTimeout = 6000
            if (con.responseCode != 200) return null
            val root = JSONObject(con.inputStream.bufferedReader().readText())
            val cw = root.getJSONObject("current_weather")
            val temp = cw.getDouble("temperature").toInt()
            val code = cw.getInt("weathercode")
            val desc = when (code) {
                0 -> "Cerah"
                1, 2 -> "Cerah Berawan"
                3 -> "Berawan"
                45, 48 -> "Berkabut"
                51, 53, 55, 61, 63, 65, 80, 81, 82 -> "Hujan"
                95, 96, 99 -> "Badai Petir"
                else -> "Cerah"
            }
            "${temp}°C • $desc"
        }.getOrNull()
    }
}
