package pt.fullsix.btcwhale.core

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * fetch with timeout/retry + bounded-concurrency pool — port of src/http.js.
 * 429/5xx are retried with backoff; other 4xx are fatal (retrying won't help).
 */
object Http {

    // A plain browser UA: some sources (e.g. Farside behind Cloudflare) reject anything that looks like a bot.
    private const val UA =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36"

    class HttpException(val code: Int, url: String) : Exception("HTTP $code for $url") {
        val fatal: Boolean get() = code in 400..499 && code != 429
    }

    suspend fun fetchText(
        url: String,
        headers: Map<String, String> = emptyMap(),
        timeoutMs: Int = 15_000,
        retries: Int = 2,
        method: String = "GET",
        body: String? = null,
    ): String = withContext(Dispatchers.IO) {
        var lastErr: Exception? = null
        for (attempt in 0..retries) {
            var conn: HttpURLConnection? = null
            try {
                conn = URL(url).openConnection() as HttpURLConnection
                conn.connectTimeout = timeoutMs
                conn.readTimeout = timeoutMs
                conn.requestMethod = method
                conn.instanceFollowRedirects = true
                conn.setRequestProperty("User-Agent", UA)
                conn.setRequestProperty("Accept", "application/json, text/html;q=0.9, */*;q=0.8")
                conn.setRequestProperty("Accept-Language", "en-US,en;q=0.9")
                for ((k, v) in headers) conn.setRequestProperty(k, v)
                if (body != null) {
                    conn.doOutput = true
                    conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
                }
                val code = conn.responseCode
                if (code !in 200..299) throw HttpException(code, url)
                return@withContext conn.inputStream.bufferedReader().use { it.readText() }
            } catch (e: Exception) {
                lastErr = e
                val fatal = (e as? HttpException)?.fatal == true
                if (fatal || attempt == retries) break
                delay(800L * (attempt + 1))
            } finally {
                conn?.disconnect()
            }
        }
        throw lastErr ?: Exception("request failed: $url")
    }

    /**
     * Stream the response body through [block] without buffering it in memory —
     * used for multi-megabyte payloads like blockchain.info raw blocks.
     */
    suspend fun <T> fetchReader(
        url: String,
        headers: Map<String, String> = emptyMap(),
        timeoutMs: Int = 15_000,
        retries: Int = 2,
        block: (java.io.Reader) -> T,
    ): T = withContext(Dispatchers.IO) {
        var lastErr: Exception? = null
        for (attempt in 0..retries) {
            var conn: HttpURLConnection? = null
            try {
                conn = URL(url).openConnection() as HttpURLConnection
                conn.connectTimeout = timeoutMs
                conn.readTimeout = timeoutMs
                conn.instanceFollowRedirects = true
                conn.setRequestProperty("User-Agent", UA)
                conn.setRequestProperty("Accept", "application/json")
                for ((k, v) in headers) conn.setRequestProperty(k, v)
                val code = conn.responseCode
                if (code !in 200..299) throw HttpException(code, url)
                return@withContext conn.inputStream.bufferedReader().use { block(it) }
            } catch (e: Exception) {
                lastErr = e
                val fatal = (e as? HttpException)?.fatal == true
                if (fatal || attempt == retries) break
                delay(800L * (attempt + 1))
            } finally {
                conn?.disconnect()
            }
        }
        throw lastErr ?: Exception("request failed: $url")
    }

    suspend fun fetchJson(
        url: String,
        headers: Map<String, String> = emptyMap(),
        timeoutMs: Int = 15_000,
        retries: Int = 2,
    ): JSONObject = JSONObject(fetchText(url, headers, timeoutMs, retries))

    suspend fun fetchJsonArray(
        url: String,
        headers: Map<String, String> = emptyMap(),
        timeoutMs: Int = 15_000,
        retries: Int = 2,
    ): JSONArray = JSONArray(fetchText(url, headers, timeoutMs, retries))

    /** Run async tasks with bounded concurrency (used for per-tx detail lookups). */
    suspend fun <T, R> pool(items: List<T>, limit: Int, fn: suspend (T) -> R): List<Result<R>> =
        coroutineScope {
            val sem = Semaphore(limit)
            items.map { item ->
                async { sem.withPermit { runCatching { fn(item) } } }
            }.awaitAll()
        }
}
