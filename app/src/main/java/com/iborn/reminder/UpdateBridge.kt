package com.iborn.reminder

import android.app.Activity
import android.app.DownloadManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.Settings
import android.webkit.JavascriptInterface
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.Executors

/**
 * Manual GitHub Releases updater. The APK is downloaded only after the user
 * explicitly chooses the install action in the app.
 *
 * Rules enforced here:
 *  - the release version is parsed from the tag/name and compared numerically;
 *  - a release without a recognizable version is reported as an error instead
 *    of a misleading "up to date";
 *  - the downloaded file is checked against the SHA-256 digest published by
 *    GitHub before the installer is opened;
 *  - the install permission flow survives an activity pause/resume.
 */
class UpdateBridge(
    private val activity: Activity,
    private val emit: (String) -> Unit
) {
    companion object {
        private const val REPO_API =
            "https://api.github.com/repos/ibornco/reminder3.0/releases/latest"
        private const val SERVER_UPDATE_URL =
            "https://iborn.pythonanywhere.com/api/v1/app-update"
        private const val PREFS_NAME = "reminder_updater"
        private const val KEY_DOWNLOAD_ID = "download_id"
        private const val KEY_PENDING_INSTALL = "pending_install"
        private const val KEY_EXPECTED_SHA256 = "expected_sha256"
    }

    private val executor = Executors.newSingleThreadExecutor()
    private val prefs = activity.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    @Volatile private var latestApkUrl: String? = null
    @Volatile private var latestVersion: String? = null
    @Volatile private var expectedSha256: String? = prefs.getString(KEY_EXPECTED_SHA256, null)
    @Volatile private var downloadId: Long = prefs.getLong(KEY_DOWNLOAD_ID, -1L)
    @Volatile private var pendingInstall: Boolean = prefs.getBoolean(KEY_PENDING_INSTALL, false)
    @Volatile private var installerLaunched = false

    private val downloadReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action != DownloadManager.ACTION_DOWNLOAD_COMPLETE) return
            val id = intent.getLongExtra(DownloadManager.EXTRA_DOWNLOAD_ID, -1L)
            if (id != downloadId) return
            onDownloadFinished()
        }
    }

    init {
        val filter = IntentFilter(DownloadManager.ACTION_DOWNLOAD_COMPLETE)
        if (Build.VERSION.SDK_INT >= 33) {
            activity.registerReceiver(downloadReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("UnspecifiedRegisterReceiverFlag")
            activity.registerReceiver(downloadReceiver, filter)
        }
    }

    @JavascriptInterface
    fun checkForUpdate() {
        if (pendingInstall) {
            emitStatus("available", "نسخه جدید قبلاً دانلود شده است و آماده نصب است.")
            return
        }
        emitStatus("checking", "در حال بررسی نسخه‌های منتشرشده…")
        executor.execute {
            latestApkUrl = null
            latestVersion = null
            installerLaunched = false
            // The manager may publish updates on the PythonAnywhere server;
            // GitHub Releases stays as the fallback source.
            if (checkServerUpdate()) return@execute
            var connection: HttpURLConnection? = null
            try {
                connection = (URL(REPO_API).openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = 12000
                    readTimeout = 12000
                    useCaches = false
                    setRequestProperty("Accept", "application/vnd.github+json")
                    setRequestProperty("User-Agent", "Reminder-Android-Updater")
                    setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
                }

                val code = connection.responseCode
                when {
                    code == 403 || code == 429 -> {
                        emitStatus(
                            "error",
                            "GitHub موقتاً درخواست‌های این دستگاه را محدود کرده است. چند دقیقه بعد دوباره تلاش کنید."
                        )
                        return@execute
                    }
                    code == 404 -> {
                        emitStatus("error", "ریلیز منتشرشده یا مخزن GitHub پیدا نشد.")
                        return@execute
                    }
                    code !in 200..299 -> {
                        emitStatus("error", "پاسخ نامعتبر از GitHub دریافت شد (کد $code).")
                        return@execute
                    }
                }

                val body = connection.inputStream.bufferedReader().use { it.readText() }
                val release = JSONObject(body)
                val releaseVersion = extractVersion(release.optString("tag_name"))
                    ?: extractVersion(release.optString("name"))
                if (releaseVersion == null) {
                    emitStatus(
                        "error",
                        "شماره نسخه این Release قابل تشخیص نیست. تگ ریلیز را به شکل v3.0.2 منتشر کنید."
                    )
                    return@execute
                }

                val assets = release.optJSONArray("assets")
                var apkUrl: String? = null
                var apkDigest: String? = null
                var debugUrl: String? = null
                var debugDigest: String? = null
                if (assets != null) {
                    for (i in 0 until assets.length()) {
                        val item = assets.getJSONObject(i)
                        val assetName = item.optString("name")
                        if (!assetName.endsWith(".apk", ignoreCase = true)) continue
                        val assetUrl = item.optString("browser_download_url")
                        val assetDigest = item.optString("digest")
                            .takeIf { it.startsWith("sha256:", ignoreCase = true) }
                            ?.substringAfter("sha256:")
                            ?.lowercase()
                        // Prefer a release APK; a debug APK has a different signature
                        // and can never be installed over the release build.
                        if (assetName.contains("debug", ignoreCase = true)) {
                            if (debugUrl == null) {
                                debugUrl = assetUrl
                                debugDigest = assetDigest
                            }
                        } else {
                            apkUrl = assetUrl
                            apkDigest = assetDigest
                            break
                        }
                    }
                }
                if (apkUrl.isNullOrBlank()) {
                    apkUrl = debugUrl
                    apkDigest = debugDigest
                }
                if (apkUrl.isNullOrBlank()) {
                    emitStatus("error", "برای آخرین Release فایل APK پیوست نشده است.")
                    return@execute
                }

                latestApkUrl = apkUrl
                latestVersion = releaseVersion
                expectedSha256 = apkDigest
                prefs.edit().putString(KEY_EXPECTED_SHA256, apkDigest).apply()

                val current = currentVersionName().trim()
                if (compareVersions(releaseVersion, current) > 0) {
                    emitStatus(
                        "available",
                        "نسخه $releaseVersion منتشر شده است. نسخه نصب‌شده: $current"
                    )
                } else {
                    emitStatus("latest", "برنامه به‌روز است. نسخه فعلی: $current")
                }
            } catch (e: Exception) {
                emitStatus(
                    "error",
                    "بررسی به‌روزرسانی ناموفق بود. اتصال اینترنت را بررسی کنید و دوباره تلاش کنید."
                )
            } finally {
                connection?.disconnect()
            }
        }
    }

    /**
     * Checks the manager-published update on the PythonAnywhere server.
     * Returns true when the decision came from the server (update available or
     * already up to date); false when the server has nothing published or was
     * unreachable, so the caller falls back to GitHub Releases.
     */
    private fun checkServerUpdate(): Boolean {
        var connection: HttpURLConnection? = null
        return try {
            connection = (URL(SERVER_UPDATE_URL).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 8000
                readTimeout = 8000
                useCaches = false
                setRequestProperty("Accept", "application/json")
                setRequestProperty("User-Agent", "Reminder-Android-Updater")
            }
            if (connection.responseCode !in 200..299) return false
            val body = connection.inputStream.bufferedReader().use { it.readText() }
            val info = JSONObject(body)
            val versionName = info.optString("version_name")
            val url = info.optString("url")
            if (versionName.isNullOrBlank() || url.isNullOrBlank()) return false
            latestApkUrl = url
            latestVersion = versionName
            val digest = info.optString("sha256").lowercase()
            expectedSha256 = digest.ifBlank { null }
            prefs.edit().putString(KEY_EXPECTED_SHA256, expectedSha256).apply()
            val current = currentVersionName().trim()
            if (compareVersions(versionName, current) > 0) {
                emitStatus(
                    "available",
                    "نسخه $versionName روی سرور منتشر شده است. نسخه نصب‌شده: $current"
                )
                true
            } else {
                emitStatus("latest", "برنامه به‌روز است. نسخه فعلی: $current")
                true
            }
        } catch (_: Exception) {
            false
        } finally {
            connection?.disconnect()
        }
    }

    @JavascriptInterface
    fun downloadAndInstall() {
        if (pendingInstall) {
            installDownloadedApk()
            return
        }
        if (isDownloadActive()) {
            emitStatus("downloading", "دانلود نسخه جدید در حال انجام است…")
            return
        }
        val url = latestApkUrl
        if (url.isNullOrBlank()) {
            emitStatus("error", "ابتدا بررسی به‌روزرسانی را انجام دهید.")
            return
        }
        activity.runOnUiThread {
            try {
                val manager = activity.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
                if (downloadId != -1L) {
                    try {
                        manager.remove(downloadId)
                    } catch (_: Exception) {
                        // Already removed or finished.
                    }
                }
                val safeVersion = (latestVersion ?: "latest")
                    .replace(Regex("[^0-9A-Za-z._-]"), "_")
                val fileName = "Reminder-update-$safeVersion.apk"
                val destination = File(
                    activity.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS),
                    fileName
                )
                if (destination.exists()) destination.delete()
                val request = DownloadManager.Request(Uri.parse(url))
                    .setTitle("به‌روزرسانی Reminder")
                    .setDescription("در حال دانلود نسخه جدید برنامه")
                    .setMimeType("application/vnd.android.package-archive")
                    .setNotificationVisibility(
                        DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED
                    )
                    .setDestinationInExternalFilesDir(
                        activity,
                        Environment.DIRECTORY_DOWNLOADS,
                        fileName
                    )
                downloadId = manager.enqueue(request)
                installerLaunched = false
                pendingInstall = false
                prefs.edit()
                    .putLong(KEY_DOWNLOAD_ID, downloadId)
                    .putBoolean(KEY_PENDING_INSTALL, false)
                    .apply()
                emitStatus(
                    "downloading",
                    "دانلود شروع شد. پس از پایان، نصب نسخه جدید باز می‌شود."
                )
            } catch (_: Exception) {
                emitStatus("error", "شروع دانلود ممکن نشد. دوباره تلاش کنید.")
            }
        }
    }

    @JavascriptInterface
    fun continueInstall() {
        if (!pendingInstall) {
            emitStatus("error", "نسخه جدیدی برای نصب آماده نیست. ابتدا به‌روزرسانی را بررسی کنید.")
            return
        }
        installDownloadedApk()
    }

    @JavascriptInterface
    fun openInstallPermissionSettings() {
        activity.runOnUiThread {
            try {
                val intent = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES)
                    .setData(Uri.parse("package:" + activity.packageName))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                activity.startActivity(intent)
            } catch (_: Exception) {
                try {
                    activity.startActivity(
                        Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    )
                } catch (_: Exception) {
                    emitStatus("error", "صفحه تنظیمات مجوز نصب در این دستگاه باز نشد.")
                }
            }
        }
    }

    @JavascriptInterface
    fun getVersionName(): String = currentVersionName()

    /** Called by the activity's onResume so the install resumes after the Settings screen. */
    fun onResume() {
        if (!pendingInstall) return
        if (!canRequestPackageInstalls()) {
            emitStatus(
                "permission",
                "برای نصب نسخه جدید، اجازه نصب برنامه از این منبع را فعال کنید."
            )
            return
        }
        installDownloadedApk()
    }

    private fun onDownloadFinished() {
        if (!downloadSucceeded()) {
            clearPending()
            emitStatus("error", "دانلود کامل نشد. دوباره تلاش کنید.")
            return
        }
        pendingInstall = true
        prefs.edit().putBoolean(KEY_PENDING_INSTALL, true).apply()
        installDownloadedApk()
    }

    private fun isDownloadActive(): Boolean {
        if (downloadId == -1L) return false
        return try {
            val manager = activity.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
            manager.query(DownloadManager.Query().setFilterById(downloadId)).use { cursor ->
                if (!cursor.moveToFirst()) return@use false
                val status = cursor.getInt(
                    cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS)
                )
                status == DownloadManager.STATUS_PENDING ||
                    status == DownloadManager.STATUS_RUNNING ||
                    status == DownloadManager.STATUS_PAUSED
            }
        } catch (_: Exception) {
            false
        }
    }

    private fun downloadSucceeded(): Boolean {
        if (downloadId == -1L) return false
        return try {
            val manager = activity.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
            manager.query(DownloadManager.Query().setFilterById(downloadId)).use { cursor ->
                cursor.moveToFirst() &&
                    cursor.getInt(
                        cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS)
                    ) == DownloadManager.STATUS_SUCCESSFUL
            }
        } catch (_: Exception) {
            false
        }
    }

    private fun installDownloadedApk() {
        if (installerLaunched) return
        if (!canRequestPackageInstalls()) {
            emitStatus(
                "permission",
                "برای نصب نسخه جدید، اجازه نصب برنامه از این منبع را فعال کنید."
            )
            return
        }
        val uri = downloadedUri()
        if (uri == null) {
            clearPending()
            emitStatus("error", "فایل دانلودشده پیدا نشد. دوباره تلاش کنید.")
            return
        }
        val expected = expectedSha256
        if (expected == null) {
            launchInstaller(uri)
            return
        }
        activity.runOnUiThread {
            emitStatus("installing", "در حال بررسی فایل به‌روزرسانی…")
        }
        executor.execute {
            val valid = digestMatches(uri, expected)
            activity.runOnUiThread {
                if (valid) {
                    launchInstaller(uri)
                } else {
                    try {
                        val manager =
                            activity.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
                        manager.remove(downloadId)
                    } catch (_: Exception) {
                        // Best effort.
                    }
                    clearPending()
                    emitStatus(
                        "error",
                        "فایل دانلودشده با نسخه منتشرشده مطابقت ندارد. دوباره دانلود کنید."
                    )
                }
            }
        }
    }

    private fun launchInstaller(uri: Uri) {
        try {
            val install = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK
                )
            }
            activity.startActivity(install)
            installerLaunched = true
            clearPending()
            emitStatus("installing", "نصب‌کننده اندروید باز شد.")
        } catch (_: Exception) {
            emitStatus("error", "باز کردن نصب‌کننده ممکن نشد.")
        }
    }

    private fun digestMatches(uri: Uri, expected: String): Boolean {
        return try {
            val digest = MessageDigest.getInstance("SHA-256")
            val stream = activity.contentResolver.openInputStream(uri) ?: return false
            stream.use { input ->
                val buffer = ByteArray(8192)
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    digest.update(buffer, 0, read)
                }
            }
            val actual = digest.digest().joinToString("") { "%02x".format(it.toInt() and 0xff) }
            actual.equals(expected, ignoreCase = true)
        } catch (_: Exception) {
            false
        }
    }

    private fun downloadedUri(): Uri? = try {
        val manager = activity.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
        manager.getUriForDownloadedFile(downloadId)
    } catch (_: Exception) {
        null
    }

    private fun clearPending() {
        pendingInstall = false
        prefs.edit().putBoolean(KEY_PENDING_INSTALL, false).apply()
    }

    private fun canRequestPackageInstalls(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.O ||
            activity.packageManager.canRequestPackageInstalls()

    private fun currentVersionName(): String = try {
        val info = if (Build.VERSION.SDK_INT >= 33) {
            activity.packageManager.getPackageInfo(
                activity.packageName,
                PackageManager.PackageInfoFlags.of(0)
            )
        } else {
            @Suppress("DEPRECATION")
            activity.packageManager.getPackageInfo(activity.packageName, 0)
        }
        info.versionName ?: "0.0.0"
    } catch (_: Exception) {
        "0.0.0"
    }

    /**
     * Accepts tags such as "v3.0.2", "3.0.2" or names like "Reminder 3.0.2".
     * Returns null when there is no x.y[.z] version at all, so the caller can
     * report a real error instead of silently treating it as 0.0.0.
     */
    private fun extractVersion(raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        val match = Regex("(\\d+(?:\\.\\d+){0,3})").find(raw) ?: return null
        return match.groupValues[1]
    }

    private fun compareVersions(a: String, b: String): Int {
        fun parts(s: String) = Regex("\\d+").findAll(s)
            .map { it.value.toLongOrNull() ?: 0L }
            .toList()
        val x = parts(a)
        val y = parts(b)
        for (i in 0 until maxOf(x.size, y.size)) {
            val left = x.getOrElse(i) { 0L }
            val right = y.getOrElse(i) { 0L }
            if (left != right) return left.compareTo(right)
        }
        return 0
    }

    private fun emitStatus(status: String, message: String) {
        val js = "window.onReminderUpdateStatus && window.onReminderUpdateStatus(" +
            JSONObject.quote(status) + "," + JSONObject.quote(message) + ")"
        activity.runOnUiThread { emit(js) }
    }

    fun dispose() {
        try {
            activity.unregisterReceiver(downloadReceiver)
        } catch (_: Exception) {
            // Never registered or already unregistered.
        }
        executor.shutdownNow()
    }
}
