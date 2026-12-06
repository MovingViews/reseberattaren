package se.reseberattaren.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

object Http {
    // Wikimedia kräver en beskrivande User-Agent.
    private const val USER_AGENT = "Reseberattaren/0.1 (Android travel narrator app)"

    fun enc(s: String): String = URLEncoder.encode(s, "UTF-8")

    suspend fun getJson(url: String, accept: String = "application/json"): JSONObject =
        withContext(Dispatchers.IO) {
            val conn = URL(url).openConnection() as HttpURLConnection
            try {
                conn.connectTimeout = 15_000
                conn.readTimeout = 30_000
                conn.setRequestProperty("User-Agent", USER_AGENT)
                conn.setRequestProperty("Accept", accept)
                val code = conn.responseCode
                if (code !in 200..299) {
                    throw java.io.IOException("HTTP $code från ${URL(url).host}")
                }
                val body = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                JSONObject(body)
            } finally {
                conn.disconnect()
            }
        }
}
