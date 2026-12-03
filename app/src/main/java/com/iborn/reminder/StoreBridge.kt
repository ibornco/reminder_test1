package com.iborn.reminder

import android.app.Activity
import android.webkit.JavascriptInterface
import org.json.JSONObject
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

/**
 * Small HTTPS bridge used by the local WebView to talk to the store API.
 *
 * The page is loaded from file:///android_asset, so a normal fetch() would be
 * blocked as a cross-origin request. This bridge keeps the same JSON contract
 * and only allows HTTPS, so tokens never travel in clear text.
 */
class StoreBridge(
    private val activity: Activity,
    private val emit: (String) -> Unit
) {
    private val pool = Executors.newFixedThreadPool(3)
    private val maxBodyChars = 4 * 1024 * 1024

    @JavascriptInterface
    fun request(
        id: String,
        method: String,
        url: String,
        body: String?,
        token: String?,
        storeCode: String?,
        encodedStoreName: String?
    ) {
        pool.execute {
            var status = 0
            var payload = ""
            try {
                val parsed = URL(url)
                require(parsed.protocol.equals("https", ignoreCase = true)) { "https_required" }
                val conn = parsed.openConnection() as HttpURLConnection
                conn.requestMethod = method.uppercase()
                conn.connectTimeout = 15_000
                conn.readTimeout = 25_000
                conn.instanceFollowRedirects = false
                conn.setRequestProperty("Accept", "application/json")
                conn.setRequestProperty("User-Agent", "Reminder-Android/3.0.1")
                if (!token.isNullOrBlank()) {
                    conn.setRequestProperty("Authorization", "Bearer $token")
                }
                val code = storeCode?.trim() ?: ""
                if (code.isNotEmpty()) {
                    conn.setRequestProperty("X-Store-Code", code)
                }
                val name = encodedStoreName?.trim() ?: ""
                if (name.isNotEmpty()) {
                    conn.setRequestProperty("X-Store-Name", name)
                }
                if (body != null) {
                    conn.doOutput = true
                    conn.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                    conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
                }
                status = conn.responseCode
                val stream: InputStream? =
                    if (status in 200..299) conn.inputStream else conn.errorStream
                payload = stream?.bufferedReader(Charsets.UTF_8)?.use { reader ->
                    val out = StringBuilder()
                    val buffer = CharArray(8192)
                    var read: Int
                    while (reader.read(buffer).also { read = it } != -1 && out.length < maxBodyChars) {
                        out.append(buffer, 0, read)
                    }
                    out.toString()
                } ?: ""
                conn.disconnect()
            } catch (e: Exception) {
                status = 0
                payload = JSONObject()
                    .put("error", e.message ?: "network_error")
                    .toString()
            }
            val script = "window.onStoreResponse&&window.onStoreResponse(" +
                JSONObject.quote(id) + "," + status + "," + JSONObject.quote(payload) + ")"
            activity.runOnUiThread { emit(script) }
        }
    }

    fun dispose() {
        pool.shutdownNow()
    }
}
