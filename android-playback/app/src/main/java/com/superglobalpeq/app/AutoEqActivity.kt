package com.superglobalpeq.app

import android.annotation.SuppressLint
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.graphics.drawable.GradientDrawable
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Bundle
import android.util.AtomicFile
import android.util.Log
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.webkit.JavascriptInterface
import android.webkit.RenderProcessGoneDetail
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
import com.yinyangeq.qudelixprobe.FitExports
import com.yinyangeq.qudelixprobe.OfflineFitter
import com.yinyangeq.qudelixprobe.TargetCatalog
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.Locale
import java.util.concurrent.Executors

/**
 * Generates EQ with the same packaged Auto EQ page and fitter as YYEQ5K, without a Qudelix.
 * A chosen fit returns to [PlaybackActivity] for review before it is saved to the preset library.
 */
class AutoEqActivity : Activity() {
    private val io = Executors.newSingleThreadExecutor()
    private val targetIO = Executors.newSingleThreadExecutor()
    private val updates = Executors.newSingleThreadExecutor()
    private val targets = TargetCatalog()
    private lateinit var appearance: PhoneAppearance
    private lateinit var page: WebView
    private var themeIndex = 0
    private var ready = false
    private var pageGone = false
    private var backRegistered = false
    @Volatile private var fitter: OfflineFitter? = null
    private var selectedFiles: ValueCallback<Array<Uri>>? = null
    private var pendingFitExport: String? = null
    private val back = OnBackInvokedCallback { leave() }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        themeIndex = intent.getIntExtra(THEME, 0).takeIf { it in PhoneAppearance.names.indices } ?: 0
        if (themeIndex == 2) setTheme(android.R.style.Theme_Material_Light_NoActionBar)
        super.onCreate(savedInstanceState)
        appearance = PhoneAppearance.at(themeIndex)
        pendingFitExport = savedInstanceState?.getString("fitExport")

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(appearance.background)
        }
        root.setOnApplyWindowInsetsListener { view, insets ->
            val area = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
            view.setPadding(area.left, area.top, area.right,
                maxOf(area.bottom, insets.getInsets(WindowInsets.Type.ime()).bottom))
            insets
        }
        val bar = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPaddingRelative(dp(12), dp(6), dp(16), dp(6))
        }
        bar.addView(Button(this).apply {
            text = "Home"
            isAllCaps = false
            textSize = 15f
            setTextColor(appearance.ink)
            minHeight = dp(48)
            background = GradientDrawable().apply {
                setColor(appearance.panel)
                setStroke(dp(1), appearance.line)
                cornerRadius = dp(10).toFloat()
            }
            setOnClickListener {
                setResult(RESULT_HOME)
                finish()
            }
        }, -2, -2)
        bar.addView(TextView(this).apply {
            text = "Create EQ"
            textSize = 21f
            setTextColor(appearance.ink)
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            isAccessibilityHeading = true
        }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(14) })
        root.addView(bar, -1, -2)
        root.addView(View(this).apply {
            setBackgroundColor(appearance.line)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }, -1, dp(1))

        val content = FrameLayout(this)
        root.addView(content, LinearLayout.LayoutParams(-1, 0, 1f))
        // This activity has its own process. Keep its WebView data apart from any future WebView elsewhere in the app.
        try {
            WebView.setDataDirectorySuffix("generator")
        } catch (_: IllegalStateException) {
            // WebView already started in this process.
        }
        page = WebView(this).apply {
            alpha = 0f
            setBackgroundColor(appearance.background)
        }
        content.addView(page, -1, -1)
        val loading = ProgressBar(this).apply {
            contentDescription = "Loading"
            visibility = View.GONE
        }
        content.addView(loading, FrameLayout.LayoutParams(dp(24), dp(24), Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply {
            topMargin = dp(32)
        })
        content.postDelayed({ if (!ready && !isDestroyed) loading.visibility = View.VISIBLE }, 180)
        setContentView(root)
        window.setDecorFitsSystemWindows(false)
        window.statusBarColor = appearance.background
        window.navigationBarColor = appearance.background
        val bars = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or
            WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
        root.post { root.windowInsetsController?.setSystemBarsAppearance(if (themeIndex == 2) bars else 0, bars) }
        root.requestApplyInsets()
        onBackInvokedDispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT, back)
        backRegistered = true

        page.settings.apply {
            javaScriptEnabled = true
            allowFileAccess = false
            allowContentAccess = true
            blockNetworkLoads = true
            domStorageEnabled = false
        }
        page.webChromeClient = object : WebChromeClient() {
            override fun onShowFileChooser(view: WebView, result: ValueCallback<Array<Uri>>,
                                           params: FileChooserParams): Boolean {
                selectedFiles?.onReceiveValue(null)
                selectedFiles = result
                try {
                    @Suppress("DEPRECATION")
                    startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT)
                        .addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), OPEN_CURVE)
                } catch (_: ActivityNotFoundException) {
                    selectedFiles = null
                    result.onReceiveValue(null)
                }
                return true
            }
        }
        page.addJavascriptInterface(Bridge(), "Phone")
        page.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = true
            override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                if (view !== page) return false
                // Close only the generator. Saved measurements and the last comparison remain on this phone.
                pageGone = true
                (page.parent as? ViewGroup)?.removeView(page)
                page.destroy()
                Toast.makeText(this@AutoEqActivity, "The EQ generator stopped. Tap Create EQ to try again.", Toast.LENGTH_LONG).show()
                setResult(RESULT_CANCELED)
                finish()
                return true
            }
            override fun onPageFinished(view: WebView, url: String) {
                if (ready) return
                ready = true
                page.postVisualStateCallback(0, object : WebView.VisualStateCallback() {
                    override fun onComplete(requestId: Long) {
                        page.alpha = 1f
                        loading.visibility = View.GONE
                    }
                })
                updates.execute {
                    try {
                        val current = OfflineFitter(this@AutoEqActivity, SITE)
                        fitter = current
                        val cached = current.cached()
                        if (cached.isNotEmpty()) runOnUiThread { js("fitterUpdate(${JSONObject.quote(cached)})") }
                        current.update(cached)?.let { next -> runOnUiThread { js("fitterUpdate(${JSONObject.quote(next)})") } }
                    } catch (_: Exception) {
                        // The packaged fitter stays available.
                    }
                }
            }
        }
        val theme = if (themeIndex == 2) "light" else "dark"
        val bootstrap = "<script>init(false,false,${color(appearance.background)},${color(appearance.ink)}," +
            "${color(appearance.panel)},${color(appearance.line)},'$theme',true,${color(appearance.accent)}," +
            "${color(appearance.muted)},${color(appearance.active)},true,'phone-eq');</script>"
        io.execute {
            try {
                val html = assets.open("library.html").use { OfflineFitter.read(it, 2 * 1024 * 1024) } + bootstrap
                runOnUiThread {
                    if (!isDestroyed && !isFinishing) {
                        page.loadDataWithBaseURL("https://library.invalid/", html, "text/html", "UTF-8", null)
                    }
                }
            } catch (_: IOException) {
                runOnUiThread {
                    loading.visibility = View.GONE
                    toast("Could not open the EQ generator.")
                }
            }
        }
    }

    override fun onSaveInstanceState(out: Bundle) {
        out.putString("fitExport", pendingFitExport)
        super.onSaveInstanceState(out)
    }

    // Gestures use OnBackInvokedCallback. This also handles legacy Back key dispatch.
    @SuppressLint("GestureBackNavigation")
    @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
    override fun onBackPressed() = leave()

    private fun leave() {
        if (!ready || pageGone) {
            finish()
            return
        }
        page.evaluateJavascript("closeTargetSearch()") { closed ->
            if (!isFinishing && !isDestroyed && closed != "true") finish()
        }
    }

    private fun online(): Boolean = try {
        val manager = getSystemService(ConnectivityManager::class.java)
        val caps = manager.getNetworkCapabilities(manager.activeNetwork)
        caps != null && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    } catch (_: SecurityException) {
        false
    }

    private fun requestTargets(request: Int, key: String) {
        targetIO.execute {
            try {
                if (!online()) throw IOException(OFFLINE_INDEX)
                if (key == "headphone:continue" || key == "target:continue") targets.continueToWebsite()
                if (key == "headphone:index" || key == "headphone:continue") {
                    val index = targets.headphoneIndex()
                    val entries = index.optJSONArray("rows")
                    val count = entries?.length() ?: 0
                    runOnUiThread {
                        var offset = 0
                        while (offset < count) {
                            val rows = JSONArray()
                            for (i in offset until minOf(offset + 200, count)) rows.put(entries?.opt(i))
                            js("headphoneIndexPage($request,$rows)")
                            offset += 200
                        }
                        js("targetReply($request,{needsWebsiteSession:${index.optBoolean("needsWebsiteSession")}},null)")
                    }
                    return@execute
                }
                val result = when {
                    key.startsWith("headphone:") || key.startsWith("bundled-headphone:") -> targets.headphone(this, key)
                    key.isEmpty() || key == "target:continue" -> targets.index()
                    else -> targets.curve(key)
                }
                runOnUiThread { js("targetReply($request,$result,null)") }
            } catch (failure: Exception) {
                if (applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0) {
                    Log.d("PhoneEQ.Catalog", "Catalog request failed: ${failure.javaClass.simpleName} · ${failure.message}")
                }
                val reason = if (online()) "Target service unavailable. Try again." else OFFLINE_INDEX
                runOnUiThread { js("targetReply($request,null,${JSONObject.quote(reason)})") }
            }
        }
    }

    @Deprecated("Uses the Android system document picker.")
    override fun onActivityResult(request: Int, result: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(request, result, data)
        if (request == FitExports.PICK_DESTINATION) {
            val payload = pendingFitExport
            pendingFitExport = null
            val destination = if (result == RESULT_OK) data?.data else null
            if (payload != null && destination?.scheme == "content") {
                io.execute {
                    val note = try {
                        FitExports(payload).save(contentResolver, destination)
                    } catch (_: JSONException) {
                        "Could not read the export. Try saving again."
                    }
                    runOnUiThread { if (!isDestroyed) toast(note) }
                }
            }
            return
        }
        if (request != OPEN_CURVE) return
        val uri = if (result == RESULT_OK) data?.data else null
        selectedFiles?.onReceiveValue(if (uri?.scheme == "content") arrayOf(uri) else null)
        selectedFiles = null
    }

    private fun js(code: String) {
        if (!pageGone && !isDestroyed && !isFinishing) page.evaluateJavascript(code, null)
    }

    private fun message(text: String) = js("status(${JSONObject.quote(text)})")
    private fun toast(text: String) = Toast.makeText(this, text, Toast.LENGTH_SHORT).show()
    private fun dp(value: Int) = (value * resources.displayMetrics.density + .5f).toInt()
    private fun color(value: Int) = JSONObject.quote(String.format(Locale.ROOT, "#%06x", value and 0xffffff))

    /** The subset of the YYEQ5K page bridge that Auto EQ uses without a device or Sync link. */
    private inner class Bridge {
        @JavascriptInterface fun onlineForTargets() = online()
        @JavascriptInterface fun targetRequest(request: Int, key: String?) {
            if (key != null && key.length < 160) requestTargets(request, key)
        }
        @JavascriptInterface fun resetFitter() { fitter?.let { current -> updates.execute { current.clear() } } }
        @JavascriptInterface fun rememberComparison(comparison: String?): Boolean {
            if (comparison == null || comparison.length > 4 * 1024 * 1024) return false
            return getSharedPreferences(COMPARISON, MODE_PRIVATE).edit().putString("last", comparison).commit()
        }
        @JavascriptInterface fun lastComparison(): String =
            getSharedPreferences(COMPARISON, MODE_PRIVATE).getString("last", "[]") ?: "[]"
        @JavascriptInterface fun keepMeasurement(data: String?): Boolean {
            if (data == null || data.length > 4 * 1024 * 1024) return false
            return try {
                val value = JSONObject(data)
                if (value.getJSONArray("points").length() < 2) return false
                val id = OfflineFitter.hash(data)
                val file = AtomicFile(File(filesDir, "curve-$id"))
                val out = file.startWrite()
                try {
                    out.write(data.toByteArray(Charsets.UTF_8))
                    file.finishWrite(out)
                } catch (_: IOException) {
                    file.failWrite(out)
                    return false
                }
                val meta = JSONObject().put("id", id).put("type", value.getString("type")).put("name", value.getString("name"))
                getSharedPreferences(CURVES, MODE_PRIVATE).edit().putString(id, meta.toString()).commit()
            } catch (_: Exception) {
                false
            }
        }
        @JavascriptInterface fun phoneMeasurements(): String {
            val rows = JSONArray()
            for (entry in getSharedPreferences(CURVES, MODE_PRIVATE).all.values) {
                runCatching { rows.put(JSONObject(entry as String)) }
            }
            return rows.toString()
        }
        @JavascriptInterface fun phoneMeasurement(id: String?): String {
            if (id == null || !id.matches(Regex("[0-9a-f]{64}"))) return ""
            return try {
                AtomicFile(File(filesDir, "curve-$id")).openRead().use { OfflineFitter.read(it, 4 * 1024 * 1024) }
            } catch (_: IOException) {
                ""
            }
        }
        @JavascriptInterface fun copyPeq(preset: String?) {
            if (preset.isNullOrEmpty() || preset.length > 32768) return
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("PEQ filters", preset))
            }
        }
        @JavascriptInterface fun hasPhoneEq() = true
        @JavascriptInterface fun openPhoneEq(name: String?, preset: String?) {
            if (name == null || name.length > 160 || preset.isNullOrEmpty() || preset.length > PresetInput.LIMIT) return
            runOnUiThread {
                if (isDestroyed || isFinishing) return@runOnUiThread
                setResult(RESULT_OK, Intent().putExtra(RESULT_NAME, name).putExtra(RESULT_PRESET, preset))
                finish()
            }
        }
        @JavascriptInterface fun saveFitFiles(payload: String?) {
            if (payload == null || payload.length > 262144) return
            runOnUiThread {
                if (pendingFitExport != null || isDestroyed || isFinishing) return@runOnUiThread
                try {
                    val picker = FitExports(payload).picker()
                    pendingFitExport = payload
                    @Suppress("DEPRECATION")
                    startActivityForResult(picker, FitExports.PICK_DESTINATION)
                } catch (_: JSONException) {
                    pendingFitExport = null
                    message("Could not open the Android file picker.")
                } catch (_: ActivityNotFoundException) {
                    pendingFitExport = null
                    message("Could not open the Android file picker.")
                }
            }
        }
        // Device Blind A/B, the DSP editor and Sync stay in YYEQ5K.
        @JavascriptInterface fun fits(shared: String?, match: String?) = true
        @JavascriptInterface fun compareGeneratedFits(payload: String?) = Unit
        @JavascriptInterface fun draft(payload: String?) = Unit
        @JavascriptInterface fun openSavedLibrary() = Unit
        @JavascriptInterface fun syncedPersonalRanks(request: Int) = Unit
        @JavascriptInterface fun editorPreset() = "{}"
    }

    override fun onDestroy() {
        if (backRegistered) onBackInvokedDispatcher.unregisterOnBackInvokedCallback(back)
        selectedFiles?.onReceiveValue(null)
        selectedFiles = null
        ready = false
        targetIO.shutdownNow()
        updates.shutdownNow()
        io.shutdownNow()
        if (!pageGone) {
            page.removeJavascriptInterface("Phone")
            page.destroy()
        }
        super.onDestroy()
    }

    companion object {
        const val THEME = "theme"
        const val RESULT_HOME = Activity.RESULT_FIRST_USER
        const val RESULT_NAME = "name"
        const val RESULT_PRESET = "preset"
        private const val SITE = "https://yinyangeq.com"
        private const val OPEN_CURVE = 35
        private const val CURVES = "attached-curves"
        private const val COMPARISON = "local-fit-comparison"
        private const val OFFLINE_INDEX = "Please restore your internet connection to resume indexing"
    }
}
