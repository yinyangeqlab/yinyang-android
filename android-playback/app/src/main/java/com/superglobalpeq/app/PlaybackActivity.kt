package com.superglobalpeq.app

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.InsetDrawable
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.RippleDrawable
import android.graphics.drawable.StateListDrawable
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.OpenableColumns
import android.provider.Settings
import android.text.Editable
import android.text.InputFilter
import android.text.InputType
import android.text.SpannableStringBuilder
import android.text.TextWatcher
import android.text.style.ForegroundColorSpan
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.BaseAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
import com.superglobalpeq.app.dsp.EqualizerApoParser
import com.superglobalpeq.app.dsp.PlaybackGain
import com.superglobalpeq.app.model.EqPreset
import com.superglobalpeq.app.model.PeqBand
import com.yinyangeq.qudelixprobe.ReportClient
import rikka.shizuku.Shizuku
import java.io.IOException
import java.text.DateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

class PlaybackActivity : Activity() {
    private enum class Setup { MISSING, STOPPED, UNAUTHORIZED, UNSUPPORTED, READY }
    private enum class Screen { HOME, LIBRARY, REVIEW }

    private val handler = Handler(Looper.getMainLooper())
    private val reader = Executors.newSingleThreadExecutor()
    private val appPackage by lazy {
        packageManager.getPackageInfo(packageName, PackageManager.PackageInfoFlags.of(0))
    }
    private lateinit var appearance: PhoneAppearance
    private lateinit var library: PresetLibrary
    private val account by lazy { AccountEqs.get(this) }
    private lateinit var accountButton: Button
    private var accountDialog: AlertDialog? = null
    private var accountContent: LinearLayout? = null
    private val accountObserver: () -> Unit = { drawAccountEqs() }
    private val expireAccountCode = Runnable { if (!account.busy) account.check(force = true) }
    private lateinit var home: ScrollView
    private lateinit var libraryPanel: FrameLayout
    private lateinit var homeButton: Button
    private lateinit var libraryButton: Button
    private lateinit var companionButton: Button
    private lateinit var rows: PresetRows
    private lateinit var presetList: ListView
    private lateinit var libraryEmpty: TextView
    private lateinit var kindButton: Button
    private lateinit var query: EditText
    private lateinit var reviewName: EditText
    private lateinit var presetSources: LinearLayout
    private lateinit var setupPanel: LinearLayout
    private lateinit var setupHeading: TextView
    private lateinit var setupHint: TextView
    private lateinit var setupAction: Button
    private lateinit var installLinks: LinearLayout
    private lateinit var presetPanel: LinearLayout
    private lateinit var presetHeading: TextView
    private lateinit var presetName: TextView
    private lateinit var presetHint: TextView
    private lateinit var graph: EqCurveView
    private lateinit var graphKey: TextView
    private lateinit var facts: LinearLayout
    private var renderedGainPreset: EqPreset? = null
    private var renderedGainMode: PresetPlaybackMode? = null
    private lateinit var filterDetails: TextView
    private lateinit var toggleFilters: Button
    private lateinit var playbackModes: LinearLayout
    private lateinit var modeButtons: Map<PresetPlaybackMode, Button>
    private lateinit var exportActions: LinearLayout
    private lateinit var reviewForm: LinearLayout
    private lateinit var reviewActions: LinearLayout
    private lateinit var saveReview: Button
    private lateinit var cancelReview: Button
    private lateinit var saveStatus: TextView
    private lateinit var importNote: TextView
    private lateinit var restoreRow: LinearLayout
    private lateinit var listenRow: LinearLayout
    private lateinit var eqButton: Button
    private lateinit var flatButton: Button
    private lateinit var outputNote: TextView
    private lateinit var footer: LinearLayout
    private lateinit var playbackStatus: TextView
    private lateinit var playback: Button
    private lateinit var stop: Button
    private lateinit var reviewStop: Button
    private val short by lazy { resources.configuration.screenHeightDp < 500 }
    private var bugDialog: AlertDialog? = null
    private var settingsDialog: AlertDialog? = null
    private var deletePresetDialog: AlertDialog? = null
    private var themeIndex = PhoneAppearance.SYSTEM
    private var setup: Setup? = null
    private var selected: EqPreset? = null
    private var saved = emptyList<EqPreset>()
    private var screen = Screen.HOME
    private var reviewParent = Screen.HOME
    private var kind: PresetKind? = null
    private var companionReturn = false
    private val accountSummaries = mutableMapOf<AccountEqs.Entry, String>()
    private var keyboardVisible = false
    private var backRegistered = false
    private var playingPresetId: String? = null
    private var incoming: EqPreset? = null
    private var savingPreset = false
    private var saveError = ""
    private var skippedLines = 0
    private var showFilters = false
    private var renderedDetails: EqPreset? = null
    private var importMessage = ""
    private var pendingExport: String? = null
    private var pairedMode = PresetPlaybackMode.BOTH
    private var request = 0
    private val back = OnBackInvokedCallback { backToParent() }
    private val updateSavedPresets = Runnable { reloadLibrary(); refresh() }
    private val libraryListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (PresetLibrary.ownsKey(key)) {
            handler.removeCallbacks(updateSavedPresets)
            handler.post(updateSavedPresets)
        }
    }
    private val permissionListener = Shizuku.OnRequestPermissionResultListener { code, _ ->
        if (code == SHIZUKU_REQUEST) handler.post { setup = null; refresh() }
    }
    private val refreshLoop = object : Runnable {
        override fun run() {
            refresh()
            handler.postDelayed(this, 1000)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        themeIndex = PhoneAppearance.saved(getPreferences(MODE_PRIVATE), this)
        appearance = PhoneAppearance.of(themeIndex, resources.configuration)
        setTheme(appearance.style)
        super.onCreate(savedInstanceState)
        PlaybackService.noteInterruption(this)
        library = PresetLibrary(getPreferences(MODE_PRIVATE))
        selected = library.selected()
        saved = library.load()
        incoming = PresetLibrary.decode(savedInstanceState?.getString("incoming"))
        screen = Screen.entries.getOrElse(savedInstanceState?.getInt("screen") ?: 0) { Screen.HOME }
        if (screen == Screen.REVIEW && incoming == null) screen = Screen.HOME
        reviewParent = if (savedInstanceState?.getBoolean("reviewFromLibrary") == true) Screen.LIBRARY else Screen.HOME
        kind = PresetKind.entries.getOrNull(savedInstanceState?.getInt("kind", -1) ?: -1)
        companionReturn = savedInstanceState?.getBoolean("companionReturn") ?: fromCompanion(intent)
        skippedLines = savedInstanceState?.getInt("skipped") ?: 0
        showFilters = savedInstanceState?.getBoolean("showFilters") ?: false
        importMessage = savedInstanceState?.getString("importMessage").orEmpty()
        pendingExport = savedInstanceState?.getString("pendingExport")
        val modeName = savedInstanceState?.getString("pairedMode") ?: getPreferences(MODE_PRIVATE).getString("pairedMode", null)
        pairedMode = PresetPlaybackMode.entries.firstOrNull { it.name == modeName }
            ?: PlaybackService.status.takeIf { it.activePresetId == selected?.id }?.activeMode
            ?: PresetPlaybackMode.BOTH
        createContent()
        reviewName.setText(savedInstanceState?.getString("reviewName") ?: incoming?.name.orEmpty())
        query.setText(savedInstanceState?.getString("query").orEmpty())
        updateLibrary()
        Shizuku.addRequestPermissionResultListener(permissionListener)
        if (savedInstanceState == null) receive(intent)
        refresh()
        val scroll = savedInstanceState?.getInt("scroll") ?: 0
        home.post { home.scrollTo(0, scroll) }
        presetList.setSelectionFromTop(savedInstanceState?.getInt("listPosition") ?: 0,
            savedInstanceState?.getInt("listOffset") ?: 0)
        if (savedInstanceState?.getBoolean("bugReportOpen") == true) showBugReport()
    }

    override fun onSaveInstanceState(out: Bundle) {
        super.onSaveInstanceState(out)
        incoming?.let { out.putString("incoming", it.toJson().toString()) }
        out.putInt("skipped", skippedLines)
        out.putBoolean("showFilters", showFilters)
        out.putInt("screen", screen.ordinal)
        out.putBoolean("reviewFromLibrary", reviewParent == Screen.LIBRARY)
        out.putBoolean("companionReturn", companionReturn)
        out.putInt("kind", kind?.ordinal ?: -1)
        out.putString("query", query.text.toString())
        out.putString("reviewName", reviewName.text.toString())
        out.putString("importMessage", importMessage)
        out.putString("pendingExport", pendingExport)
        out.putString("pairedMode", pairedMode.name)
        out.putInt("scroll", home.scrollY)
        out.putInt("listPosition", presetList.firstVisiblePosition)
        out.putInt("listOffset", presetList.getChildAt(0)?.top ?: 0)
        out.putBoolean("bugReportOpen", bugDialog?.isShowing == true)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.action == Intent.ACTION_SEND) {
            settingsDialog?.dismiss()
            deletePresetDialog?.dismiss()
        }
        receive(intent)
        refresh()
    }

    // Gestures use OnBackInvokedCallback. This also handles legacy Back key dispatch.
    @SuppressLint("GestureBackNavigation")
    @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
    override fun onBackPressed() {
        if (!backToParent()) super.onBackPressed()
    }

    private fun backToParent(): Boolean {
        if (screen == Screen.HOME) return false
        navigate(if (screen == Screen.REVIEW) reviewParent else Screen.HOME)
        return true
    }

    override fun onResume() {
        super.onResume()
        getPreferences(MODE_PRIVATE).registerOnSharedPreferenceChangeListener(libraryListener)
        reloadLibrary()
        handler.post(refreshLoop)
        account.observe = accountObserver
        drawAccountEqs()
        account.check()
    }

    private fun keepMode(mode: PresetPlaybackMode) {
        pairedMode = mode
        getPreferences(MODE_PRIVATE).edit().putString("pairedMode", mode.name).apply()
    }

    private fun reloadLibrary() {
        val latestSelection = library.selected()
        val latestLibrary = library.load()
        if (latestSelection != selected || latestLibrary != saved) {
            if (latestSelection?.id != selected?.id) keepMode(PresetPlaybackMode.BOTH)
            selected = latestSelection
            saved = latestLibrary
            updateLibrary()
        }
    }

    override fun onPause() {
        if (account.observe === accountObserver) account.observe = null
        handler.removeCallbacks(expireAccountCode)
        getPreferences(MODE_PRIVATE).unregisterOnSharedPreferenceChangeListener(libraryListener)
        handler.removeCallbacks(updateSavedPresets)
        handler.removeCallbacks(refreshLoop)
        super.onPause()
    }

    override fun onDestroy() {
        accountDialog?.dismiss()
        settingsDialog?.dismiss()
        bugDialog?.dismiss()
        deletePresetDialog?.dismiss()
        Shizuku.removeRequestPermissionResultListener(permissionListener)
        if (backRegistered) onBackInvokedDispatcher.unregisterOnBackInvokedCallback(back)
        reader.shutdown()
        handler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    private fun createContent() {
        val root = column().apply {
            setBackgroundColor(appearance.background)
            isFocusableInTouchMode = true
        }
        val bars = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or
            WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
        root.setOnApplyWindowInsetsListener { view, insets ->
            val area = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
            view.setPadding(area.left, area.top, area.right,
                maxOf(area.bottom, insets.getInsets(WindowInsets.Type.ime()).bottom))
            keyboardVisible = insets.isVisible(WindowInsets.Type.ime())
            refreshFooter(PlaybackService.status, setup == Setup.READY)
            insets
        }
        val header = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPaddingRelative(dp(16), dp(4), dp(8), dp(4))
        }
        // A phone on its side has little height, so the sections share the top row and the controls share the bottom one.
        homeButton = segment("Home", action = ::openHome)
        libraryButton = segment("Library") { navigate(Screen.LIBRARY) }
        companionButton = navButton("Back to YYEQ 5K") { finish() }
        val navItems = LinearLayout(this).apply {
            isBaselineAligned = false
            addView(segments(homeButton, libraryButton), LinearLayout.LayoutParams(0, -2, 1.5f))
            addView(companionButton, LinearLayout.LayoutParams(0, -1, 1f).apply { marginStart = dp(8) })
        }
        if (!short) header.addView(ImageView(this).apply {
            setImageResource(R.drawable.brand_header)
            if (appearance.mono) colorFilter = ColorMatrixColorFilter(ColorMatrix().apply { setSaturation(0f) })
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }, dp(46), dp(32))
        if (short) header.addView(navItems, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(8) })
        else header.addView(label("YYEQ PhoneEQ", 18, appearance.ink, true).apply { isAccessibilityHeading = true },
            LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(12) })
        header.addView(button("", action = ::showSettings).apply {
            contentDescription = "Settings"
            tooltipText = "Settings"
            setPaddingRelative(dp(12), dp(12), dp(12), dp(12))
            foreground = getDrawable(R.drawable.ic_settings)?.mutate()?.apply { setTint(appearance.ink) }
            foregroundGravity = Gravity.CENTER
        }, dp(48), dp(48))
        root.addView(header, -1, -2)
        root.addView(divider())

        if (!short) {
            val navigation = FrameLayout(this)
            navItems.setPaddingRelative(dp(16), dp(8), dp(16), dp(8))
            navigation.addView(navItems, FrameLayout.LayoutParams(-1, -2, Gravity.CENTER_HORIZONTAL))
            limitWidth(navigation, navItems)
            root.addView(navigation, -1, -2)
        }

        val body = FrameLayout(this)
        root.addView(body, LinearLayout.LayoutParams(-1, 0, 1f))
        home = ScrollView(this).apply { clipToPadding = false }
        body.addView(home, -1, -1)
        val content = column().apply { setPaddingRelative(dp(16), dp(16), dp(16), dp(24)) }
        home.addView(content, FrameLayout.LayoutParams(-1, -2, Gravity.CENTER_HORIZONTAL))
        limitWidth(home, content)
        content.addView(buildSetup(), LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(16) })
        content.addView(buildPresets(), LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(16) })
        presetSources = LinearLayout(this).apply {
            isBaselineAligned = false
            addView(button("Create EQ", action = ::openGenerator), LinearLayout.LayoutParams(0, -1, 1f))
            addView(button("Import TXT", action = ::openTextFile),
                LinearLayout.LayoutParams(0, -1, 1f).apply { marginStart = dp(8) })
        }
        content.addView(presetSources, -1, -2)
        restoreRow = LinearLayout(this).apply {
            isBaselineAligned = false
            gravity = Gravity.CENTER_VERTICAL
            addView(label("Had PhoneEQ before?", 14, appearance.muted), LinearLayout.LayoutParams(0, -2, 1f))
            addView(button("Restore Library", action = ::chooseLibraryBackup), -2, -2)
        }
        content.addView(restoreRow, spaced(16))
        importNote = label("", 14, appearance.warning).apply {
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        content.addView(importNote, spaced(16))
        libraryPanel = buildLibrary()
        body.addView(libraryPanel, -1, -1)

        val bottom = FrameLayout(this)
        footer = column()
        footer.addView(divider())
        val words = column()
        val controls = column()
        footer.addView(LinearLayout(this).apply {
            orientation = if (short) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            setPaddingRelative(dp(16), dp(if (short) 0 else 8), dp(16), dp(if (short) 8 else 12))
            addView(words, if (short) LinearLayout.LayoutParams(0, -2, 1f).apply { topMargin = dp(8); marginEnd = dp(16) }
                else LinearLayout.LayoutParams(-1, -2))
            addView(controls, if (short) LinearLayout.LayoutParams(0, -2, 1f) else LinearLayout.LayoutParams(-1, -2))
        }, -1, -2)
        bottom.addView(footer, FrameLayout.LayoutParams(-1, -2, Gravity.CENTER_HORIZONTAL))
        if (!short) limitWidth(bottom, footer)
        playbackStatus = label("", 16, appearance.ink, true).apply {
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        words.addView(playbackStatus)
        saveStatus = label("", 14, appearance.ink).apply {
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        words.addView(saveStatus)
        cancelReview = navButton("Cancel") { navigate(reviewParent) }
        saveReview = navButton("Save & Select", prominent = true, action = ::acceptPreset)
        reviewActions = LinearLayout(this).apply {
            isBaselineAligned = false
            addView(cancelReview, LinearLayout.LayoutParams(0, -1, 1f))
            addView(saveReview, LinearLayout.LayoutParams(0, -1, 1f).apply { marginStart = dp(8) })
            reviewStop = stopButton()
            addView(reviewStop, LinearLayout.LayoutParams(-2, -1).apply { marginStart = dp(8) })
        }
        controls.addView(reviewActions, spaced(8))
        outputNote = label("", 14, appearance.muted)
        words.addView(outputNote, spaced(4))
        eqButton = segment("EQ") { listen(PlaybackService.EQ) }
        flatButton = segment("Flat") { listen(PlaybackService.FLAT) }
        stop = stopButton()
        listenRow = LinearLayout(this).apply {
            isBaselineAligned = false
            gravity = Gravity.CENTER_VERTICAL
            addView(segments(eqButton, flatButton), LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(8) })
            addView(stop, LinearLayout.LayoutParams(-2, -1))
        }
        controls.addView(listenRow, spaced(8))
        playback = button("Start PhoneEQ", prominent = true, action = ::startPlayback)
        controls.addView(playback, spaced(8))
        root.addView(bottom, -1, -2)
        setContentView(root)
        window.setDecorFitsSystemWindows(false)
        window.statusBarColor = appearance.background
        window.navigationBarColor = appearance.background
        root.post { root.windowInsetsController?.setSystemBarsAppearance(if (appearance.light) bars else 0, bars) }
        root.requestApplyInsets()
    }

    private fun buildSetup(): LinearLayout = panel().apply {
        setupHeading = label("", 18, appearance.ink, true).apply {
            isAccessibilityHeading = true
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        addView(setupHeading)
        setupHint = label("", 14, appearance.muted)
        addView(setupHint, spaced(4))
        setupAction = button("Open Shizuku", prominent = true, action = ::openShizuku)
        addView(setupAction, spaced(16))
        installLinks = column().apply {
            addView(button("Get Shizuku on Google Play", prominent = true) {
                openLink("https://play.google.com/store/apps/details?id=moe.shizuku.privileged.api")
            }, -1, -2)
            addView(button("Get Shizuku on GitHub") {
                openLink("https://github.com/RikkaApps/Shizuku/releases")
            }, spaced(8))
        }
        addView(installLinks, spaced(16))
        addView(button("Setup Guide") { openLink("https://shizuku.rikka.app/guide/setup/") }, spaced(8))
    }.also { setupPanel = it }

    private fun buildPresets(): LinearLayout = column().apply {
        presetHeading = label("Review EQ", 24, appearance.ink, true).apply { isAccessibilityHeading = true }
        addView(presetHeading, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) })
        addView(panel().apply {
            presetName = label("", 18, appearance.ink, true).apply { isAccessibilityHeading = true }
            addView(presetName, -1, -2)
            reviewForm = column().apply {
                reviewName = textInput("Name", 100, EditorInfo.IME_ACTION_DONE).apply {
                    id = View.generateViewId()
                }
                addView(label("Name", 14, appearance.muted).apply { labelFor = reviewName.id })
                addView(reviewName, spaced(4))
            }
            addView(reviewForm, -1, -2)
            presetHint = label("", 14, appearance.muted)
            addView(presetHint, spaced(4))
            graph = EqCurveView(this@PlaybackActivity, appearance)
            addView(graph, spaced(12))
            graphKey = label("", 12, appearance.muted).apply { importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO }
            addView(graphKey, spaced(4))
            // With large text the longest choice gets its own row.
            val narrow = resources.configuration.run { screenWidthDp < 360 || fontScale >= 1.3f }
            modeButtons = PresetPlaybackMode.entries.associateWith { mode -> segment(mode.short) { chooseMode(mode) } }
            playbackModes = segments(*modeButtons.values.toTypedArray(), stacked = narrow)
            addView(playbackModes, spaced(12))
            facts = column()
            renderedGainPreset = null
            addView(facts, spaced(8))
            toggleFilters = button("Show Filters") {
                showFilters = !showFilters
                refresh()
            }
            addView(toggleFilters, spaced(12))
            filterDetails = label("", 14, appearance.ink)
            addView(filterDetails, spaced(8))
            exportActions = LinearLayout(this@PlaybackActivity).apply {
                isBaselineAligned = false
                addView(navButton("Copy Filters") {
                    selected?.let { copyToClipboard("PhoneEQ filters", PresetInput.export(it)) }
                }, LinearLayout.LayoutParams(0, -1, 1f))
                addView(navButton("Export TXT", action = ::exportPreset),
                    LinearLayout.LayoutParams(0, -1, 1f).apply { marginStart = dp(8) })
            }
            addView(exportActions, spaced(8))
        }, -1, -2)
    }.also { presetPanel = it }

    private fun buildLibrary(): FrameLayout = FrameLayout(this).apply {
        val content = column().apply {
            setPaddingRelative(dp(16), dp(16), dp(16), dp(8))
            val config = resources.configuration
            val scrollTools = short || config.fontScale >= 1.5f
            accountButton = button("Account EQs", action = ::showAccountEqs)
            if (scrollTools) addView(accountButton)
            val controls = column().apply {
                if (!scrollTools)
                    addView(label("Library", 24, appearance.ink, true).apply { isAccessibilityHeading = true })
                query = textInput("Search presets", 100, EditorInfo.IME_ACTION_SEARCH)
                query.addTextChangedListener(object : TextWatcher {
                    override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                    override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = updateLibrary(resetScroll = !scrollTools)
                    override fun afterTextChanged(s: Editable?) = Unit
                })
                addView(query, spaced(8))
                val tools = LinearLayout(this@PlaybackActivity).apply {
                    isBaselineAligned = false
                    kindButton = button("All Presets", action = ::chooseKind)
                    addView(kindButton, LinearLayout.LayoutParams(0, -1, 1f))
                    addView(button("Create EQ", action = ::openGenerator),
                        LinearLayout.LayoutParams(0, -1, 1f).apply { marginStart = dp(8) })
                    addView(button("Import TXT", action = ::openTextFile),
                        LinearLayout.LayoutParams(0, -1, 1f).apply { marginStart = dp(8) })
                }
                addView(tools, spaced(8))
                if (!scrollTools) addView(accountButton, spaced(8))
            }
            if (!scrollTools) addView(controls)
            val results = FrameLayout(this@PlaybackActivity)
            addView(results, LinearLayout.LayoutParams(-1, 0, 1f).apply { topMargin = dp(8) })
            rows = PresetRows()
            presetList = ListView(this@PlaybackActivity).apply {
                itemsCanFocus = true
                divider = android.graphics.drawable.ColorDrawable(appearance.line)
                dividerHeight = dp(1)
            }
            results.addView(presetList, -1, -1)
            libraryEmpty = label("", 16, appearance.muted).apply {
                setPaddingRelative(0, dp(16), 0, dp(16))
                accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
            }
            if (scrollTools) {
                // A hidden list header keeps its height, so the message sits in a frame that shrinks with it.
                presetList.addHeaderView(FrameLayout(this@PlaybackActivity).apply { addView(libraryEmpty) }, null, false)
                while (controls.childCount > 0) {
                    val tool = controls.getChildAt(0)
                    val margin = (tool.layoutParams as LinearLayout.LayoutParams).topMargin
                    controls.removeViewAt(0)
                    val row = FrameLayout(this@PlaybackActivity).apply {
                        addView(tool, FrameLayout.LayoutParams(-1, -2).apply { topMargin = margin })
                    }
                    presetList.addFooterView(row, null, false)
                }
            } else {
                results.addView(libraryEmpty, -1, -2)
                presetList.emptyView = libraryEmpty
            }
            presetList.adapter = rows
        }
        addView(content, FrameLayout.LayoutParams(-1, -1, Gravity.CENTER_HORIZONTAL))
        limitWidth(this, content)
    }

    private fun showAccountEqs() {
        val content = column().apply {
            setPaddingRelative(dp(24), dp(4), dp(24), dp(8))
        }
        val scroll = ScrollView(this).apply { addView(content) }
        accountContent = content
        accountDialog = AlertDialog.Builder(this).setTitle("Account EQs")
            .setView(scroll).setNegativeButton("Close", null).create().also { dialog ->
                dialog.setOnDismissListener { accountContent = null; accountDialog = null }
                dialog.show()
                dialog.dressed()
            }
        drawAccountEqs()
    }

    private fun drawAccountEqs() {
        accountButton.text = if (account.entries.isEmpty()) "Account EQs" else "Account EQs (${account.entries.size})"
        handler.removeCallbacks(expireAccountCode)
        val approval = account.approval
        if (!account.busy && approval != null) {
            val remaining = approval.issued + 600_000 - System.currentTimeMillis()
            handler.postDelayed(expireAccountCode, remaining.coerceAtLeast(0))
        }
        val content = accountContent ?: return
        content.removeAllViews()
        fun copy(text: String) {
            content.addView(label(text, 16, appearance.ink), spaced(8))
        }
        fun action(text: String, perform: () -> Unit) {
            content.addView(button(text, action = perform), spaced(8))
        }
        copy(if (account.busy) "Checking account EQs…" else when (account.state) {
            AccountEqs.State.UNLINKED -> "Link your Sync account to read saved website EQs and their Channel Match. PhoneEQ keeps a copy for offline use. Presets you save on this phone stay after disconnecting."
            AccountEqs.State.WAITING -> "Waiting for approval. Compare this code in your browser within 10 minutes."
            AccountEqs.State.LINKED -> if (account.entries.isEmpty()) "No EQs are saved to your Sync account yet."
                else "Choose an EQ to review and save a phone preset."
            AccountEqs.State.PAUSED -> "Account access is unavailable. Sync may be off or this phone’s access may have been removed. Turn Sync back on to use an active link again."
            AccountEqs.State.OFFLINE -> if (account.entries.isEmpty()) "Couldn’t reach account Sync. Try again when you’re online."
                else "Offline. Showing the last downloaded account EQs."
            AccountEqs.State.ERROR -> "Couldn’t verify the account library. Try checking again."
            AccountEqs.State.EXPIRED -> "This code expired. Get a new code to link your account."
            AccountEqs.State.CANCELLED -> "Approval was cancelled. Do not approve the old code. Get a new code to link your account."
            AccountEqs.State.WRONG_APP -> "The website did not grant PhoneEQ access. Try again when PhoneEQ linking is available."
        })
        if (!account.busy && account.disconnectUnconfirmed) copy("The old link may still be active on the website. Remove it under Linked Phones.")
        if (!account.busy && approval != null) {
            content.addView(label(approval.code, 24, appearance.ink, true), spaced(8))
            action("Open Approval in Browser") { openAccountApproval(approval, false) }
            action("Share Approval Link") { openAccountApproval(approval, true) }
        }
        if (!account.busy && (account.hasLink || approval != null || account.state == AccountEqs.State.ERROR))
            action("Check Again") { account.check(force = true) }
        for (entry in account.entries) {
            val text = entry.text
            if (text == null) {
                copy("${entry.name} · EQ unavailable")
            } else {
                action("${entry.name}\n${accountSummary(entry, text)}") {
                    accountDialog?.dismiss()
                    stagePreset(entry.matchOmitted) { PresetInput.parse(text, entry.name) }
                }
            }
        }
        if (account.busy) return
        if (account.hasLink) action("Disconnect", account::disconnect)
        else if (approval != null) action("Cancel Request", account::cancelRequest)
        if (!account.hasLink || account.state == AccountEqs.State.PAUSED) {
            action(when {
                account.hasLink -> "Link Again"
                approval != null || account.state == AccountEqs.State.EXPIRED -> "Get a New Code"
                else -> "Link Account"
            }) { account.startLink() }
        }
    }

    /** What the listener can compare with the website before opening the EQ. */
    private fun accountSummary(entry: AccountEqs.Entry, text: String): String = accountSummaries.getOrPut(entry) {
        val preset = runCatching { PresetInput.parse(text, entry.name).preset }.getOrNull() ?: return@getOrPut "Cannot be read"
        val match = when {
            entry.matchOmitted -> "Channel Match left out"
            PresetKind.of(preset) == PresetKind.MAIN -> "no Channel Match"
            else -> "with Channel Match"
        }
        if (PresetKind.of(preset) == PresetKind.CHANNEL) "Channel Match only"
        else "Preamp ${PresetText.setting(preset.commonPreampDb)}, $match"
    }

    private fun openAccountApproval(approval: AccountEqs.Approval, share: Boolean) {
        val intent = if (share) {
            Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain")
                .putExtra(Intent.EXTRA_TEXT, approval.url), "Share approval link")
        } else Intent(Intent.ACTION_VIEW, Uri.parse(approval.url))
        try {
            startActivity(intent)
        } catch (_: ActivityNotFoundException) {
            notifyUser("No app could open the approval link.")
        }
    }

    private fun selectPreset(id: String) {
        val preset = library.select(id) ?: return
        if (selected?.id != preset.id) keepMode(PresetPlaybackMode.BOTH)
        selected = preset
        showFilters = false
        updateLibrary()
        navigate(Screen.HOME)
        home.scrollTo(0, 0)
    }

    private fun confirmDeletePreset(preset: EqPreset) {
        val message = buildString {
            append("Delete “${preset.name}” from your library?")
            if (PlaybackService.status.activePresetId == preset.id) {
                append("\n\nIt keeps playing until you stop PhoneEQ.")
            }
        }
        deletePresetDialog = AlertDialog.Builder(this)
            .setTitle("Delete preset?")
            .setMessage(message)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Delete") { _, _ ->
                reader.execute {
                    val result = runCatching { library.delete(preset.id) }
                    handler.post {
                        if (isDestroyed) return@post
                        reloadLibrary()
                        refresh()
                        Toast.makeText(this, result.fold(
                            onSuccess = { if (it) "Preset deleted." else "This preset is no longer in your library." },
                            onFailure = { "Could not delete the preset. Try again." }
                        ), Toast.LENGTH_SHORT).show()
                    }
                }
            }
            .setOnDismissListener { deletePresetDialog = null }
            .show().dressed()
    }

    private inner class PresetRows : BaseAdapter() {
        var items = emptyList<EqPreset>()
        var nameCounts = emptyMap<String, Int>()
        private val savedAtFormat = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.MEDIUM)
        override fun getCount(): Int = items.size
        override fun getItem(position: Int): EqPreset = items[position]
        override fun getItemId(position: Int): Long = position.toLong()

        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val row = convertView as? LinearLayout ?: LinearLayout(this@PlaybackActivity).apply {
                gravity = Gravity.CENTER_VERTICAL
                isBaselineAligned = false
                setPaddingRelative(0, dp(4), dp(4), dp(4))
                val title = column().apply {
                    setPaddingRelative(dp(12), dp(8), dp(12), dp(8))
                    minimumHeight = dp(48)
                    isFocusable = true
                    isScreenReaderFocusable = true
                    val feedback = obtainStyledAttributes(intArrayOf(android.R.attr.selectableItemBackground))
                    background = feedback.getDrawable(0)
                    feedback.recycle()
                    addView(label("", 16, appearance.ink, true))
                    addView(label("", 14, appearance.muted))
                }
                addView(title, LinearLayout.LayoutParams(0, -2, 1f))
                addView(button("Delete") {}, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(8) })
            }
            val preset = getItem(position)
            val isSelected = preset.id == selected?.id
            val state = when (preset.id) {
                playingPresetId -> if (PlaybackService.status.flat) " · Flat" else " · Playing"
                selected?.id -> " · Selected"
                else -> ""
            }
            row.background = if (isSelected) box(appearance.active, appearance.control, CONTROL) else null
            row.isActivated = isSelected
            val title = row.getChildAt(0) as LinearLayout
            (title.getChildAt(0) as TextView).text = preset.name
            val savedDetails = if ((nameCounts[preset.name] ?: 0) > 1) {
                val target = preset.fit?.target?.takeIf { it.isNotBlank() }
                listOfNotNull(target, savedAtFormat.format(Date(preset.updatedAtEpochMs))).joinToString(" · ")
            } else ""
            val match = if (preset.matchLeftOut) "Channel Match left out" else ""
            val summary = listOf(PresetKind.of(preset).label + state, match, savedDetails)
                .filter(String::isNotEmpty).joinToString("\n")
            (title.getChildAt(1) as TextView).text = summary
            title.setOnClickListener { selectPreset(preset.id) }
            (row.getChildAt(1) as Button).apply {
                contentDescription = listOf("Delete ${preset.name}", savedDetails).filter(String::isNotEmpty).joinToString(", ")
                setOnClickListener { confirmDeletePreset(preset) }
            }
            return row
        }
    }

    private fun textInput(hintText: String, maxLength: Int, action: Int) = EditText(this).apply {
        hint = hintText
        setSingleLine()
        inputType = InputType.TYPE_CLASS_TEXT
        imeOptions = action or EditorInfo.IME_FLAG_NO_EXTRACT_UI
        filters = arrayOf(InputFilter.LengthFilter(maxLength))
        textSize = 16f
        minHeight = dp(48)
        setPaddingRelative(dp(12), dp(8), dp(12), dp(8))
        setTextColor(appearance.ink)
        setHintTextColor(appearance.hint)
        background = StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_focused), box(appearance.panel, appearance.accent, CONTROL, 2))
            addState(intArrayOf(), box(appearance.panel, appearance.field, CONTROL))
        }
        setOnEditorActionListener { _, id, _ ->
            if (id == action) hideKeyboard()
            id == action
        }
    }

    private fun chooseKind() {
        val kinds = listOf<PresetKind?>(null) + PresetKind.entries
        AlertDialog.Builder(this).setTitle("Filter Presets")
            .setSingleChoiceItems(kinds.map { it?.label ?: "All Presets" }.toTypedArray(), kinds.indexOf(kind)) { dialog, index ->
                kind = kinds[index]
                updateLibrary(resetScroll = true)
                dialog.dismiss()
            }.setNegativeButton("Cancel", null).show().dressed()
    }

    private fun updateLibrary(resetScroll: Boolean = false) {
        val terms = query.text.toString().trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        val chosen = kind
        rows.nameCounts = saved.groupingBy(EqPreset::name).eachCount()
        rows.items = saved.filter { preset ->
            val type = PresetKind.of(preset)
            val fields = listOf(preset.name, type.label) + preset.fit?.let {
                listOf(it.device, it.tips, it.size, it.target, it.fitter)
            }.orEmpty()
            (chosen == null || chosen == type) && terms.all { term ->
                fields.any { it.contains(term, ignoreCase = true) }
            }
        }
        kindButton.update(chosen?.label ?: "All Presets")
        kindButton.contentDescription = "Filter presets, ${kindButton.text}"
        libraryEmpty.update(if (saved.isEmpty()) "Create an EQ, import a TXT file or open a fit from YYEQ 5K to save a preset."
            else "No matching presets.")
        if (presetList.emptyView == null) libraryEmpty.visible(rows.items.isEmpty())
        rows.notifyDataSetChanged()
        if (resetScroll) presetList.setSelection(0)
    }

    private fun hideKeyboard() {
        currentFocus?.let { focused ->
            getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(focused.windowToken, 0)
            focused.clearFocus()
        }
    }

    private fun navigate(next: Screen) {
        if (screen == next || savingPreset) return
        hideKeyboard()
        if (screen == Screen.REVIEW) {
            incoming = null
            saveError = ""
            skippedLines = 0
            showFilters = false
        }
        screen = next
        refresh()
    }

    private fun openHome() {
        navigate(Screen.HOME)
        home.scrollTo(0, 0)
    }

    @Suppress("DEPRECATION")
    private fun openGenerator() {
        try {
            startActivityForResult(Intent(this, AutoEqActivity::class.java)
                .putExtra(AutoEqActivity.THEME, themeIndex), GENERATE_EQ)
        } catch (_: ActivityNotFoundException) {
            notifyUser("Could not open Create EQ.")
        }
    }

    private fun openTextFile() {
        try {
            startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                .setType("text/plain"), OPEN_TXT)
        } catch (_: ActivityNotFoundException) {
            notifyUser("Could not open the Android file picker.")
        }
    }

    private fun column() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    private fun panel() = column().apply {
        background = box(appearance.panel, appearance.line, PANEL)
        setPaddingRelative(dp(16), dp(16), dp(16), dp(16))
    }

    private fun divider() = View(this).apply {
        setBackgroundColor(appearance.line)
        layoutParams = LinearLayout.LayoutParams(-1, dp(1))
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    private fun limitWidth(parent: FrameLayout, child: View) {
        parent.addOnLayoutChangeListener { view, _, _, _, _, _, _, _, _ ->
            val width = minOf(view.width, dp(650))
            if (width > 0 && child.layoutParams.width != width) {
                child.layoutParams = child.layoutParams.apply { this.width = width }
            }
        }
    }

    private fun spaced(top: Int, width: Int = -1) =
        LinearLayout.LayoutParams(width, -2).apply { topMargin = dp(top) }

    private fun label(value: String, size: Int, color: Int, bold: Boolean = false) = TextView(this).apply {
        text = value
        textSize = size.toFloat()
        setTextColor(color)
        if (bold) typeface = MEDIUM
    }

    private fun button(value: String, prominent: Boolean = false, action: () -> Unit) = Button(this).apply {
        text = value
        textSize = 14f
        typeface = MEDIUM
        isAllCaps = false
        minHeight = dp(48)
        minimumWidth = dp(48)
        setPaddingRelative(dp(16), dp(8), dp(16), dp(8))
        stateListAnimator = null
        val color = if (prominent) appearance.main else appearance.panel
        background = RippleDrawable(ColorStateList.valueOf(appearance.ink and 0xffffff or 0x30000000), StateListDrawable().apply {
            addState(intArrayOf(-android.R.attr.state_enabled), box(appearance.active, appearance.line, CONTROL))
            addState(intArrayOf(android.R.attr.state_focused), focused(color, if (prominent) appearance.mainInk else appearance.ink, CONTROL))
            addState(intArrayOf(), box(color, if (prominent) color else appearance.control, CONTROL))
        }, null)
        setTextColor(ColorStateList(
            arrayOf(intArrayOf(-android.R.attr.state_enabled), intArrayOf()),
            intArrayOf(appearance.hint, if (prominent) appearance.mainInk else appearance.ink)
        ))
        setOnClickListener { action() }
    }

    /** The website's section switch: one quiet row, with the chosen section as a solid pill. */
    private fun segments(vararg choices: Button, stacked: Boolean = false) = column().apply {
        // Two rows cannot be fully round without cutting into the choices.
        background = box(appearance.panel, appearance.control, if (stacked) SHEET else ROUND)
        setPaddingRelative(dp(4), dp(4), dp(4), dp(4))
        val row = LinearLayout(this@PlaybackActivity).apply { isBaselineAligned = false }
        addView(row, -1, -2)
        choices.forEachIndexed { index, choice ->
            if (stacked && index == choices.lastIndex) addView(choice, spaced(4))
            else row.addView(choice, LinearLayout.LayoutParams(0, -1, 1f))
        }
    }

    private fun segment(value: String, action: () -> Unit) = button(value, action = action).apply {
        setPaddingRelative(dp(8), dp(8), dp(8), dp(8))
        background = RippleDrawable(ColorStateList.valueOf(appearance.ink and 0xffffff or 0x30000000), StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_selected, android.R.attr.state_focused),
                focused(appearance.main, appearance.mainInk, ROUND))
            addState(intArrayOf(android.R.attr.state_selected), box(appearance.main, appearance.main, ROUND))
            addState(intArrayOf(android.R.attr.state_focused), focused(appearance.panel, appearance.ink, ROUND))
            addState(intArrayOf(), box(0, 0, ROUND))
        }, box(appearance.main, appearance.main, ROUND))
        setTextColor(ColorStateList(arrayOf(intArrayOf(android.R.attr.state_selected), intArrayOf()),
            intArrayOf(appearance.mainInk, appearance.muted)))
    }

    /** A ring inside the button, so keyboard focus shows on light and dark fills alike. */
    private fun focused(fill: Int, ring: Int, radius: Int) = LayerDrawable(arrayOf(
        box(fill, if (fill == appearance.panel) appearance.control else fill, radius),
        InsetDrawable(box(0, ring, radius - 4, 2), dp(4))))

    private fun navButton(value: String, prominent: Boolean = false, action: () -> Unit) =
        button(value, prominent, action).apply { setPaddingRelative(dp(8), dp(8), dp(8), dp(8)) }

    private fun box(fill: Int, stroke: Int, radius: Int, width: Int = 1) = GradientDrawable().apply {
        setColor(fill)
        cornerRadius = dp(radius).toFloat()
        setStroke(dp(width), stroke)
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density + .5f).toInt()

    private fun showSettings() {
        val content = column().apply { setPaddingRelative(dp(24), dp(8), dp(24), dp(8)) }
        fun action(text: String, enabled: Boolean = true, perform: () -> Unit) {
            content.addView(button(text) { settingsDialog?.dismiss(); perform() }.apply { isEnabled = enabled }, spaced(8))
        }
        action("Theme: ${PhoneAppearance.name(themeIndex)}") { chooseTheme() }
        action("Back Up Library", saved.isNotEmpty(), ::chooseLibraryBackupDestination)
        action("Restore Library", perform = ::chooseLibraryBackup)
        action("Report a Bug", perform = ::showBugReport)
        action("Quve Source") { openLink("https://github.com/nanbeimerco/Quve/tree/v1.0.2") }
        content.addView(label("PhoneEQ ${appPackage.versionName}, build ${appPackage.longVersionCode}. " +
            "It uses the Quve audio engine by nanbeimerco.", 14, appearance.muted), spaced(16))
        settingsDialog = AlertDialog.Builder(this).setTitle("Settings").setView(ScrollView(this).apply { addView(content) })
            .setNegativeButton("Close", null).show().dressed().also { it.setOnDismissListener { settingsDialog = null } }
    }

    private fun chooseTheme(title: String = "Theme", choices: List<Pair<Int, String>> = PhoneAppearance.choices) {
        val dialog = AlertDialog.Builder(this).setTitle(title)
            .setSingleChoiceItems(choices.map { it.second }.toTypedArray(), choices.indexOfFirst { it.first == themeIndex }) { dialog, index ->
                dialog.dismiss()
                val chosen = choices[index].first
                if (chosen != themeIndex) {
                    PhoneAppearance.save(getPreferences(MODE_PRIVATE), chosen)
                    recreate()
                }
            }.setNegativeButton("Close", null)
        if (choices === PhoneAppearance.choices)
            dialog.setNeutralButton("More Themes") { _, _ -> chooseTheme("More Themes", PhoneAppearance.moreChoices) }
        dialog.show().dressed()
    }

    /** Gives a system dialog the app's surface and plain button labels. */
    private fun AlertDialog.dressed() = apply {
        window?.setBackgroundDrawable(InsetDrawable(box(appearance.raised, appearance.line, SHEET), dp(16)))
        for (which in listOf(AlertDialog.BUTTON_POSITIVE, AlertDialog.BUTTON_NEGATIVE, AlertDialog.BUTTON_NEUTRAL)) {
            getButton(which)?.apply { isAllCaps = false; textSize = 14f; setTextColor(appearance.ink) }
        }
    }

    private fun openLink(url: String) {
        try { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
        catch (_: ActivityNotFoundException) { importMessage = "Open the link in a browser."; refresh() }
    }

    private fun showBugReport() {
        val app = appPackage
        val shizukuVersion = runCatching {
            packageManager.getPackageInfo(SHIZUKU_PACKAGE, PackageManager.PackageInfoFlags.of(0)).versionName
        }.getOrNull()
        val shizukuStatus = when (shizukuSetup()) {
            Setup.MISSING -> "not installed"
            Setup.STOPPED -> "not running"
            Setup.UNAUTHORIZED -> "running via debugging, access not granted"
            Setup.UNSUPPORTED -> "running in an unsupported mode"
            Setup.READY -> "running via debugging, access granted"
        }
        val outputs = getSystemService(AudioManager::class.java)
            .getDevices(AudioManager.GET_DEVICES_OUTPUTS).map { outputName(it.type) }.distinct().sorted()
        val report = buildString {
            appendLine("PhoneEQ ${app.versionName} (build ${app.longVersionCode})")
            appendLine("${Build.MANUFACTURER} ${Build.MODEL} · Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
            appendLine("Android build ${Build.DISPLAY}")
            appendLine("Android security patch ${Build.VERSION.SECURITY_PATCH}")
            appendLine("Shizuku: $shizukuStatus${shizukuVersion?.let { " (version $it)" }.orEmpty()}")
            val notifications = if (PlaybackService.notificationsEnabled(this@PlaybackActivity)) "enabled" else "disabled"
            appendLine("Playback notifications $notifications")
            appendLine("Available audio outputs: ${outputs.joinToString().ifEmpty { "none reported" }}")
            appendLine()
            append(PlaybackService.lastStartup(this@PlaybackActivity) ?: "No playback startup recorded yet.")
        }
        val dialog = AlertDialog.Builder(this)
            .setTitle("Report a Bug")
            .setMessage("Copy these details and share them with the person helping you.\n\n$report")
            .setNegativeButton("Close", null)
            .setPositiveButton("Copy Details") { _, _ ->
                copyToClipboard("PhoneEQ diagnostics", report)
            }
        if (ReportClient.available(this)) {
            dialog.setNeutralButton("Review Report") { _, _ ->
                val data = ReportClient.deviceDiagnostics()
                val status = PlaybackService.status
                ReportClient.field(data, "shizuku", shizukuStatus)
                ReportClient.field(data, "shizukuVersion", shizukuVersion)
                ReportClient.field(data, "notifications", PlaybackService.notificationsEnabled(this))
                ReportClient.field(data, "availableOutputs", outputs.joinToString())
                val route = PlaybackService.lastOutputType
                ReportClient.field(data, "activeRoute", if (route < 0) "unknown" else outputName(route))
                ReportClient.field(data, "playbackMode", (status.activeMode ?: selected?.let {
                    PresetPlaybackMode.forPreset(it, pairedMode)
                })?.name)
                ReportClient.field(data, "playback", if (status.running) "running" else if (status.busy) "starting" else "off")
                ReportClient.field(data, "startup", startupEvents(PlaybackService.lastStartup(this)))
                ReportClient.show(this, "phone-eq", data)
            }
        }
        bugDialog = dialog.show().dressed().also { it.setOnDismissListener { bugDialog = null } }
    }

    private fun startupEvents(trace: String?): String =
        trace?.lineSequence()?.mapNotNull { line ->
            when {
                "Audio policy registration returned" in line -> "policy rejected"
                "Audio policy registered" in line -> "policy registered"
                "capture" in line && "failed" in line -> "capture failed"
                "capture" in line && "recording state" in line -> "capture checked"
                "No capture route started" in line -> "no route"
                "Playback output initialized" in line -> "output initialized"
                "Playback processing started" in line -> "processing started"
                "AudioRecord.read error" in line -> "capture read error"
                "AudioTrack.write error" in line -> "output write error"
                "Playback access changed" in line -> "access changed"
                "Shizuku" in line -> "Shizuku unavailable"
                else -> null
            }
        }?.take(20)?.joinToString(", ")?.ifEmpty { "none" } ?: "none"

    private fun copyToClipboard(label: String, text: String) {
        getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText(label, text))
    }

    private fun outputName(type: Int): String = when (type) {
        AudioDeviceInfo.TYPE_BUILTIN_SPEAKER, AudioDeviceInfo.TYPE_BUILTIN_SPEAKER_SAFE -> "Speaker"
        AudioDeviceInfo.TYPE_BUILTIN_EARPIECE -> "Earpiece"
        AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_WIRED_HEADSET -> "Wired headphones"
        AudioDeviceInfo.TYPE_USB_DEVICE, AudioDeviceInfo.TYPE_USB_HEADSET, AudioDeviceInfo.TYPE_USB_ACCESSORY -> "USB audio"
        AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
        AudioDeviceInfo.TYPE_BLE_HEADSET, AudioDeviceInfo.TYPE_BLE_SPEAKER, AudioDeviceInfo.TYPE_BLE_BROADCAST -> "Bluetooth audio"
        AudioDeviceInfo.TYPE_HEARING_AID -> "Hearing aid"
        AudioDeviceInfo.TYPE_HDMI, AudioDeviceInfo.TYPE_HDMI_ARC, AudioDeviceInfo.TYPE_HDMI_EARC -> "HDMI"
        else -> "Android output type $type"
    }

    private fun shizukuSetup(): Setup {
        if (Shizuku.pingBinder()) return runCatching {
            if (Shizuku.getUid() != 2000) Setup.UNSUPPORTED
            else if (Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED) Setup.READY
            else Setup.UNAUTHORIZED
        }.getOrDefault(Setup.STOPPED)
        return if (packageManager.getLaunchIntentForPackage(SHIZUKU_PACKAGE) != null) Setup.STOPPED else Setup.MISSING
    }

    private fun openShizuku() {
        // Shizuku can stop between the check and the request.
        val asked = runCatching {
            val ask = shizukuSetup() == Setup.UNAUTHORIZED && !Shizuku.shouldShowRequestPermissionRationale()
            if (ask) Shizuku.requestPermission(SHIZUKU_REQUEST)
            ask
        }.getOrDefault(false)
        if (asked) return
        val launcher = packageManager.getLaunchIntentForPackage(SHIZUKU_PACKAGE)
        if (launcher != null) startActivity(launcher) else openLink("https://shizuku.rikka.app/guide/setup/")
    }

    private fun renderSetup(next: Setup) {
        setup = next
        if (next == Setup.READY) return
        val manualGrant = next == Setup.UNAUTHORIZED &&
            runCatching { Shizuku.shouldShowRequestPermissionRationale() }.getOrDefault(false)
        setupHeading.text = when (next) {
            Setup.MISSING -> "Install Shizuku"
            Setup.STOPPED -> "Start Shizuku"
            Setup.UNAUTHORIZED -> "Allow PhoneEQ"
            Setup.UNSUPPORTED -> "Restart Shizuku with Wireless Debugging"
            Setup.READY -> ""
        }
        setupHint.text = when (next) {
            Setup.MISSING -> "Step 1 of 3. PhoneEQ changes the sound of other apps through Shizuku, a free app. You can create and save EQs without it."
            Setup.STOPPED -> "Step 2 of 3. In Shizuku, start it with Wireless debugging, then come back. Android stops it when the phone restarts."
            Setup.UNSUPPORTED -> "Step 2 of 3. Shizuku is running with root access. PhoneEQ needs it started with Wireless debugging."
            Setup.UNAUTHORIZED -> if (manualGrant)
                "Step 3 of 3. In Shizuku, open Authorized applications and turn on YYEQ PhoneEQ."
                else "Step 3 of 3. Choose “Allow all the time” when Shizuku asks. Your sound stays the same until you tap Start PhoneEQ."
            Setup.READY -> ""
        }
        installLinks.visible(next == Setup.MISSING)
        setupAction.visible(next != Setup.MISSING)
        setupAction.text = if (next == Setup.UNAUTHORIZED && !manualGrant) "Allow Access" else "Open Shizuku"
    }

    private fun refresh() {
        val state = PlaybackService.status
        val next = shizukuSetup()
        val justAuthorized = setup != Setup.READY && next == Setup.READY
        if (setup != next) renderSetup(next)
        val ready = next == Setup.READY
        val reviewing = screen == Screen.REVIEW
        val browsing = screen == Screen.LIBRARY
        val preset = if (reviewing) incoming else selected
        home.visible(!browsing)
        libraryPanel.visible(browsing)
        homeButton.isSelected = screen == Screen.HOME
        libraryButton.isSelected = browsing
        companionButton.visible(companionReturn)
        setupPanel.visible(!ready && !reviewing && !browsing)
        presetPanel.visible(!browsing && (reviewing || ready || preset != null))
        if (justAuthorized && screen == Screen.HOME) home.post { home.scrollTo(0, 0) }
        presetSources.visible(!reviewing)
        restoreRow.visible(!reviewing && saved.isEmpty())
        if (backRegistered != (screen != Screen.HOME)) {
            backRegistered = screen != Screen.HOME
            if (backRegistered) onBackInvokedDispatcher.registerOnBackInvokedCallback(
                OnBackInvokedDispatcher.PRIORITY_DEFAULT, back)
            else onBackInvokedDispatcher.unregisterOnBackInvokedCallback(back)
        }
        if (playingPresetId != state.activePresetId) {
            playingPresetId = state.activePresetId
            rows.notifyDataSetChanged()
        }
        presetHeading.visible(reviewing)
        presetName.visible(!reviewing)
        reviewForm.visible(reviewing)
        presetName.update(preset?.let { PresetInput.title(it.name) } ?: "No preset selected")
        val matchLeftOut = preset?.matchLeftOut == true
        val warn = matchLeftOut || reviewing && skippedLines > 0
        presetHint.setTextColor(if (warn && reviewing) appearance.warning else appearance.muted)
        presetHint.update(when {
            warn -> listOfNotNull(
                "${PresetKind.of(preset!!).label} · saved on this phone".takeIf { !reviewing },
                (if (reviewing) "This account EQ has a Channel Match that is not included here. You are saving the Main EQ only."
                else "The account EQ had a Channel Match. It was left out, so you hear the Main EQ only.").takeIf { matchLeftOut },
                "$skippedLines unsupported lines were left out. Check the filters before saving.".takeIf { reviewing && skippedLines > 1 },
                "1 unsupported line was left out. Check the filters before saving.".takeIf { reviewing && skippedLines == 1 },
            ).joinToString("\n")
            preset == null -> "Choose one from Library, create an EQ or import a TXT file."
            reviewing -> "${PresetKind.of(preset).label} · not saved yet"
            else -> "${PresetKind.of(preset).label} · saved on this phone"
        })
        graph.visible(preset != null)
        graphKey.visible(preset != null)
        facts.visible(preset != null)
        if (preset != null) {
            val mode = PresetPlaybackMode.forPreset(preset, if (reviewing) PresetPlaybackMode.BOTH else pairedMode)
            if (renderedGainPreset !== preset || renderedGainMode != mode) {
                graph.show(mode.config(preset).preset)
                graphKey.text = if (graph.separateEars) earKey() else "Both ears · dB change"
                showFacts(preset, mode)
                renderedGainPreset = preset
                renderedGainMode = mode
            }
        }
        playbackModes.visible(!reviewing && preset != null && PresetKind.of(preset) == PresetKind.PAIRED)
        modeButtons.forEach { (mode, control) -> control.isSelected = mode == pairedMode }
        exportActions.visible(!reviewing && preset != null)
        toggleFilters.visible(preset != null)
        val count = preset?.run { commonBands.size + leftBands.size + rightBands.size } ?: 0
        toggleFilters.update(if (showFilters) "Hide Filters" else if (count == 1) "Show 1 Filter" else "Show $count Filters")
        filterDetails.visible(showFilters && preset != null)
        if (preset != null) {
            if (showFilters && renderedDetails !== preset) {
                filterDetails.text = describeFilters(preset)
                renderedDetails = preset
            }
        }
        importNote.visible(importMessage.isNotEmpty())
        importNote.update(importMessage)
        refreshFooter(state, ready)
    }

    private fun refreshFooter(state: PlaybackStatus, ready: Boolean) {
        val reviewing = screen == Screen.REVIEW
        val homeScreen = screen == Screen.HOME
        footer.visible(!keyboardVisible && (reviewing || state.busy || state.running || homeScreen && (ready || state.explains)))
        reviewActions.visible(reviewing)
        saveStatus.visible(reviewing && saveError.isNotEmpty())
        saveStatus.update(saveError)
        saveReview.isEnabled = !savingPreset
        saveReview.update(if (savingPreset) "Saving…" else "Save & Select")
        cancelReview.isEnabled = !savingPreset
        playbackStatus.visible(homeScreen && (ready || state.explains) || state.busy || state.running)
        playbackStatus.update(state.message)
        val mode = selected?.let { PresetPlaybackMode.forPreset(it, pairedMode) }
        val samePreset = state.activePresetId == selected?.id
        playback.visible(ready && !state.busy && homeScreen &&
            (!state.running || !samePreset || state.activeMode != mode))
        playback.isEnabled = selected != null && ready && !state.busy && !reviewing
        playback.update(when {
            !PlaybackService.notificationsEnabled(this) -> "Allow Playback Notifications"
            state.running && samePreset -> "Play ${mode?.label}"
            state.running -> "Switch to This EQ"
            else -> "Start PhoneEQ"
        })
        // Stop has to be within reach wherever the sound can be heard, also while reviewing another EQ.
        // A short window has one row for them.
        val audible = state.running || state.busy
        listenRow.visible(audible && !(reviewing && short))
        reviewStop.visible(audible && short)
        (eqButton.parent.parent as View).visible(state.running)
        eqButton.isSelected = !state.flat
        flatButton.isSelected = state.flat
        eqButton.isEnabled = !state.busy
        flatButton.isEnabled = !state.busy
        val route = PlaybackService.lastOutputType
        outputNote.visible(state.running && !reviewing)
        outputNote.update("Media and games on " + if (route < 0) "this phone" else outputName(route))
    }

    private fun stopButton() = button("Stop") { listen(PlaybackService.STOP) }.apply { contentDescription = "Stop PhoneEQ" }

    private fun listen(action: String) {
        startService(Intent(this, PlaybackService::class.java).setAction(action))
    }

    /** A section is heard as soon as it is chosen. During Flat, Flat goes on at the loudness of the new section. */
    private fun chooseMode(mode: PresetPlaybackMode) {
        keepMode(mode)
        val preset = selected
        if (preset != null && PlaybackService.authorized())
            PlaybackService.status.section(preset.id, mode) { mode.config(preset).toJsonString() }?.let(::play)
        refresh()
    }

    private fun play(session: PlaybackSession) {
        startForegroundService(Intent(this, PlaybackService::class.java).setAction(PlaybackService.START)
            .putExtra(PlaybackService.CONFIG, session.config).putExtra(PlaybackService.NAME, session.name)
            .putExtra(PlaybackService.PRESET_ID, session.presetId).putExtra(PlaybackService.MODE, session.mode?.name)
            .putExtra(PlaybackService.START_FLAT, session.flat))
    }

    private fun earKey() = SpannableStringBuilder()
        .append("Left, " + (if (!appearance.mono) "red" else if (appearance.light) "black" else "white"), ForegroundColorSpan(appearance.left), 0).append(" · ")
        .append("Right, " + (if (appearance.mono) "gray" else "blue"), ForegroundColorSpan(appearance.right), 0).append(" · dB change")

    private fun showFacts(preset: EqPreset, mode: PresetPlaybackMode) {
        facts.removeAllViews()
        fun fact(name: String, value: String) {
            if (value.isBlank()) return
            facts.addView(LinearLayout(this).apply {
                isScreenReaderFocusable = true
                addView(label(name, 14, appearance.muted), LinearLayout.LayoutParams(0, -2, 1f))
                addView(label(value, 14, appearance.ink).apply { gravity = Gravity.END },
                    LinearLayout.LayoutParams(0, -2, 1.3f).apply { marginStart = dp(12) })
            }, spaced(4))
        }
        val active = mode.config(preset).preset
        val gain = PlaybackGain.forPlayback(active)
        if (mode != PresetPlaybackMode.CHANNEL) fact("Preamp", PresetText.setting(active.commonPreampDb))
        fact("Channel Match", when {
            preset.matchLeftOut -> "Left out when saved"
            PresetKind.of(preset) == PresetKind.MAIN -> "None"
            mode == PresetPlaybackMode.MAIN -> "Left out"
            else -> "Included"
        })
        fact("Level at 1 kHz", if (graph.separateEars) "Left ${PresetText.db(gain.leftDb)}, right ${PresetText.db(gain.rightDb)}"
            else PresetText.db(gain.leftDb))
        if (active.gain.outputDb != 0.0) fact("Gain after filters", PresetText.db(active.gain.outputDb))
        if (gain.protectionDb != 0.0) fact("Turned down to avoid clipping", PresetText.db(gain.protectionDb))
        fact("Headroom", PresetText.db(gain.headroomDb, signed = false))
        val fit = preset.fit ?: return
        val stereo = if (mode == PresetPlaybackMode.BOTH) fit.stereoRms else null
        if (mode != PresetPlaybackMode.CHANNEL) (stereo ?: fit.mainRms)?.let {
            fact("Average deviation from target", String.format(Locale.US, "%.2f dB", it))
        }
        fact("Headphones", fit.device)
        fact("Ear tips", listOf(fit.tips, fit.size).filter(String::isNotEmpty).joinToString(", "))
        fact("Target", fit.target)
        fact("Fitter", fit.fitter)
    }

    private fun describeFilters(preset: EqPreset): String {
        fun section(name: String, preamp: Double, bands: List<PeqBand>) =
            if (bands.isEmpty() && preamp == 0.0) null
            else (listOf("$name · preamp ${PresetText.setting(preamp)}") + bands.map { band ->
                listOfNotNull(band.type.spoken, PresetText.hz(band.frequencyHz),
                    PresetText.setting(band.gainDb).takeIf { band.type.supportsGain }, PresetText.q(band.q),
                    "Off".takeIf { !band.enabled }).joinToString("  ")
            }).joinToString("\n")
        return listOfNotNull(section("Main EQ", preset.commonPreampDb, preset.commonBands),
            section("Left", preset.leftPreampDb, preset.leftBands),
            section("Right", preset.rightPreampDb, preset.rightBands)).joinToString("\n\n")
    }

    private fun View.visible(show: Boolean) { visibility = if (show) View.VISIBLE else View.GONE }
    private fun TextView.update(value: String) { if (text.toString() != value) text = value }

    private fun fromCompanion(intent: Intent): Boolean =
        intent.action == Intent.ACTION_SEND && (callingPackage in COMPANION_PACKAGES ||
            referrer?.let { it.scheme == "android-app" && it.host in COMPANION_PACKAGES } == true)

    private fun notifyUser(message: String) {
        importMessage = message
        if (screen == Screen.LIBRARY) Toast.makeText(this, message, Toast.LENGTH_LONG).show()
    }

    private fun receive(intent: Intent) {
        if (intent.action != Intent.ACTION_SEND || intent.type != "text/plain") return
        companionReturn = companionReturn || fromCompanion(intent)
        try {
            val text = intent.getCharSequenceExtra(Intent.EXTRA_TEXT) ?: return
            if (text.length > PresetInput.LIMIT) {
                notifyUser("Choose a TXT file under 64 KB.")
                return
            }
            val title = intent.getStringExtra(Intent.EXTRA_SUBJECT) ?: "Shared preset"
            stagePreset { PresetInput.parse(text.toString(), title) }
        } catch (_: RuntimeException) {
            notifyUser("Could not read the shared preset.")
        }
    }

    private fun stagePreset(matchOmitted: Boolean = false, read: () -> EqualizerApoParser.ParseResult) {
        if (savingPreset) {
            Toast.makeText(this, "Try importing again after the current preset saves.", Toast.LENGTH_SHORT).show()
            return
        }
        val sequence = ++request
        reader.execute {
            val result = runCatching(read)
            handler.post {
                if (isDestroyed || sequence != request) return@post
                result.onSuccess {
                    if (screen != Screen.REVIEW) reviewParent = screen
                    incoming = it.preset.copy(matchLeftOut = matchOmitted)
                    saveError = ""
                    reviewName.setText(it.preset.name)
                    skippedLines = it.warnings.size
                    showFilters = false
                    importMessage = ""
                    navigate(Screen.REVIEW)
                    home.scrollTo(0, 0)
                }.onFailure {
                    notifyUser(if (it is IOException || it is IllegalArgumentException)
                        it.message ?: "Could not read that preset."
                    else "Could not open that preset.")
                }
                refresh()
            }
        }
    }

    private fun acceptPreset() {
        if (savingPreset) return
        val preset = incoming?.copy(name = PresetInput.title(reviewName.text.toString())) ?: return
        request++
        savingPreset = true
        saveError = ""
        hideKeyboard()
        refresh()
        reader.execute {
            val result = runCatching { library.saveAndSelect(preset) }
            handler.post {
                if (isDestroyed) return@post
                savingPreset = false
                result.onSuccess {
                    reloadLibrary()
                    keepMode(PresetPlaybackMode.BOTH)
                    navigate(Screen.HOME)
                    home.scrollTo(0, 0)
                    Toast.makeText(this, "Saved to your preset library.", Toast.LENGTH_SHORT).show()
                }.onFailure { error ->
                    saveError = if (error is IOException) error.message.orEmpty() else "Could not save the preset."
                    refresh()
                }
            }
        }
    }

    @Deprecated("Uses the Android system document picker.")
    override fun onActivityResult(request: Int, result: Int, data: Intent?) {
        super.onActivityResult(request, result, data)
        if (request == SAVE_LIBRARY || request == RESTORE_LIBRARY) {
            val uri = data?.data
            if (result != RESULT_OK || uri?.scheme != "content") return
            if (request == SAVE_LIBRARY) {
                writeDocument(uri, "Library backup saved.", "Could not save the library backup.") {
                    library.backup().encode()
                }
            } else {
                restoreLibrary(uri)
            }
            return
        }
        if (request == SAVE_TXT) {
            val text = pendingExport
            pendingExport = null
            val uri = data?.data
            if (result == RESULT_OK && uri?.scheme == "content" && text != null) {
                writeDocument(uri, "Preset TXT saved.", "Could not save the preset TXT. Choose another location.") {
                    text.toByteArray(Charsets.UTF_8)
                }
            }
            return
        }
        if (request == GENERATE_EQ) {
            val text = data?.getStringExtra(AutoEqActivity.RESULT_PRESET)
            if (result != RESULT_OK || text.isNullOrEmpty()) return
            val name = data.getStringExtra(AutoEqActivity.RESULT_NAME) ?: "Generated EQ"
            stagePreset { PresetInput.parse(text, name) }
            return
        }
        if (request != OPEN_TXT || result != RESULT_OK) return
        val uri = data?.data ?: return
        if (uri.scheme != "content") return
        stagePreset {
            val text = contentResolver.openInputStream(uri)?.use(PresetInput::read)
                ?: throw IOException("Could not open that file.")
            val name = contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { if (it.moveToFirst()) it.getString(0) else null }
            PresetInput.parse(text, name?.removeSuffix(".txt") ?: "Imported preset")
        }
    }

    @Suppress("DEPRECATION")
    private fun exportPreset() {
        val preset = selected ?: return
        pendingExport = PresetInput.export(preset)
        val picker = Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
            .setType("text/plain").putExtra(Intent.EXTRA_TITLE, PresetInput.exportFilename(preset.name))
        try {
            startActivityForResult(picker, SAVE_TXT)
        } catch (_: ActivityNotFoundException) {
            pendingExport = null
            Toast.makeText(this, "No app is available to save the preset TXT.", Toast.LENGTH_LONG).show()
        }
    }

    @Suppress("DEPRECATION")
    private fun chooseLibraryBackupDestination() {
        val picker = Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
            .setType("application/json").putExtra(Intent.EXTRA_TITLE, "YYEQ-PhoneEQ-Library.json")
        try {
            startActivityForResult(picker, SAVE_LIBRARY)
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(this, "No file picker is available to save the backup.", Toast.LENGTH_LONG).show()
        }
    }

    @Suppress("DEPRECATION")
    private fun chooseLibraryBackup() {
        val picker = Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*")
        try {
            startActivityForResult(picker, RESTORE_LIBRARY)
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(this, "No file picker is available to open the backup.", Toast.LENGTH_LONG).show()
        }
    }

    private fun restoreLibrary(uri: Uri) {
        reader.execute {
            val restored = runCatching {
                val backup = contentResolver.openInputStream(uri)?.use(LibraryBackup::read)
                    ?: throw IOException("Could not open the library backup.")
                library.restore(backup)
            }
            handler.post {
                if (isDestroyed) return@post
                val message = restored.fold(
                    onSuccess = { count ->
                        reloadLibrary()
                        refresh()
                        when (count) {
                            0 -> "No new presets to restore."
                            1 -> "Restored 1 preset."
                            else -> "Restored $count presets."
                        }
                    },
                    onFailure = { error ->
                        if (error is IOException || error is IllegalArgumentException) error.message
                            ?: "Could not restore the library backup."
                        else "Choose a valid PhoneEQ library backup file."
                    }
                )
                Toast.makeText(this, message, Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun writeDocument(uri: Uri, success: String, failure: String, contents: () -> ByteArray) {
        reader.execute {
            val result = runCatching {
                val bytes = contents()
                val stream = contentResolver.openOutputStream(uri, "wt")
                    ?: throw IOException("Could not open the export destination.")
                stream.use { it.write(bytes) }
            }
            handler.post {
                if (!isDestroyed) {
                    val error = result.exceptionOrNull()
                    val message = when (error) {
                        null -> success
                        is IllegalArgumentException -> error.message ?: failure
                        else -> failure
                    }
                    Toast.makeText(this, message, Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun startPlayback() {
        val preset = selected ?: return
        if (incoming != null || !PlaybackService.authorized()) return
        if (!PlaybackService.notificationsEnabled(this)) {
            val preferences = getPreferences(MODE_PRIVATE)
            if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED &&
                !preferences.getBoolean("askedForNotifications", false)) {
                preferences.edit().putBoolean("askedForNotifications", true).apply()
                requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), NOTIFICATION_REQUEST)
            } else {
                startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                    .putExtra(Settings.EXTRA_APP_PACKAGE, packageName))
            }
            return
        }
        val mode = PresetPlaybackMode.forPreset(preset, pairedMode)
        play(PlaybackSession(mode.config(preset).toJsonString(), preset.name, preset.id, mode))
    }

    companion object {
        // Corners in dp. A radius larger than the button makes it fully round.
        private const val CONTROL = 10
        private const val PANEL = 16
        private const val SHEET = 24
        private const val ROUND = 100
        private val MEDIUM = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        private const val OPEN_TXT = 1
        private const val SHIZUKU_REQUEST = 2
        private const val NOTIFICATION_REQUEST = 3
        private const val SAVE_TXT = 4
        private const val SAVE_LIBRARY = 5
        private const val RESTORE_LIBRARY = 6
        private const val GENERATE_EQ = 7
        private const val SHIZUKU_PACKAGE = "moe.shizuku.privileged.api"
        private val COMPANION_PACKAGES = setOf("com.yinyangeq.android.companion") +
            BuildConfig.COMPANION_PREVIEW_PACKAGES.split(',').filter(String::isNotEmpty)
    }
}
