package com.iborn.reminder

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.View
import android.webkit.PermissionRequest
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient

class MainActivity : Activity() {
    private lateinit var webView: WebView
    private lateinit var updater: UpdateBridge
    private lateinit var notifier: NotificationBridge
    private lateinit var store: StoreBridge

    private companion object {
        const val REQUEST_NOTIFICATIONS = 4101
        const val REQUEST_CAMERA = 4102
    }

    /** Camera permission request coming from the page (barcode scanning). */
    private var pendingPermissionRequest: PermissionRequest? = null

    @Suppress("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = Color.rgb(8, 13, 12)
        window.navigationBarColor = Color.rgb(8, 13, 12)
        window.decorView.systemUiVisibility = 0

        updater = UpdateBridge(this) { script ->
            runOnUiThread {
                if (::webView.isInitialized) webView.evaluateJavascript(script, null)
            }
        }
        notifier = NotificationBridge(this)
        store = StoreBridge(this) { script ->
            runOnUiThread {
                if (::webView.isInitialized) webView.evaluateJavascript(script, null)
            }
        }
        NotificationHelper.ensureChannels(this)

        webView = WebView(this).apply {
            setBackgroundColor(Color.rgb(8, 13, 12))
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            // android_asset stays readable, but arbitrary file:// paths are blocked.
            settings.allowFileAccess = false
            settings.allowContentAccess = false
            settings.allowFileAccessFromFileURLs = false
            settings.allowUniversalAccessFromFileURLs = false
            settings.javaScriptCanOpenWindowsAutomatically = false
            settings.setSupportMultipleWindows(false)
            settings.loadsImagesAutomatically = true
            settings.defaultTextEncodingName = "UTF-8"
            settings.textZoom = 100
            settings.useWideViewPort = true
            settings.loadWithOverviewMode = false
            settings.setSupportZoom(false)
            settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            settings.safeBrowsingEnabled = true
            isVerticalScrollBarEnabled = false
            isHorizontalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            addJavascriptInterface(updater, "AndroidUpdater")
            addJavascriptInterface(notifier, "AndroidNotify")
            addJavascriptInterface(store, "AndroidStore")
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(
                    view: WebView,
                    request: WebResourceRequest
                ): Boolean = handleNavigation(request.url)
            }
            webChromeClient = object : WebChromeClient() {
                override fun onPermissionRequest(request: PermissionRequest) {
                    runOnUiThread {
                        if (!request.resources.contains(PermissionRequest.RESOURCE_VIDEO_CAPTURE)) {
                            request.deny()
                            return@runOnUiThread
                        }
                        pendingPermissionRequest = request
                        if (checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
                            request.grant(request.resources)
                            pendingPermissionRequest = null
                        } else {
                            requestPermissions(arrayOf(Manifest.permission.CAMERA), REQUEST_CAMERA)
                        }
                    }
                }
            }
            loadUrl("file:///android_asset/index.html")
        }
        setContentView(webView)
        askNotificationPermission()
    }

    /** Requests POST_NOTIFICATIONS once so due reminders can actually be shown. */
    fun askNotificationPermission() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) return
        requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQUEST_NOTIFICATIONS)
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQUEST_CAMERA) {
            val granted = grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED
            val request = pendingPermissionRequest
            pendingPermissionRequest = null
            if (request != null) {
                if (granted) request.grant(request.resources) else request.deny()
            }
            return
        }
        if (requestCode != REQUEST_NOTIFICATIONS) return
        val granted = grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED
        if (::webView.isInitialized) {
            webView.evaluateJavascript(
                "window.onReminderNotifyPermission&&window.onReminderNotifyPermission('" +
                    (if (granted) "granted" else "denied") + "')",
                null
            )
        }
    }

    /**
     * Only the bundled asset may run inside this WebView. Any remote link is
     * opened by the system browser so it can never reach the AndroidUpdater bridge.
     */
    private fun handleNavigation(uri: Uri): Boolean = when {
        uri.scheme == "file" && uri.path?.startsWith("/android_asset/") == true -> false
        uri.scheme == "about" -> false
        uri.scheme == "http" || uri.scheme == "https" -> {
            try {
                startActivity(Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            } catch (_: Exception) {
                // No browser installed; nothing else to do.
            }
            true
        }
        else -> true
    }

    override fun onResume() {
        super.onResume()
        if (::webView.isInitialized) webView.onResume()
        if (::updater.isInitialized) updater.onResume()
        if (::notifier.isInitialized) notifier.resyncOnResume()
    }

    override fun onPause() {
        if (::webView.isInitialized) webView.onPause()
        super.onPause()
    }

    @Deprecated("Deprecated in Android")
    override fun onBackPressed() {
        if (::webView.isInitialized && webView.canGoBack()) webView.goBack()
        else super.onBackPressed()
    }

    override fun onDestroy() {
        if (::webView.isInitialized) {
            webView.removeJavascriptInterface("AndroidUpdater")
            webView.removeJavascriptInterface("AndroidNotify")
            webView.removeJavascriptInterface("AndroidStore")
            webView.stopLoading()
            webView.loadUrl("about:blank")
            webView.destroy()
        }
        if (::updater.isInitialized) updater.dispose()
        if (::notifier.isInitialized) notifier.dispose()
        if (::store.isInitialized) store.dispose()
        super.onDestroy()
    }
}
