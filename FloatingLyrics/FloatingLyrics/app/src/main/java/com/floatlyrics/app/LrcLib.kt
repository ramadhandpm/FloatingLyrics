package com.floatlyrics.app

import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

data class LrcLine(val timeMs: Long, val text: String)

object LrcLib {
    private const val BASE = "https://lrclib.net/api"
    private val TS = Regex("""\[(\d{1,3}):(\d{2})(?:[.:](\d{1,3}))?\]""")

    /** Balikin lirik bersinkron (LRC), atau null kalau nggak ketemu / error jaringan. */
    fun fetch(title: String, artist: String, durationSec: Long): List<LrcLine>? {
        try {
            val url = StringBuilder("$BASE/get?track_name=${enc(title)}&artist_name=${enc(artist)}")
            if (durationSec > 0) url.append("&duration=$durationSec")
            httpGet(url.toString())?.let { body ->
                synced(JSONObject(body))?.let { return parse(it) }
            }

            // cadangan: cari bebas
            httpGet("$BASE/search?track_name=${enc(title)}&artist_name=${enc(artist)}")?.let { body ->
                val arr = JSONArray(body)
                for (i in 0 until arr.length()) {
                    synced(arr.getJSONObject(i))?.let { return parse(it) }
                }
            }
        } catch (e: Exception) {
            // jaringan putus / JSON aneh -> anggap nggak ketemu
        }
        return null
    }

    private fun synced(o: JSONObject): String? {
        if (o.isNull("syncedLyrics")) return null
        return o.getString("syncedLyrics").takeIf { it.isNotBlank() }
    }

    fun parse(lrc: String): List<LrcLine> {
        val out = ArrayList<LrcLine>()
        for (raw in lrc.lines()) {
            val matches = TS.findAll(raw).toList()
            if (matches.isEmpty()) continue
            val text = raw.substring(matches.last().range.last + 1).trim()
            for (m in matches) {
                val min = m.groupValues[1].toLong()
                val sec = m.groupValues[2].toLong()
                val frac = m.groupValues[3]
                val ms = when (frac.length) {
                    0 -> 0L
                    1 -> frac.toLong() * 100
                    2 -> frac.toLong() * 10
                    else -> frac.take(3).toLong()
                }
                out.add(LrcLine(min * 60_000 + sec * 1_000 + ms, text))
            }
        }
        out.sortBy { it.timeMs }
        return out
    }

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

    private fun httpGet(url: String): String? {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 8000
            c.readTimeout = 8000
            c.setRequestProperty("User-Agent", "FloatingLyrics/1.0 (personal project)")
            if (c.responseCode != 200) return null
            return c.inputStream.bufferedReader().use { it.readText() }
        } finally {
            c.disconnect()
        }
    }
}
