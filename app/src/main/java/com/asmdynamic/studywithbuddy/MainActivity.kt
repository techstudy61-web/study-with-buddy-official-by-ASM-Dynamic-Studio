package com.asmdynamic.studywithbuddy

import android.Manifest
import android.annotation.SuppressLint
import android.app.AlertDialog
import android.app.AppOpsManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.os.Process
import android.provider.Settings
import android.view.View
import android.webkit.CookieManager
import android.webkit.GeolocationPermissions
import android.webkit.JavascriptInterface
import android.webkit.PermissionRequest
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import org.json.JSONArray
import org.json.JSONObject

class MainActivity : AppCompatActivity() {

    companion object {
        private const val APP_URL = "https://study-with-buddy-6cj.pages.dev/"
        private const val PREFS_ONBOARD = "swb_apk_onboard"
        private const val CURRENT_CACHE_EPOCH = 3
    }

    private lateinit var webView: WebView
    private var fileChooserCallback: ValueCallback<Array<Uri>>? = null
    private var isShowingOfflineFallback: Boolean = false
    private var hasPromptedSpecialThisSession: Boolean = false
    private var pendingWidgetAction: String? = null

    private val filePickerLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val uris = WebChromeClient.FileChooserParams.parseResult(result.resultCode, result.data)
        fileChooserCallback?.onReceiveValue(uris)
        fileChooserCallback = null
    }

    private val runtimePermLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        startNativeServiceSafe(SwbNativeService.ACTION_START_SERVICE)
        pushPermissionStatusToWeb()
        promptMissingSpecialPermissionsIfNeeded(forcePrompt = false)
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        pendingWidgetAction = intent?.getStringExtra(SwbHomeWidgetProvider.EXTRA_WIDGET_ACTION)

        window.decorView.setBackgroundColor(Color.parseColor("#05080E"))

        webView = WebView(this).apply {
            setBackgroundColor(Color.parseColor("#05080E"))
            setLayerType(View.LAYER_TYPE_HARDWARE, null)
            overScrollMode = View.OVER_SCROLL_NEVER
        }
        setContentView(webView)

        setupWebView()
        setupBackNavigation()
        wireServiceCallbacks()

        requestRuntimePermissionsIfNeeded()
        startNativeServiceSafe(SwbNativeService.ACTION_START_SERVICE)
        SwbHomeWidgetProvider.updateAllWidgets(this)

        webView.loadUrl(APP_URL)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        val action = intent.getStringExtra(SwbHomeWidgetProvider.EXTRA_WIDGET_ACTION)
        if (!action.isNullOrBlank()) {
            pendingWidgetAction = action
            dispatchPendingWidgetAction()
        }
    }

    override fun onResume() {
        super.onResume()
        if (::webView.isInitialized) {
            webView.onResume()
        }
        startNativeServiceSafe(SwbNativeService.ACTION_START_SERVICE)
        pushStepsToWeb(SwbNativeService.currentTodaySteps)
        pushPermissionStatusToWeb()
        SwbHomeWidgetProvider.updateAllWidgets(this)
    }

    override fun onPause() {
        if (::webView.isInitialized) {
            webView.onPause()
        }
        super.onPause()
    }

    private fun buildOfflineFallbackHtml(): String {
        return """
            <!DOCTYPE html>
            <html lang="en">
            <head>
            <meta charset="utf-8" />
            <meta name="viewport" content="width=device-width, initial-scale=1.0" />
            <title>Study With Buddy — Offline</title>
            <style>
              * { box-sizing: border-box; margin: 0; padding: 0; }
              body {
                min-height: 100vh;
                display: flex;
                align-items: center;
                justify-content: center;
                background: radial-gradient(circle at top, #08202c 0%, #030712 72%);
                color: #f8fafc;
                font-family: system-ui, -apple-system, sans-serif;
                padding: 24px;
              }
              .card {
                max-width: 380px;
                width: 100%;
                text-align: center;
                padding: 30px 22px;
                border-radius: 24px;
                background: rgba(8, 19, 30, 0.92);
                border: 1.5px solid rgba(52, 211, 153, 0.4);
                box-shadow: 0 24px 60px rgba(0, 0, 0, 0.65);
              }
              .badge {
                display: inline-block;
                font-size: 10px;
                font-weight: 800;
                letter-spacing: 0.16em;
                text-transform: uppercase;
                color: #6ee7b7;
                background: rgba(16, 185, 129, 0.15);
                border: 1px solid rgba(52, 211, 153, 0.35);
                border-radius: 999px;
                padding: 5px 12px;
                margin-bottom: 14px;
              }
              h1 { font-size: 21px; font-weight: 800; margin-bottom: 8px; }
              p { font-size: 13px; color: #94a3b8; line-height: 1.55; margin-bottom: 22px; }
              button {
                border: none;
                border-radius: 14px;
                padding: 13px 24px;
                width: 100%;
                font-size: 14px;
                font-weight: 800;
                color: #041812;
                background: linear-gradient(90deg, #10b981, #22d3ee);
              }
            </style>
            </head>
            <body>
              <div class="card">
                <div class="badge">ASM Dynamic Studio</div>
                <h1>No Internet Connection</h1>
                <p>Study With Buddy could not connect right now. Turn on mobile data or Wi-Fi and tap retry.</p>
                <button onclick="if (window.__SWBAndroid && window.__SWBAndroid.reloadApp) { window.__SWBAndroid.reloadApp(); } else { window.location.href='$APP_URL'; }">
                  Retry Connection
                </button>
              </div>
            </body>
            </html>
        """.trimIndent()
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun setupWebView() {
        val prefs = getSharedPreferences(PREFS_ONBOARD, MODE_PRIVATE)
        if (prefs.getInt("cache_epoch", 0) < CURRENT_CACHE_EPOCH) {
            webView.clearCache(true)
            prefs.edit().putInt("cache_epoch", CURRENT_CACHE_EPOCH).apply()
        }

        val settings = webView.settings
        settings.javaScriptEnabled = true
        settings.domStorageEnabled = true
        settings.databaseEnabled = true
        settings.setGeolocationEnabled(true)
        settings.mediaPlaybackRequiresUserGesture = false
        settings.allowFileAccess = true
        settings.allowContentAccess = true
        settings.javaScriptCanOpenWindowsAutomatically = true
        settings.useWideViewPort = true
        settings.loadWithOverviewMode = true
        // Always fetch fresh Cloudflare Pages build instead of serving stale cached bundles
        settings.cacheMode = WebSettings.LOAD_NO_CACHE
        settings.userAgentString =
            settings.userAgentString.replace("; wv", "") + " SWB_NATIVE_APK/2.1"

        CookieManager.getInstance().setAcceptCookie(true)
        CookieManager.getInstance().setAcceptThirdPartyCookies(webView, true)

        webView.addJavascriptInterface(SwbJsBridge(), "__SWBAndroid")

        webView.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(
                view: WebView?,
                request: WebResourceRequest?
            ): Boolean {
                val uri = request?.url ?: return false
                val host = uri.host?.lowercase() ?: ""
                val scheme = uri.scheme?.lowercase() ?: ""

                if (scheme != "http" && scheme != "https") {
                    openExternalUri(uri)
                    return true
                }

                val stayInApp = host.endsWith("pages.dev") ||
                    host.endsWith("firebaseapp.com") ||
                    host.endsWith("google.com") ||
                    host.endsWith("googleapis.com") ||
                    host.endsWith("gstatic.com")

                if (stayInApp) return false
                openExternalUri(uri)
                return true
            }

            override fun onReceivedError(
                view: WebView?,
                request: WebResourceRequest?,
                error: WebResourceError?
            ) {
                super.onReceivedError(view, request, error)
                if (request?.isForMainFrame != true) return
                val reqUrl = request.url?.toString() ?: ""
                if (reqUrl.startsWith("data:") || isShowingOfflineFallback) return
                isShowingOfflineFallback = true
                view?.loadDataWithBaseURL(
                    null,
                    buildOfflineFallbackHtml(),
                    "text/html",
                    "UTF-8",
                    null
                )
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                super.onPageFinished(view, url)
                if (url?.startsWith("http") == true) {
                    isShowingOfflineFallback = false
                    injectNativeBridgeJs()
                    pushStepsToWeb(SwbNativeService.currentTodaySteps)
                    pushPermissionStatusToWeb()
                    dispatchPendingWidgetAction()
                }
            }
        }

        webView.webChromeClient = object : WebChromeClient() {
            override fun onGeolocationPermissionsShowPrompt(
                origin: String?,
                callback: GeolocationPermissions.Callback?
            ) {
                callback?.invoke(origin, true, false)
            }

            override fun onPermissionRequest(request: PermissionRequest?) {
                runOnUiThread {
                    request?.grant(request.resources)
                }
            }

            override fun onShowFileChooser(
                webView: WebView?,
                filePathCallback: ValueCallback<Array<Uri>>?,
                fileChooserParams: FileChooserParams?
            ): Boolean {
                fileChooserCallback?.onReceiveValue(null)
                fileChooserCallback = filePathCallback
                return try {
                    val intent = fileChooserParams?.createIntent()
                        ?: Intent(Intent.ACTION_GET_CONTENT).apply {
                            addCategory(Intent.CATEGORY_OPENABLE)
                            type = "*/*"
                        }
                    filePickerLauncher.launch(intent)
                    true
                } catch (_: Exception) {
                    fileChooserCallback = null
                    false
                }
            }
        }

        webView.setDownloadListener { url, _, _, _, _ ->
            openExternalUri(Uri.parse(url))
        }
    }

    private fun dispatchPendingWidgetAction() {
        val action = pendingWidgetAction ?: return
        if (!::webView.isInitialized || isShowingOfflineFallback) return
        pendingWidgetAction = null
        val safeAction = JSONObject.quote(action)
        val js = """
            window.dispatchEvent(new CustomEvent('swb-widget-launch-action', {
                detail: { action: $safeAction, timestamp: Date.now() }
            }));
        """.trimIndent()
        runOnUiThread {
            webView.evaluateJavascript(js, null)
        }
    }

    private fun setupBackNavigation() {
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (!isShowingOfflineFallback && webView.canGoBack()) {
                    webView.goBack()
                } else {
                    moveTaskToBack(true)
                }
            }
        })
    }

    private fun pushStepsToWeb(steps: Int) {
        val js = """
            window.dispatchEvent(new CustomEvent('swb-native-steps-updated', {
                detail: { steps: $steps, timestamp: Date.now() }
            }));
        """.trimIndent()
        runOnUiThread {
            if (::webView.isInitialized && !isShowingOfflineFallback) {
                webView.evaluateJavascript(js, null)
            }
        }
    }

    private fun pushPermissionStatusToWeb() {
        val overlayGranted = Settings.canDrawOverlays(this)
        val usageGranted = hasUsageStatsPermission()
        val batteryGranted = hasBatteryOptimizationIgnored()
        val js = """
            window.dispatchEvent(new CustomEvent('swb-native-permissions-updated', {
                detail: {
                    overlay: $overlayGranted,
                    usageStats: $usageGranted,
                    batteryUnrestricted: $batteryGranted,
                    allReady: ${overlayGranted && usageGranted},
                    timestamp: Date.now()
                }
            }));
        """.trimIndent()
        runOnUiThread {
            if (::webView.isInitialized && !isShowingOfflineFallback) {
                webView.evaluateJavascript(js, null)
            }
        }
    }

    private fun wireServiceCallbacks() {
        SwbNativeService.onStepsUpdated = { steps ->
            pushStepsToWeb(steps)
        }

        SwbNativeService.onBlockedAppDetected = { pkg, appName ->
            val safePkg = JSONObject.quote(pkg)
            val safeName = JSONObject.quote(appName)
            val js = """
                window.dispatchEvent(new CustomEvent('swb-native-blocked-app-detected', {
                    detail: { packageName: $safePkg, appName: $safeName, timestamp: Date.now() }
                }));
            """.trimIndent()
            runOnUiThread {
                if (::webView.isInitialized && !isShowingOfflineFallback) {
                    webView.evaluateJavascript(js, null)
                }
            }
        }

        SwbNativeService.onOverlayClosed = {
            val js = "window.dispatchEvent(new CustomEvent('swb-native-overlay-closed'));"
            runOnUiThread {
                if (::webView.isInitialized && !isShowingOfflineFallback) {
                    webView.evaluateJavascript(js, null)
                }
            }
        }

        SwbNativeService.onOverlayCommand = { cmd ->
            val safeCmd = JSONObject.quote(cmd)
            val js = "window.dispatchEvent(new CustomEvent('swb-live-timer-cmd', { detail: $safeCmd }));"
            runOnUiThread {
                if (::webView.isInitialized && !isShowingOfflineFallback) {
                    webView.evaluateJavascript(js, null)
                }
            }
        }
    }

    private fun injectNativeBridgeJs() {
        val bridgeScript = """
            (function() {
                if (!window.__SWBAndroid) return;
                const native = window.__SWBAndroid;
                function pinPayload(payload) {
                    try {
                        return Boolean(native.pinFloatingWidget(JSON.stringify(payload || {})));
                    } catch (e) {
                        return false;
                    }
                }
                function getStrictStatus() {
                    return {
                        overlay: native.hasOverlayPermission(),
                        usageStats: native.hasUsagePermission(),
                        usageAccess: native.hasUsagePermission(),
                        batteryUnrestricted: native.hasBatteryPermission(),
                        allReady: native.hasOverlayPermission() && native.hasUsagePermission()
                    };
                }
                window.SWBNativeBridge = {
                    isNativeApk: true,
                    isNativeDesktop: false,
                    platform: 'android',
                    version: '2.1.0',
                    checkStrictPermissions: function() { return getStrictStatus(); },
                    requestPermission: function(kind) {
                        var k = String(kind || '').toLowerCase();
                        if (k === 'overlay') native.requestOverlayPermission();
                        else if (k === 'usage' || k === 'usagestats') native.requestUsagePermission();
                        else if (k === 'battery') native.requestBatteryPermission();
                        else native.requestStrictPermissions();
                    },
                    syncHomeWidget: function(payload) {
                        try {
                            native.syncHomeWidget(JSON.stringify(payload || {}));
                            return true;
                        } catch (e) {
                            return false;
                        }
                    },
                    floatingOverlay: {
                        isSupported: true,
                        hasPermission: function() { return native.hasOverlayPermission(); },
                        requestPermission: function() { native.requestOverlayPermission(); },
                        isPinned: function() { return native.isFloatingWidgetPinned(); },
                        pin: function(payload) { return pinPayload(payload); },
                        unpin: function() {
                            native.hideFloatingTimer();
                            return true;
                        },
                        show: function(a, b, c, d) {
                            if (typeof a === 'object' && a !== null) {
                                return pinPayload(a);
                            }
                            return Boolean(native.showFloatingTimer(
                                String(a || '25:00'),
                                String(b || 'Focus'),
                                String(c || '#10B981'),
                                d !== false
                            ));
                        },
                        update: function(a, b, c, d) { return this.show(a, b, c, d); },
                        hide: function() { native.hideFloatingTimer(); }
                    },
                    strictBlocker: {
                        isSupported: true,
                        isActive: function() { return native.isBlockerActive(); },
                        hasPermission: function() { return native.hasUsagePermission() && native.hasOverlayPermission(); },
                        requestPermission: function() { native.requestStrictPermissions(); },
                        start: function(opts) {
                            var level = (opts && opts.roastLevel) ? String(opts.roastLevel) : 'strict';
                            var pkgs = (opts && Array.isArray(opts.blockedPackages)) ? JSON.stringify(opts.blockedPackages) : '[]';
                            return Boolean(native.enableStrictBlocker(level, pkgs));
                        },
                        enable: function(opts) { return this.start(opts); },
                        stop: function() { native.disableStrictBlocker(); },
                        disable: function() { native.disableStrictBlocker(); },
                        testRoast: function(level) { native.testStrictRoast(String(level || 'strict')); },
                        triggerTestPopup: function(level) { native.testStrictRoast(String(level || 'strict')); }
                    },
                    stepTracker: {
                        isAvailable: true,
                        getTodaySteps: function() { return native.getTodaySteps(); },
                        refresh: function() { return native.refreshStepSensor(); }
                    },
                    permissions: {
                        status: function() { return getStrictStatus(); },
                        requestOverlay: function() { native.requestOverlayPermission(); },
                        requestUsageStats: function() { native.requestUsagePermission(); },
                        requestBattery: function() { native.requestBatteryPermission(); },
                        requestAllStrict: function() { native.requestStrictPermissions(); },
                        requestRuntime: function() { native.requestRuntimePermissions(); }
                    }
                };
                window.dispatchEvent(new CustomEvent('swb-native-bridge-ready', { detail: { version: '2.1.0' } }));
            })();
        """.trimIndent()

        webView.evaluateJavascript(bridgeScript, null)
    }

    private fun startNativeServiceSafe(
        action: String = SwbNativeService.ACTION_START_SERVICE,
        extras: Intent.() -> Unit = {}
    ) {
        val intent = Intent(this, SwbNativeService::class.java).apply {
            this.action = action
            extras()
        }
        try {
            ContextCompat.startForegroundService(this, intent)
        } catch (_: Exception) {
        }
    }

    private fun requestRuntimePermissionsIfNeeded() {
        val needed = mutableListOf<String>()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (!hasPerm(Manifest.permission.POST_NOTIFICATIONS)) {
                needed.add(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            if (!hasPerm(Manifest.permission.ACTIVITY_RECOGNITION)) {
                needed.add(Manifest.permission.ACTIVITY_RECOGNITION)
            }
        }
        if (!hasPerm(Manifest.permission.ACCESS_FINE_LOCATION)) {
            needed.add(Manifest.permission.ACCESS_FINE_LOCATION)
        }
        if (!hasPerm(Manifest.permission.RECORD_AUDIO)) {
            needed.add(Manifest.permission.RECORD_AUDIO)
        }

        if (needed.isNotEmpty()) {
            runtimePermLauncher.launch(needed.toTypedArray())
        } else {
            promptMissingSpecialPermissionsIfNeeded(forcePrompt = false)
        }
    }

    /**
     * Checks ALL required permissions for Strict Mode & Floating Timer and guides user
     * step-by-step instead of failing silently.
     */
    private fun promptMissingSpecialPermissionsIfNeeded(forcePrompt: Boolean) {
        if (!forcePrompt && hasPromptedSpecialThisSession) return

        val hasOverlay = Settings.canDrawOverlays(this)
        val hasUsage = hasUsageStatsPermission()
        val hasBattery = hasBatteryOptimizationIgnored()

        if (hasOverlay && hasUsage && (hasBattery || !forcePrompt)) return
        if (!forcePrompt) hasPromptedSpecialThisSession = true

        when {
            !hasOverlay -> {
                AlertDialog.Builder(this)
                    .setTitle("Permission 1/2: Floating Timer & Shield")
                    .setMessage("Floating Flip Timer aur YouTube Block Screen dikhane ke liye 'Display over other apps' permission ON karein.")
                    .setPositiveButton("Allow Now") { _, _ -> openOverlaySettings() }
                    .setNegativeButton("Later", null)
                    .show()
            }
            !hasUsage -> {
                AlertDialog.Builder(this)
                    .setTitle("Permission 2/2: YouTube / App Blocker")
                    .setMessage("Strict Focus Shield ko YouTube aur distracted apps pakadne ke liye 'Usage access' permission chahiye.")
                    .setPositiveButton("Allow Now") { _, _ -> openUsageStatsSettings() }
                    .setNegativeButton("Later", null)
                    .show()
            }
            !hasBattery -> {
                AlertDialog.Builder(this)
                    .setTitle("Background Protection (Recommended)")
                    .setMessage("Taaki Android background mein YouTube Blocker ko band na kare, 'Unrestricted / Ignore battery optimization' allow karein.")
                    .setPositiveButton("Allow Now") { _, _ -> openBatteryOptimizationSettings() }
                    .setNegativeButton("Skip", null)
                    .show()
            }
        }
    }

    private fun hasPerm(permission: String): Boolean {
        return ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED
    }

    private fun hasUsageStatsPermission(): Boolean {
        val appOps = getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
        val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            appOps.unsafeCheckOpNoThrow(
                AppOpsManager.OPSTR_GET_USAGE_STATS,
                Process.myUid(),
                packageName
            )
        } else {
            @Suppress("DEPRECATION")
            appOps.checkOpNoThrow(
                AppOpsManager.OPSTR_GET_USAGE_STATS,
                Process.myUid(),
                packageName
            )
        }
        return mode == AppOpsManager.MODE_ALLOWED
    }

    private fun hasBatteryOptimizationIgnored(): Boolean {
        return try {
            val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
            pm.isIgnoringBatteryOptimizations(packageName)
        } catch (_: Exception) {
            true
        }
    }

    private fun openOverlaySettings() {
        try {
            Toast.makeText(
                this,
                "Allow 'Display over other apps' for Study With Buddy",
                Toast.LENGTH_LONG
            ).show()
            val intent = Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:$packageName")
            )
            startActivity(intent)
        } catch (_: Exception) {
            Toast.makeText(
                this,
                "Settings > Special app access > Display over other apps",
                Toast.LENGTH_LONG
            ).show()
        }
    }

    private fun openUsageStatsSettings() {
        try {
            Toast.makeText(
                this,
                "Find 'Study With Buddy' and turn ON Usage access",
                Toast.LENGTH_LONG
            ).show()
            val intent = Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS).apply {
                data = Uri.parse("package:$packageName")
            }
            startActivity(intent)
        } catch (_: Exception) {
            try {
                startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))
            } catch (_: Exception) {
                Toast.makeText(
                    this,
                    "Settings > Special app access > Usage access",
                    Toast.LENGTH_LONG
                ).show()
            }
        }
    }

    @SuppressLint("BatteryLife")
    private fun openBatteryOptimizationSettings() {
        try {
            val intent = Intent(
                Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                Uri.parse("package:$packageName")
            )
            startActivity(intent)
        } catch (_: Exception) {
            try {
                startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
            } catch (_: Exception) {
                Toast.makeText(
                    this,
                    "Settings > Apps > Study With Buddy > Battery > Unrestricted",
                    Toast.LENGTH_LONG
                ).show()
            }
        }
    }

    private fun openExternalUri(uri: Uri) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, uri))
        } catch (_: Exception) {
        }
    }

    inner class SwbJsBridge {

        @JavascriptInterface
        fun reloadApp() {
            runOnUiThread {
                isShowingOfflineFallback = false
                if (::webView.isInitialized) {
                    webView.clearCache(true)
                    webView.loadUrl(APP_URL)
                }
            }
        }

        @JavascriptInterface
        fun syncHomeWidget(payloadJson: String) {
            SwbWidgetStore.saveFromWidgetPayload(this@MainActivity, payloadJson)
        }

        @JavascriptInterface
        fun pinFloatingWidget(payloadJson: String): Boolean {
            SwbWidgetStore.saveFromWidgetPayload(this@MainActivity, payloadJson)
            if (!Settings.canDrawOverlays(this@MainActivity)) {
                runOnUiThread { promptMissingSpecialPermissionsIfNeeded(forcePrompt = true) }
                return false
            }
            startNativeServiceSafe(SwbNativeService.ACTION_SHOW_TIMER) {
                putExtra(SwbNativeService.EXTRA_WIDGET_PAYLOAD_JSON, payloadJson)
            }
            return true
        }

        @JavascriptInterface
        fun showFloatingTimer(
            timeText: String,
            label: String,
            accent: String,
            isRunning: Boolean
        ): Boolean {
            if (!Settings.canDrawOverlays(this@MainActivity)) {
                runOnUiThread { promptMissingSpecialPermissionsIfNeeded(forcePrompt = true) }
                return false
            }
            startNativeServiceSafe(SwbNativeService.ACTION_SHOW_TIMER) {
                putExtra(SwbNativeService.EXTRA_TIME_TEXT, timeText)
                putExtra(SwbNativeService.EXTRA_LABEL, label)
                putExtra(SwbNativeService.EXTRA_ACCENT, accent)
                putExtra(SwbNativeService.EXTRA_RUNNING, isRunning)
            }
            return true
        }

        @JavascriptInterface
        fun hideFloatingTimer() {
            startNativeServiceSafe(SwbNativeService.ACTION_HIDE_TIMER)
        }

        @JavascriptInterface
        fun isFloatingWidgetPinned(): Boolean = SwbNativeService.isFloatingOverlayActive

        @JavascriptInterface
        fun enableStrictBlocker(roastLevel: String, blockedPackagesJson: String): Boolean {
            if (!Settings.canDrawOverlays(this@MainActivity) || !hasUsageStatsPermission()) {
                runOnUiThread {
                    promptMissingSpecialPermissionsIfNeeded(forcePrompt = true)
                    pushPermissionStatusToWeb()
                }
                return false
            }

            val pkgList = ArrayList<String>()
            try {
                val arr = JSONArray(blockedPackagesJson)
                for (i in 0 until arr.length()) {
                    val item = arr.optString(i)
                    if (item.isNotBlank()) pkgList.add(item)
                }
            } catch (_: Exception) {
            }
            startNativeServiceSafe(SwbNativeService.ACTION_ENABLE_BLOCKER) {
                putExtra(SwbNativeService.EXTRA_ROAST_LEVEL, roastLevel)
                if (pkgList.isNotEmpty()) {
                    putStringArrayListExtra(SwbNativeService.EXTRA_BLOCKED_PACKAGES, pkgList)
                }
            }
            return true
        }

        @JavascriptInterface
        fun disableStrictBlocker() {
            startNativeServiceSafe(SwbNativeService.ACTION_DISABLE_BLOCKER)
        }

        @JavascriptInterface
        fun testStrictRoast(roastLevel: String) {
            if (!Settings.canDrawOverlays(this@MainActivity)) {
                runOnUiThread { openOverlaySettings() }
                return
            }
            startNativeServiceSafe(SwbNativeService.ACTION_TEST_ROAST) {
                putExtra(SwbNativeService.EXTRA_ROAST_LEVEL, roastLevel)
            }
        }

        @JavascriptInterface
        fun getTodaySteps(): Int = SwbNativeService.currentTodaySteps

        @JavascriptInterface
        fun refreshStepSensor(): Int {
            startNativeServiceSafe(SwbNativeService.ACTION_START_SERVICE)
            return SwbNativeService.currentTodaySteps
        }

        @JavascriptInterface
        fun isBlockerActive(): Boolean = SwbNativeService.isBlockerRunning

        @JavascriptInterface
        fun hasOverlayPermission(): Boolean = Settings.canDrawOverlays(this@MainActivity)

        @JavascriptInterface
        fun hasUsagePermission(): Boolean = hasUsageStatsPermission()

        @JavascriptInterface
        fun hasBatteryPermission(): Boolean = hasBatteryOptimizationIgnored()

        @JavascriptInterface
        fun requestOverlayPermission() {
            runOnUiThread { openOverlaySettings() }
        }

        @JavascriptInterface
        fun requestUsagePermission() {
            runOnUiThread { openUsageStatsSettings() }
        }

        @JavascriptInterface
        fun requestBatteryPermission() {
            runOnUiThread { openBatteryOptimizationSettings() }
        }

        @JavascriptInterface
        fun requestStrictPermissions() {
            runOnUiThread { promptMissingSpecialPermissionsIfNeeded(forcePrompt = true) }
        }

        @JavascriptInterface
        fun requestRuntimePermissions() {
            runOnUiThread { requestRuntimePermissionsIfNeeded() }
        }
    }

    override fun onDestroy() {
        SwbNativeService.onStepsUpdated = null
        SwbNativeService.onBlockedAppDetected = null
        SwbNativeService.onOverlayClosed = null
        SwbNativeService.onOverlayCommand = null
        if (::webView.isInitialized) {
            webView.destroy()
        }
        super.onDestroy()
    }
}
