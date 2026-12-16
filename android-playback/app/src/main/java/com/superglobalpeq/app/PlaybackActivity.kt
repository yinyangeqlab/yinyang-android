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
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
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
import android.text.TextWatcher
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
    private lateinit var masthead: View
    private lateinit var homeButton: Button
    private lateinit var libraryButton: Button
    private lateinit var companionButton: Button
    private lateinit var rows: PresetRows
    private lateinit var presetList: ListView
    private lateinit var libraryEmpty: TextView
    private lateinit var kindButton: Button
    private lateinit var backupButton: Button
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
    private lateinit var fitDetails: TextView
    private lateinit var gainDetails: TextView
    private var renderedGainPreset: EqPreset? = null
    private var renderedGainMode: PresetPlaybackMode? = null
    private lateinit var filters: LinearLayout
    private lateinit var filterCounts: List<TextView>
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
    private lateinit var footer: LinearLayout
    private lateinit var playbackStatus: TextView
    private lateinit var playback: Button
    private lateinit var stop: Button
    private var bugDialog: AlertDialog? = null
    private var restoreOffer: AlertDialog? = null
    private var deletePresetDialog: AlertDialog? = null
    private var themeIndex = 0
    private var setup: Setup? = null
    private var selected: EqPreset? = null
    private var saved = emptyList<EqPreset>()
    private var screen = Screen.HOME
    private var reviewParent = Screen.HOME
    private var kind: PresetKind? = null
    private var companionReturn = false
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
        val savedTheme = getPreferences(MODE_PRIVATE).getInt("theme", 0)
        themeIndex = if (savedTheme in PhoneAppearance.names.indices) savedTheme else 0
        if (themeIndex == 2) setTheme(android.R.style.Theme_Material_Light_NoActionBar)
        super.onCreate(savedInstanceState)
        appearance = PhoneAppearance.at(themeIndex)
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
        val modeName = savedInstanceState?.getString("pairedMode")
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
        offerLibraryRestore()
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
            restoreOffer?.dismiss()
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

    private fun reloadLibrary() {
        val latestSelection = library.selected()
        val latestLibrary = library.load()
        if (latestSelection != selected || latestLibrary != saved) {
            if (latestSelection?.id != selected?.id) pairedMode = PresetPlaybackMode.BOTH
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
        restoreOffer?.dismiss()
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
            setPaddingRelative(dp(16), dp(4), dp(16), dp(4))
        }
        val width = resources.configuration.screenWidthDp
        if (width >= 400) {
            header.addView(ImageView(this).apply {
                setImageResource(R.drawable.brand_header)
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }, dp(52), dp(36))
        }
        header.addView(column().apply {
            setPaddingRelative(dp(if (width >= 400) 10 else 0), 0, dp(8), 0)
            addView(label("YinYang Phone EQ", 21, appearance.ink, true).apply {
                isAccessibilityHeading = true
            }, -1, -2)
            addView(label("v${appPackage.versionName} · Build ${appPackage.longVersionCode}",
                13, appearance.muted), -1, -2)
        }, LinearLayout.LayoutParams(0, -2, 1f))
        header.addView(button("Report a bug", action = ::showBugReport).apply {
            maxWidth = dp(170)
            setPaddingRelative(dp(10), dp(8), dp(10), dp(8))
            setButtonIcon(R.drawable.ic_bug)
        }, -2, -2)
        masthead = header
        root.addView(header, -1, -2)
        root.addView(divider())

        val navigation = FrameLayout(this)
        val navItems = LinearLayout(this).apply {
            isBaselineAligned = false
            setPaddingRelative(dp(16), dp(8), dp(16), dp(8))
            homeButton = navButton("Home", action = ::openHome)
            libraryButton = navButton("Library") { navigate(Screen.LIBRARY) }
            companionButton = navButton("Back to YYEQ5K") { finish() }
            addView(homeButton, LinearLayout.LayoutParams(0, -1, 1f))
            addView(libraryButton, LinearLayout.LayoutParams(0, -1, 1f).apply { marginStart = dp(6) })
            addView(companionButton, LinearLayout.LayoutParams(0, -1, 1.55f).apply { marginStart = dp(6) })
            addView(button(if (width >= 480) "Theme" else "", action = ::chooseTheme).apply {
                contentDescription = "Theme"
                tooltipText = "Theme"
                setButtonIcon(R.drawable.ic_theme)
            }, LinearLayout.LayoutParams(if (width >= 480) -2 else dp(48), -1).apply { marginStart = dp(8) })
        }
        navigation.addView(navItems, FrameLayout.LayoutParams(-1, -2, Gravity.CENTER_HORIZONTAL))
        limitWidth(navigation, navItems)
        root.addView(navigation, -1, -2)

        val body = FrameLayout(this)
        root.addView(body, LinearLayout.LayoutParams(-1, 0, 1f))
        home = ScrollView(this).apply { clipToPadding = false }
        body.addView(home, -1, -1)
        val content = column().apply { setPaddingRelative(dp(16), dp(18), dp(16), dp(22)) }
        home.addView(content, FrameLayout.LayoutParams(-1, -2, Gravity.CENTER_HORIZONTAL))
        limitWidth(home, content)
        presetSources = LinearLayout(this).apply {
            isBaselineAligned = false
            addView(button("Create EQ", prominent = true, action = ::openGenerator),
                LinearLayout.LayoutParams(0, -1, 1f))
            addView(button("Import preset TXT", action = ::openTextFile),
                LinearLayout.LayoutParams(0, -1, 1f).apply { marginStart = dp(8) })
        }
        content.addView(presetSources, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(14) })
        content.addView(buildSetup(), LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(14) })
        content.addView(buildPresets(), -1, -2)
        importNote = label("", 14, appearance.warning).apply {
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        content.addView(importNote, spaced(14))
        content.addView(label(
            "Phone EQ uses the Quve audio engine by nanbeimerco to apply system-wide EQ to media and games on this phone.",
            14, appearance.muted
        ), spaced(18))
        content.addView(button("View Quve source") {
            openLink("https://github.com/nanbeimerco/Quve/tree/v1.0.2")
        }, spaced(8, -2))
        libraryPanel = buildLibrary()
        body.addView(libraryPanel, -1, -1)

        val bottom = FrameLayout(this)
        footer = column().apply { setPaddingRelative(dp(16), dp(10), dp(16), dp(12)) }
        bottom.addView(footer, FrameLayout.LayoutParams(-1, -2, Gravity.CENTER_HORIZONTAL))
        limitWidth(bottom, footer)
        footer.addView(divider())
        playbackStatus = label("", 14, appearance.muted).apply {
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        footer.addView(playbackStatus, spaced(9))
        saveStatus = label("", 14, appearance.ink).apply {
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        footer.addView(saveStatus, spaced(8))
        cancelReview = navButton("Cancel review") { navigate(reviewParent) }
        saveReview = navButton("Save & select", prominent = true, action = ::acceptPreset)
        reviewActions = LinearLayout(this).apply {
            isBaselineAligned = false
            addView(cancelReview, LinearLayout.LayoutParams(0, -1, 1f))
            addView(saveReview, LinearLayout.LayoutParams(0, -1, 1f).apply { marginStart = dp(8) })
        }
        footer.addView(reviewActions, spaced(8))
        stop = button("Stop phone EQ", prominent = true) {
            startService(Intent(this, PlaybackService::class.java).setAction(PlaybackService.STOP))
        }
        playback = button("Start phone EQ", prominent = true, action = ::startPlayback)
        footer.addView(stop, spaced(8))
        footer.addView(playback, spaced(8))
        root.addView(bottom, -1, -2)
        setContentView(root)
        window.setDecorFitsSystemWindows(false)
        window.statusBarColor = appearance.background
        window.navigationBarColor = appearance.background
        root.post { root.windowInsetsController?.setSystemBarsAppearance(if (themeIndex == 2) bars else 0, bars) }
        root.requestApplyInsets()
    }

    private fun buildSetup(): LinearLayout = panel().apply {
        addView(label("Set up Shizuku", 25, appearance.ink, true).apply { isAccessibilityHeading = true })
        setupHeading = label("", 17, appearance.accent, true).apply {
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        addView(setupHeading, spaced(14))
        setupHint = label("", 15, appearance.muted)
        addView(setupHint, spaced(5))
        setupAction = button("Open Shizuku", prominent = true, action = ::openShizuku)
        addView(setupAction, spaced(14))
        installLinks = column().apply {
            addView(button("Shizuku on Google Play", prominent = true) {
                openLink("https://play.google.com/store/apps/details?id=moe.shizuku.privileged.api")
            }, -1, -2)
            addView(button("Shizuku on GitHub") {
                openLink("https://github.com/RikkaApps/Shizuku/releases")
            }, spaced(8))
        }
        addView(installLinks, spaced(14))
        addView(button("Shizuku setup guide") { openLink("https://shizuku.rikka.app/guide/setup/") }, spaced(8))
    }.also { setupPanel = it }

    private fun buildPresets(): LinearLayout = column().apply {
        presetHeading = label("Playback", 25, appearance.ink, true).apply { isAccessibilityHeading = true }
        addView(presetHeading, -1, -2)
        addView(panel().apply {
            presetName = label("", 20, appearance.ink, true)
            addView(presetName, -1, -2)
            reviewForm = column().apply {
                reviewName = textInput("Preset name", 100, EditorInfo.IME_ACTION_DONE).apply {
                    id = View.generateViewId()
                }
                addView(label("Preset name", 14, appearance.muted).apply { labelFor = reviewName.id })
                addView(reviewName, spaced(5))
            }
            addView(reviewForm, -1, -2)
            presetHint = label("", 15, appearance.muted)
            addView(presetHint, spaced(6))
            fitDetails = label("", 14, appearance.muted)
            addView(fitDetails, spaced(10))
            renderedGainPreset = null
            gainDetails = label("", 14, appearance.ink)
            addView(gainDetails, spaced(10))
            filters = LinearLayout(this@PlaybackActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                setBaselineAligned(false)
            }
            filterCounts = listOf("Main", "Left", "Right").map { name ->
                val unit = column()
                val count = label("", 24, appearance.ink, true)
                unit.addView(count, -1, -2)
                unit.addView(label(name, 14, appearance.muted), -1, -2)
                filters.addView(unit, LinearLayout.LayoutParams(0, -2, 1f))
                count
            }
            addView(filters, spaced(15))
            playbackModes = column().apply {
                addView(label("Playback mode", 14, appearance.muted))
                val configuration = resources.configuration
                val stackCombinedMode = configuration.screenWidthDp < 360 || configuration.fontScale >= 1.3f
                val modeRow = LinearLayout(this@PlaybackActivity).apply { isBaselineAligned = false }
                addView(modeRow, spaced(6))
                modeButtons = PresetPlaybackMode.entries.associateWith { mode ->
                    val control = navButton(mode.label) {
                        pairedMode = mode
                        refresh()
                    }
                    if (stackCombinedMode && mode == PresetPlaybackMode.BOTH) {
                        addView(control, spaced(6))
                    } else {
                        val weight = when (mode) {
                            PresetPlaybackMode.MAIN -> 1f
                            PresetPlaybackMode.CHANNEL -> 1.15f
                            PresetPlaybackMode.BOTH -> 1.65f
                        }
                        modeRow.addView(control, LinearLayout.LayoutParams(0, -1, weight).apply {
                            if (mode != PresetPlaybackMode.MAIN) marginStart = dp(6)
                        })
                    }
                    control
                }
            }
            addView(playbackModes, spaced(16))
            toggleFilters = button("Show filters") {
                showFilters = !showFilters
                refresh()
            }
            addView(toggleFilters, spaced(12))
            filterDetails = label("", 14, appearance.ink)
            addView(filterDetails, spaced(10))
            exportActions = LinearLayout(this@PlaybackActivity).apply {
                isBaselineAligned = false
                addView(navButton("Copy filters") {
                    selected?.let { copyToClipboard("Phone EQ filters", PresetInput.export(it)) }
                }, LinearLayout.LayoutParams(0, -1, 1f))
                addView(navButton("Export TXT", action = ::exportPreset),
                    LinearLayout.LayoutParams(0, -1, 1f).apply { marginStart = dp(8) })
            }
            addView(exportActions, spaced(8))
        }, spaced(12))
    }.also { presetPanel = it }

    private fun buildLibrary(): FrameLayout = FrameLayout(this).apply {
        val content = column().apply {
            setPaddingRelative(dp(16), dp(8), dp(16), dp(10))
            val config = resources.configuration
            val scrollTools = config.screenHeightDp < 500 || config.fontScale >= 1.5f
            accountButton = button("Account EQs", action = ::showAccountEqs)
            if (scrollTools) addView(accountButton)
            val controls = column().apply {
                if (!scrollTools)
                    addView(label("Preset library", 25, appearance.ink, true).apply { isAccessibilityHeading = true })
                query = textInput("Search presets", 100, EditorInfo.IME_ACTION_SEARCH)
                query.addTextChangedListener(object : TextWatcher {
                    override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                    override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = updateLibrary(resetScroll = !scrollTools)
                    override fun afterTextChanged(s: Editable?) = Unit
                })
                addView(query, spaced(10))
                val tools = LinearLayout(this@PlaybackActivity).apply {
                    isBaselineAligned = false
                    kindButton = button("All presets", action = ::chooseKind)
                    addView(kindButton, LinearLayout.LayoutParams(0, -1, 1f))
                    addView(button("Create EQ", prominent = true, action = ::openGenerator),
                        LinearLayout.LayoutParams(0, -1, 1f).apply { marginStart = dp(8) })
                    addView(button("Import TXT", action = ::openTextFile),
                        LinearLayout.LayoutParams(0, -1, 1f).apply { marginStart = dp(8) })
                }
                addView(tools, spaced(8))
                val backupTools = LinearLayout(this@PlaybackActivity).apply {
                    isBaselineAligned = false
                    backupButton = button("Back up library", action = ::chooseLibraryBackupDestination)
                    addView(backupButton, LinearLayout.LayoutParams(0, -1, 1f))
                    addView(button("Restore library", action = ::chooseLibraryBackup),
                        LinearLayout.LayoutParams(0, -1, 1f).apply { marginStart = dp(8) })
                }
                addView(backupTools, spaced(8))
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
            libraryEmpty = label("", 15, appearance.muted).apply {
                setPaddingRelative(0, dp(16), 0, dp(16))
                accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
            }
            if (scrollTools) {
                presetList.addHeaderView(libraryEmpty, null, false)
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
            setBackgroundColor(appearance.background)
            setPaddingRelative(dp(20), dp(12), dp(20), dp(16))
        }
        val scroll = ScrollView(this).apply { addView(content) }
        accountContent = content
        accountDialog = AlertDialog.Builder(this).setTitle("Account EQs")
            .setView(scroll).setNegativeButton("Close", null).create().also { dialog ->
                dialog.setOnDismissListener { accountContent = null; accountDialog = null }
                dialog.show()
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
            content.addView(label(text, 15, appearance.ink), spaced(8))
        }
        fun action(text: String, perform: () -> Unit) {
            content.addView(button(text, action = perform), spaced(8))
        }
        if (account.busy) {
            copy("Checking account EQs…")
            return
        }
        copy(when (account.state) {
            AccountEqs.State.UNLINKED -> "Link your Sync account to read saved website EQs and their channel matches. PhoneEQ keeps a copy for offline use. Presets you save on this phone stay after disconnecting."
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
        if (account.disconnectUnconfirmed) copy("The old link may still be active on the website. Remove it under Linked phones.")
        if (approval != null) {
            content.addView(label(approval.code, 24, appearance.ink, true), spaced(8))
            action("Open approval in browser") { openAccountApproval(approval, false) }
            action("Share approval link") { openAccountApproval(approval, true) }
        }
        if (account.hasLink || approval != null || account.state == AccountEqs.State.ERROR)
            action("Check again") { account.check(force = true) }
        for (entry in account.entries) {
            val text = entry.text
            if (text == null) {
                copy("${entry.name} · EQ unavailable")
            } else {
                action(entry.name) {
                    accountDialog?.dismiss()
                    stagePreset { PresetInput.parse(text, entry.name) }
                }
                if (entry.matchOmitted) copy("Channel match unavailable for ${entry.name}.")
            }
        }
        if (account.hasLink) action("Disconnect", account::disconnect)
        else if (approval != null) action("Cancel request", account::cancelRequest)
        if (!account.hasLink || account.state == AccountEqs.State.PAUSED) {
            action(when {
                account.hasLink -> "Link again"
                approval != null || account.state == AccountEqs.State.EXPIRED -> "Get a new code"
                else -> "Link account"
            }) { account.startLink() }
        }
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
        if (selected?.id != preset.id) pairedMode = PresetPlaybackMode.BOTH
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
                append("\n\nPhone EQ will keep playing until you stop it.")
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
            .show()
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
                    setPaddingRelative(dp(10), dp(8), dp(10), dp(8))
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
                playingPresetId -> " • Playing"
                selected?.id -> " • Selected"
                else -> ""
            }
            row.setBackgroundColor(if (isSelected) appearance.active else android.graphics.Color.TRANSPARENT)
            row.isActivated = isSelected
            val title = row.getChildAt(0) as LinearLayout
            (title.getChildAt(0) as TextView).text = preset.name
            val savedDetails = if ((nameCounts[preset.name] ?: 0) > 1) {
                val target = preset.fit?.target?.takeIf { it.isNotBlank() }
                listOfNotNull(target, savedAtFormat.format(Date(preset.updatedAtEpochMs))).joinToString(" · ")
            } else ""
            val summary = listOf(PresetKind.of(preset).label + state, savedDetails)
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
        setHintTextColor(appearance.muted)
        background = StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_focused), box(appearance.panel, appearance.accent, 10, 2))
            addState(intArrayOf(), box(appearance.panel, appearance.line, 10))
        }
        setOnEditorActionListener { _, id, _ ->
            if (id == action) hideKeyboard()
            id == action
        }
    }

    private fun chooseKind() {
        val kinds = listOf<PresetKind?>(null) + PresetKind.entries
        AlertDialog.Builder(this).setTitle("Filter presets")
            .setSingleChoiceItems(kinds.map { it?.label ?: "All presets" }.toTypedArray(), kinds.indexOf(kind)) { dialog, index ->
                kind = kinds[index]
                updateLibrary(resetScroll = true)
                dialog.dismiss()
            }.setNegativeButton("Cancel", null).show()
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
        kindButton.update(chosen?.label ?: "All presets")
        backupButton.isEnabled = saved.isNotEmpty()
        kindButton.contentDescription = "Filter presets, ${kindButton.text}"
        libraryEmpty.update(if (saved.isEmpty()) "Create an EQ, import a TXT file or open a fit from YYEQ5K to save a preset."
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
        background = box(appearance.panel, appearance.line, 14)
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
        if (bold) setTypeface(typeface, Typeface.BOLD)
    }

    private fun button(value: String, prominent: Boolean = false, action: () -> Unit) = Button(this).apply {
        text = value
        textSize = 15f
        isAllCaps = false
        minHeight = dp(48)
        minimumWidth = dp(48)
        setPaddingRelative(dp(14), dp(8), dp(14), dp(8))
        val color = if (prominent) appearance.accent else appearance.panel
        background = RippleDrawable(ColorStateList.valueOf(0x30799c9c), StateListDrawable().apply {
            addState(intArrayOf(-android.R.attr.state_enabled), box(appearance.active, appearance.line, 10))
            addState(intArrayOf(android.R.attr.state_focused), box(color, appearance.ink, 10, 2))
            addState(intArrayOf(android.R.attr.state_selected), box(appearance.active, appearance.accent, 10))
            addState(intArrayOf(), box(color, if (prominent) color else appearance.line, 10))
        }, null)
        setTextColor(ColorStateList(
            arrayOf(intArrayOf(-android.R.attr.state_enabled), intArrayOf()),
            intArrayOf(appearance.muted, if (prominent) appearance.background else appearance.ink)
        ))
        setOnClickListener { action() }
    }

    private fun navButton(value: String, prominent: Boolean = false, action: () -> Unit) =
        button(value, prominent, action).apply { setPaddingRelative(dp(6), dp(8), dp(6), dp(8)) }

    private fun Button.setButtonIcon(resource: Int) {
        val icon = getDrawable(resource)?.mutate()?.apply { setTint(appearance.ink) }
        compoundDrawablePadding = dp(6)
        setCompoundDrawablesRelativeWithIntrinsicBounds(icon, null, null, null)
    }

    private fun box(fill: Int, stroke: Int, radius: Int, width: Int = 1) = GradientDrawable().apply {
        setColor(fill)
        cornerRadius = dp(radius).toFloat()
        setStroke(dp(width), stroke)
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density + .5f).toInt()

    private fun chooseTheme() {
        AlertDialog.Builder(this).setTitle("Theme")
            .setSingleChoiceItems(PhoneAppearance.names, themeIndex) { dialog, index ->
                dialog.dismiss()
                if (index != themeIndex) {
                    getPreferences(MODE_PRIVATE).edit().putInt("theme", index).apply()
                    recreate()
                }
            }.setNegativeButton("Cancel", null).show()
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
            appendLine("YinYang Phone EQ ${app.versionName} (build ${app.longVersionCode})")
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
            .setTitle("Report a bug")
            .setMessage("Copy these details and share them with the person helping you.\n\n$report")
            .setNegativeButton("Close", null)
            .setPositiveButton("Copy details") { _, _ ->
                copyToClipboard("Phone EQ diagnostics", report)
            }
        if (ReportClient.available(this)) {
            dialog.setNeutralButton("Review report") { _, _ ->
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
        bugDialog = dialog.show().also { it.setOnDismissListener { bugDialog = null } }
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
        if (shizukuSetup() == Setup.UNAUTHORIZED && !Shizuku.shouldShowRequestPermissionRationale()) {
            Shizuku.requestPermission(SHIZUKU_REQUEST)
            return
        }
        val launcher = packageManager.getLaunchIntentForPackage(SHIZUKU_PACKAGE)
        if (launcher != null) startActivity(launcher) else openLink("https://shizuku.rikka.app/guide/setup/")
    }

    private fun renderSetup(next: Setup) {
        setup = next
        if (next == Setup.READY) return
        val manualGrant = next == Setup.UNAUTHORIZED &&
            runCatching { Shizuku.shouldShowRequestPermissionRationale() }.getOrDefault(false)
        setupHeading.text = when (next) {
            Setup.MISSING -> "Shizuku is missing"
            Setup.STOPPED -> "Shizuku is stopped"
            Setup.UNAUTHORIZED -> "Approval needed"
            Setup.UNSUPPORTED -> "Start with Android debugging"
            Setup.READY -> ""
        }
        setupHint.text = when (next) {
            Setup.MISSING -> "Install Shizuku, then start it using Wireless debugging."
            Setup.STOPPED, Setup.UNSUPPORTED -> "Open Shizuku and start it using Wireless debugging. Return here when it is running."
            Setup.UNAUTHORIZED -> if (manualGrant)
                "In Shizuku, open Authorized applications and allow YinYang Phone EQ."
                else "Choose “Allow all the time” in the Shizuku prompt. EQ starts when you tap Start phone EQ."
            Setup.READY -> ""
        }
        installLinks.visible(next == Setup.MISSING)
        setupAction.visible(next != Setup.MISSING)
        setupAction.text = if (next == Setup.UNAUTHORIZED && !manualGrant) "Grant Phone EQ access" else "Open Shizuku"
    }

    private fun refresh() {
        val state = PlaybackService.status
        val next = shizukuSetup()
        val justAuthorized = setup != Setup.READY && next == Setup.READY
        if (setup != next) renderSetup(next)
        val ready = next == Setup.READY
        val reviewing = screen == Screen.REVIEW
        val browsing = screen == Screen.LIBRARY
        masthead.visible(!browsing || resources.configuration.screenHeightDp >= 500)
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
        presetHeading.update(if (reviewing) "Review preset" else "Playback")
        presetName.visible(!reviewing)
        reviewForm.visible(reviewing)
        presetName.update(preset?.let { PresetInput.title(it.name) } ?: "No preset selected")
        presetHint.update(when {
            reviewing && skippedLines > 0 -> "${skippedLines} unsupported lines were skipped. Check the filters before saving."
            reviewing -> preset?.let { PresetKind.of(it).label }.orEmpty()
            preset == null -> "Choose a preset from Library, create an EQ or import a TXT file."
            else -> "${PresetKind.of(preset).label} • Selected preset"
        })
        val details = preset?.fit?.let {
            listOf("Headphone / IEM" to it.device, "Ear tips" to it.tips, "Tip size" to it.size,
                "Target" to it.target, "Fitter" to it.fitter)
                .filter { (_, value) -> value.isNotEmpty() }
                .joinToString("\n") { (label, value) -> "$label · $value" }
        }.orEmpty()
        fitDetails.update(details)
        fitDetails.visible(details.isNotEmpty())
        gainDetails.visible(preset != null)
        if (preset != null) {
            val mode = PresetPlaybackMode.forPreset(preset, if (reviewing) PresetPlaybackMode.BOTH else pairedMode)
            if (renderedGainPreset !== preset || renderedGainMode != mode) {
                gainDetails.update(describeGain(preset, mode))
                renderedGainPreset = preset
                renderedGainMode = mode
            }
        }
        filters.visible(preset != null)
        playbackModes.visible(!reviewing && preset != null && PresetKind.of(preset) == PresetKind.PAIRED)
        modeButtons.forEach { (mode, control) -> control.isSelected = mode == pairedMode }
        exportActions.visible(!reviewing && preset != null)
        toggleFilters.visible(preset != null)
        toggleFilters.update(if (showFilters) "Hide filters" else "Show filters")
        filterDetails.visible(showFilters && preset != null)
        if (preset != null) {
            val counts = listOf(preset.commonBands.size, preset.leftBands.size, preset.rightBands.size)
            filterCounts.forEachIndexed { index, label -> label.update(counts[index].toString()) }
            if (showFilters && renderedDetails !== preset) {
                filterDetails.text = describeFilters(preset)
                renderedDetails = preset
            }
        }
        importNote.visible(importMessage.isNotEmpty())
        importNote.update(importMessage)
        refreshFooter(state, ready)
    }

    private fun refreshFooter(state: PlaybackService.Companion.Status, ready: Boolean) {
        val reviewing = screen == Screen.REVIEW
        val homeScreen = screen == Screen.HOME
        footer.visible(!keyboardVisible && (reviewing || state.busy || state.running || ready && homeScreen))
        reviewActions.visible(reviewing)
        saveStatus.visible(reviewing && saveError.isNotEmpty())
        saveStatus.update(saveError)
        saveReview.isEnabled = !savingPreset
        saveReview.update(if (savingPreset) "Saving…" else "Save & select")
        cancelReview.isEnabled = !savingPreset
        playbackStatus.visible(ready && homeScreen || state.busy || state.running)
        playbackStatus.update(state.message)
        val mode = selected?.let { PresetPlaybackMode.forPreset(it, pairedMode) }
        val samePreset = state.activePresetId == selected?.id
        playback.visible(ready && !state.busy && homeScreen &&
            (!state.running || !samePreset || state.activeMode != mode))
        playback.isEnabled = selected != null && ready && !state.busy && !reviewing
        playback.update(when {
            !PlaybackService.notificationsEnabled(this) -> "Enable playback notifications"
            state.running && samePreset -> "Apply playback mode"
            state.running -> "Apply selected preset"
            else -> "Start phone EQ"
        })
        stop.visible(state.running || state.busy)
    }

    private fun describeGain(preset: EqPreset, mode: PresetPlaybackMode): String = buildString {
        val active = mode.config(preset).preset
        val gain = PlaybackGain.forPlayback(active)
        fun signed(db: Double) = String.format(Locale.getDefault(), "%+.2f dB", db)
        val fit = preset.fit
        val stereoRms = if (mode == PresetPlaybackMode.BOTH) fit?.stereoRms else null
        val rms = if (mode == PresetPlaybackMode.CHANNEL) null else stereoRms ?: fit?.mainRms
        if (rms != null) {
            val label = if (stereoRms == null) "Main EQ RMS" else "Stereo RMS"
            appendLine(String.format(Locale.getDefault(), "%s  %.3f dB", label, rms))
        }
        val preamp = if (mode == PresetPlaybackMode.CHANNEL) "—" else signed(active.commonPreampDb)
        appendLine("Main EQ preamp  $preamp")
        appendLine("Gain at 1 kHz  L ${signed(gain.leftDb)} / R ${signed(gain.rightDb)}")
        append(String.format(Locale.getDefault(), "Est. peak headroom  %.2f dB · 48 kHz", gain.headroomDb))
        if (active.gain.outputDb != 0.0) append("\nPost-filter gain  ${signed(active.gain.outputDb)}")
        if (gain.protectionDb != 0.0) append("\nClipping protection  ${signed(gain.protectionDb)}")
    }

    private fun describeFilters(preset: EqPreset): String = buildString {
        val sections = listOf(Triple("Main PEQ", preset.commonPreampDb, preset.commonBands),
            Triple("Left channel", preset.leftPreampDb, preset.leftBands),
            Triple("Right channel", preset.rightPreampDb, preset.rightBands))
        for ((name, preamp, bands) in sections) {
            if (bands.isEmpty() && preamp == 0.0) continue
            if (isNotEmpty()) append("\n\n")
            append(name)
            append(String.format(Locale.getDefault(), "\nPreamp %+.2f dB", preamp))
            for (band in bands) {
                append(String.format(Locale.getDefault(), "\n%s  %.1f Hz  %+.2f dB  Q %.2f",
                    band.type.apoCode, band.frequencyHz, band.gainDb, band.q))
                if (!band.enabled) append("  Off")
            }
        }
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

    private fun stagePreset(read: () -> EqualizerApoParser.ParseResult) {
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
                    incoming = it.preset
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
                    pairedMode = PresetPlaybackMode.BOTH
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
            if (result == AutoEqActivity.RESULT_HOME) {
                openHome()
                return
            }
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

    private fun offerLibraryRestore() {
        val preferences = getPreferences(MODE_PRIVATE)
        if (saved.isNotEmpty() || screen != Screen.HOME || intent.action == Intent.ACTION_SEND ||
            bugDialog?.isShowing == true || preferences.getBoolean(RESTORE_OFFER_SEEN, false)) return

        fun markSeen() = preferences.edit().putBoolean(RESTORE_OFFER_SEEN, true).apply()
        restoreOffer = AlertDialog.Builder(this)
            .setTitle("Import a previous library backup?")
            .setMessage("Choose a library backup made by Phone EQ. If this is your first time using the app, tap Skip.")
            .setPositiveButton("Import backup") { _, _ -> markSeen(); chooseLibraryBackup() }
            .setNegativeButton("Skip") { _, _ -> markSeen() }
            .setOnCancelListener { markSeen() }
            .show()
    }

    @Suppress("DEPRECATION")
    private fun chooseLibraryBackupDestination() {
        val picker = Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
            .setType("application/json").putExtra(Intent.EXTRA_TITLE, "YinYang-Phone-EQ-Library.json")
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
                        else "Choose a valid Phone EQ library backup file."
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
        val config = mode.config(preset)
        startForegroundService(Intent(this, PlaybackService::class.java).setAction(PlaybackService.START)
            .putExtra(PlaybackService.CONFIG, config.toJsonString()).putExtra(PlaybackService.NAME, preset.name)
            .putExtra(PlaybackService.PRESET_ID, preset.id).putExtra(PlaybackService.MODE, mode.name))
    }

    companion object {
        private const val OPEN_TXT = 1
        private const val SHIZUKU_REQUEST = 2
        private const val NOTIFICATION_REQUEST = 3
        private const val SAVE_TXT = 4
        private const val SAVE_LIBRARY = 5
        private const val RESTORE_LIBRARY = 6
        private const val GENERATE_EQ = 7
        private const val RESTORE_OFFER_SEEN = "libraryRestoreOfferSeen"
        private const val SHIZUKU_PACKAGE = "moe.shizuku.privileged.api"
        private val COMPANION_PACKAGES = setOf("com.yinyangeq.android.companion") +
            BuildConfig.COMPANION_PREVIEW_PACKAGES.split(',').filter(String::isNotEmpty)
    }
}
