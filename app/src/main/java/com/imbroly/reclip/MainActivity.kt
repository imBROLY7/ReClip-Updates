package com.imbroly.reclip

import android.Manifest
import android.app.Activity
import android.app.ActivityManager
import android.app.Dialog
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.Window
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.content.ContextCompat
import com.imbroly.reclip.service.PerfOverlayService
import com.imbroly.reclip.service.ReplayService
import com.imbroly.reclip.service.TranslateOverlayService
import com.imbroly.reclip.shizuku.ShizukuFpsManager
import com.imbroly.reclip.ui.ModernSlider
import com.imbroly.reclip.ui.ModernSwitch
import com.imbroly.reclip.ui.ShimmerButton
import com.imbroly.reclip.util.LangManager
import com.imbroly.reclip.util.OverlayHelper
import com.imbroly.reclip.util.PrefsManager
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

class MainActivity : AppCompatActivity() {

    private lateinit var prefs: PrefsManager
    private lateinit var rootLayout: LinearLayout
    private lateinit var contentContainer: ScrollView
    private lateinit var bottomNav: LinearLayout
    private var shimmerBtnRef: ShimmerButton? = null

    private var currentTab = 0 // 0=Home, 1=ReClip, 2=Perf, 3=Translate
    private var pendingProjectionTarget = 0 // 1=Replay, 2=Translate
    private var updateDialogShowing = false
    private val netExecutor = Executors.newSingleThreadExecutor()

    private val projectionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK && result.data != null) {
            when (pendingProjectionTarget) {
                1 -> {
                    val intent = Intent(this, ReplayService::class.java).apply {
                        action = ReplayService.ACTION_START
                        putExtra(ReplayService.EXTRA_RESULT_CODE, result.resultCode)
                        putExtra(ReplayService.EXTRA_RESULT_DATA, result.data)
                    }
                    ContextCompat.startForegroundService(this, intent)
                }
                2 -> {
                    val intent = Intent(this, TranslateOverlayService::class.java).apply {
                        action = TranslateOverlayService.ACTION_START
                        putExtra(TranslateOverlayService.EXTRA_RESULT_CODE, result.resultCode)
                        putExtra(TranslateOverlayService.EXTRA_RESULT_DATA, result.data)
                    }
                    ContextCompat.startForegroundService(this, intent)
                }
            }
            rootLayout.postDelayed({ renderCurrentTab() }, 250L)
        }
    }

    private val permLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        renderCurrentTab()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = PrefsManager(this)
        applyThemeSetting()

        ShizukuFpsManager.init {
            runOnUiThread {
                if (currentTab == 2) renderCurrentTab()
            }
        }

        buildShell()
        renderCurrentTab()
        checkForUpdatesThenWhatsNew()
    }

    override fun onResume() {
        super.onResume()
        shimmerBtnRef?.startShimmer()
        // Sync buttons with actual service status (handles Game Turbo / Game Genie process kill)
        renderCurrentTab()
    }

    override fun onPause() {
        shimmerBtnRef?.stopShimmer()
        super.onPause()
    }

    override fun onDestroy() {
        netExecutor.shutdownNow()
        super.onDestroy()
    }

    private fun isDark(): Boolean {
        return when (prefs.themeMode) {
            0 -> true
            1 -> false
            else -> (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        }
    }

    private fun applyThemeSetting() {
        val mode = when (prefs.themeMode) {
            0 -> AppCompatDelegate.MODE_NIGHT_YES
            1 -> AppCompatDelegate.MODE_NIGHT_NO
            else -> AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM
        }
        AppCompatDelegate.setDefaultNightMode(mode)
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()
    private fun t(key: String): String = LangManager.t(prefs.appLang, key)

    private fun cBg() = Color.parseColor(if (isDark()) "#0B1117" else "#F4F7FA")
    private fun cCard() = Color.parseColor(if (isDark()) "#141D26" else "#FFFFFF")
    private fun cSurface() = Color.parseColor(if (isDark()) "#1E2A36" else "#E2E8F0")
    private fun cText() = Color.parseColor(if (isDark()) "#F1F5F9" else "#0F172A")
    private fun cSubText() = Color.parseColor(if (isDark()) "#94A3B8" else "#475569")
    private val cNeon = Color.parseColor("#00E676")
    private val cDanger = Color.parseColor("#FF4D4F")

    private fun buildShell() {
        val rtl = LangManager.isRtl(prefs.appLang)
        rootLayout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(cBg())
            layoutDirection = if (rtl) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR
        }

        // Top Bar
        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(10))
        }

        val brand = TextView(this).apply {
            text = "▶ ReClip"
            setTextColor(cNeon)
            textSize = 20f
            setTypeface(null, android.graphics.Typeface.BOLD)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }

        val langBtn = TextView(this).apply {
            text = "🌐 ${prefs.appLang.uppercase()}"
            setTextColor(cText())
            textSize = 13f
            setTypeface(null, android.graphics.Typeface.BOLD)
            setPadding(dp(12), dp(7), dp(12), dp(7))
            background = roundedDrawable(cSurface(), 12)
            setOnClickListener { showLanguagePickerDialog() }
        }

        topBar.addView(brand)
        topBar.addView(langBtn)
        rootLayout.addView(topBar)

        // Scrollable Body
        contentContainer = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f
            )
            isFillViewport = true
        }
        rootLayout.addView(contentContainer)

        // Bottom Navigation
        bottomNav = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setBackgroundColor(cCard())
            setPadding(dp(6), dp(8), dp(6), dp(10))
        }
        rootLayout.addView(bottomNav)

        setContentView(rootLayout)
    }

    private fun renderBottomNav() {
        bottomNav.removeAllViews()
        val tabs = listOf(
            Pair("🏠", t("nav_home")),
            Pair("▶", t("nav_reclip")),
            Pair("⚡", t("nav_perf")),
            Pair("文A", t("nav_translate"))
        )
        tabs.forEachIndexed { idx, (icon, label) ->
            val selected = idx == currentTab
            val col = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                setPadding(dp(4), dp(4), dp(4), dp(4))
                setOnClickListener {
                    currentTab = idx
                    renderCurrentTab()
                }
            }
            col.addView(TextView(this).apply {
                text = icon
                textSize = 16f
                setTextColor(if (selected) cNeon else cSubText())
                gravity = Gravity.CENTER
            })
            col.addView(TextView(this).apply {
                text = label
                textSize = 11.5f
                setTypeface(null, if (selected) android.graphics.Typeface.BOLD else android.graphics.Typeface.NORMAL)
                setTextColor(if (selected) cNeon else cSubText())
                gravity = Gravity.CENTER
            })
            bottomNav.addView(col)
        }
    }

    private fun renderCurrentTab() {
        shimmerBtnRef?.stopShimmer()
        shimmerBtnRef = null
        renderBottomNav()
        contentContainer.removeAllViews()

        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(6), dp(14), dp(20))
        }

        when (currentTab) {
            0 -> buildHomeTab(page)
            1 -> buildReClipTab(page)
            2 -> buildPerfTab(page)
            3 -> buildTranslateTab(page)
        }
        contentContainer.addView(page)
    }

    // ==================== TAB 0: HOME ====================
    private fun buildHomeTab(page: LinearLayout) {
        val rtl = LangManager.isRtl(prefs.appLang)

        // Welcome Card (Strict RTL alignment + BiDi isolation for Arabic)
        val welcomeCard = makeCard()
        welcomeCard.addView(makeSectionTitle(t("welcome_title"), rtl))
        listOf("welcome_reclip", "welcome_perf", "welcome_translate").forEach { key ->
            welcomeCard.addView(TextView(this).apply {
                text = t(key)
                setTextColor(cText())
                textSize = 13.5f
                setPadding(0, dp(4), 0, dp(4))
                if (rtl) {
                    textDirection = View.TEXT_DIRECTION_RTL
                    gravity = Gravity.END
                }
            })
        }
        page.addView(welcomeCard)

        // Theme Card
        val themeCard = makeCard()
        themeCard.addView(makeSectionTitle(t("theme_title"), rtl))
        val themeRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(8), 0, 0)
        }
        listOf(t("theme_dark"), t("theme_light"), t("theme_system")).forEachIndexed { idx, label ->
            val active = prefs.themeMode == idx
            val btn = TextView(this).apply {
                text = label
                gravity = Gravity.CENTER
                textSize = 13f
                setTypeface(null, android.graphics.Typeface.BOLD)
                setTextColor(if (active) Color.parseColor("#04120A") else cText())
                background = roundedDrawable(if (active) cNeon else cSurface(), 12)
                setPadding(dp(8), dp(10), dp(8), dp(10))
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = if (idx < 2) dp(8) else 0
                }
                setOnClickListener {
                    prefs.themeMode = idx
                    applyThemeSetting()
                    buildShell()
                    renderCurrentTab()
                }
            }
            themeRow.addView(btn)
        }
        themeCard.addView(themeRow)
        page.addView(themeCard)

        // Device Info Card
        val devCard = makeCard()
        devCard.addView(makeSectionTitle(t("device_title"), rtl))
        val am = getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val mi = ActivityManager.MemoryInfo()
        am.getMemoryInfo(mi)
        val totalGb = String.format("%.1f GB", mi.totalMem / (1024.0 * 1024.0 * 1024.0))
        val soc = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) Build.SOC_MODEL else Build.HARDWARE
        listOf(
            "Model: ${Build.MODEL}",
            "SoC: $soc",
            "RAM: $totalGb"
        ).forEach { line ->
            devCard.addView(TextView(this).apply {
                text = line
                setTextColor(cSubText())
                textSize = 13.5f
                setPadding(0, dp(2), 0, dp(2))
            })
        }
        page.addView(devCard)

        // imBROLY Optimizer Card with Shimmer Button
        val optCard = makeCard()
        optCard.addView(makeSectionTitle(t("optimizer_title"), rtl))
        optCard.addView(TextView(this).apply {
            text = t("optimizer_desc")
            setTextColor(cSubText())
            textSize = 13.5f
            setPadding(0, dp(4), 0, dp(12))
            if (rtl) {
                textDirection = View.TEXT_DIRECTION_RTL
                gravity = Gravity.END
            }
        })
        val shimmer = ShimmerButton(this).apply {
            text = t("optimizer_btn")
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            )
            setOnClickListener {
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://imbroly-optimizer.netlify.app/")))
            }
        }
        shimmerBtnRef = shimmer
        optCard.addView(shimmer)
        page.addView(optCard)
    }

    // ==================== TAB 1: RECLIP ====================
    private fun buildReClipTab(page: LinearLayout) {
        val rtl = LangManager.isRtl(prefs.appLang)

        // Permissions Card (including RESTORED 1-click Battery Optimization Bypass)
        val permCard = makeCard()
        permCard.addView(makeSectionTitle(t("perms_title"), rtl))

        val overlayOk = Settings.canDrawOverlays(this)
        addPermRow(permCard, t("perm_overlay"), overlayOk) {
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
        }

        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        val batteryOk = pm.isIgnoringBatteryOptimizations(packageName)
        addPermRow(permCard, t("perm_battery"), batteryOk) {
            try {
                startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName")))
            } catch (_: Throwable) {
                startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
            }
        }

        val notifOk = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        addPermRow(permCard, t("perm_notif"), notifOk) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                permLauncher.launch(arrayOf(Manifest.permission.POST_NOTIFICATIONS))
            }
        }

        val micOk = ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        addPermRow(permCard, t("perm_mic"), micOk) {
            permLauncher.launch(arrayOf(Manifest.permission.RECORD_AUDIO))
        }
        page.addView(permCard)

        // 1-Click Presets Card
        val presetCard = makeCard()
        presetCard.addView(makeSectionTitle(t("presets_title"), rtl))
        val presetRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(8), 0, 0)
        }
        val presets = listOf(
            Triple(t("preset_light"), Triple(720, 30, 6), prefs.videoResolution == 720),
            Triple(t("preset_balanced"), Triple(1080, 60, 14), prefs.videoResolution == 1080),
            Triple(t("preset_creator"), Triple(1440, 60, 30), prefs.videoResolution == 1440)
        )
        presets.forEachIndexed { idx, (label, spec, active) ->
            presetRow.addView(TextView(this).apply {
                text = label
                gravity = Gravity.CENTER
                textSize = 11.5f
                setTypeface(null, android.graphics.Typeface.BOLD)
                setTextColor(if (active) Color.parseColor("#04120A") else cText())
                background = roundedDrawable(if (active) cNeon else cSurface(), 12)
                setPadding(dp(6), dp(10), dp(6), dp(10))
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = if (idx < 2) dp(6) else 0
                }
                setOnClickListener {
                    prefs.videoResolution = spec.first
                    prefs.videoFps = spec.second
                    prefs.videoBitrateMbps = spec.third
                    renderCurrentTab()
                }
            })
        }
        presetCard.addView(presetRow)
        page.addView(presetCard)

        // Audio & Bubble Controls Card (All Modern Switches & Modern Sliders)
        val ctrlCard = makeCard()
        ctrlCard.addView(makeSectionTitle("${t("duration_label")}: ${prefs.clipDurationSec}s", rtl))

        addSwitchRow(ctrlCard, t("rec_internal"), prefs.recordInternalAudio) { prefs.recordInternalAudio = it }
        addSwitchRow(ctrlCard, t("rec_mic"), prefs.recordMicAudio) { prefs.recordMicAudio = it }

        addSliderRow(ctrlCard, t("game_vol"), 0, 200, prefs.gameVolumePercent, "%") {
            prefs.gameVolumePercent = it
        }
        addSliderRow(ctrlCard, t("mic_vol"), 0, 200, prefs.micVolumePercent, "%") {
            prefs.micVolumePercent = it
        }
        addSliderRow(ctrlCard, t("bubble_opacity"), 20, 100, prefs.bubbleOpacityPercent, "%") {
            prefs.bubbleOpacityPercent = it
            if (ReplayService.isRunning) {
                startService(Intent(this, ReplayService::class.java).apply { action = ReplayService.ACTION_REFRESH_UI })
            }
        }

        // Separate START (Green) & STOP (Red) buttons
        ctrlCard.addView(makeStartStopRow(
            isRunning = ReplayService.isRunning,
            onStart = {
                if (!Settings.canDrawOverlays(this)) {
                    OverlayHelper.showFloatingBanner(this, "Allow Overlay permission first", isError = true)
                    return@makeStartStopRow
                }
                pendingProjectionTarget = 1
                val mpm = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
                projectionLauncher.launch(mpm.createScreenCaptureIntent())
            },
            onStop = {
                stopService(Intent(this, ReplayService::class.java))
                rootLayout.postDelayed({ renderCurrentTab() }, 150L)
            }
        ))
        page.addView(ctrlCard)
    }

    // ==================== TAB 2: PERF / FPS ====================
    private fun buildPerfTab(page: LinearLayout) {
        val rtl = LangManager.isRtl(prefs.appLang)
        val card = makeCard()
        card.addView(makeSectionTitle(t("perf_title"), rtl))
        card.addView(TextView(this).apply {
            text = t("perf_hint")
            setTextColor(cSubText())
            textSize = 13f
            setPadding(0, dp(4), 0, dp(10))
        })

        // Shizuku Live Status Banner
        val shizukuOk = ShizukuFpsManager.hasShizukuPermission()
        val shizukuRunning = ShizukuFpsManager.isShizukuRunning()
        val statusBox = TextView(this).apply {
            text = if (shizukuOk) "✅ " + t("shizuku_ok") else "⚠️ " + t("shizuku_req")
            setTextColor(if (shizukuOk) cNeon else Color.parseColor("#FFAB40"))
            textSize = 13f
            setTypeface(null, android.graphics.Typeface.BOLD)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = roundedDrawable(cSurface(), 12)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(8) }
        }
        card.addView(statusBox)

        if (!shizukuOk) {
            val shizBtn = TextView(this).apply {
                text = if (shizukuRunning) t("shizuku_btn_auth") else t("shizuku_btn_install")
                gravity = Gravity.CENTER
                setTextColor(cText())
                textSize = 13.5f
                setTypeface(null, android.graphics.Typeface.BOLD)
                setPadding(dp(12), dp(11), dp(12), dp(11))
                background = roundedDrawable(cSurface(), 12)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(10) }
                setOnClickListener {
                    if (shizukuRunning) {
                        ShizukuFpsManager.requestPermissionIfNeeded()
                    } else {
                        startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://play.google.com/store/apps/details?id=moe.shizuku.privileged.api")))
                    }
                }
            }
            card.addView(shizBtn)
        }

        // Modern Switches for all Perf metrics + Click-through Lock
        addSwitchRow(card, t("show_fps"), prefs.showFps) { prefs.showFps = it; refreshPerf() }
        addSwitchRow(card, t("show_cpu"), prefs.showCpu) { prefs.showCpu = it; refreshPerf() }
        addSwitchRow(card, t("show_gpu"), prefs.showGpu) { prefs.showGpu = it; refreshPerf() }
        addSwitchRow(card, t("show_bat_temp"), prefs.showBatTemp) { prefs.showBatTemp = it; refreshPerf() }
        addSwitchRow(card, t("show_bat_lvl"), prefs.showBatLevel) { prefs.showBatLevel = it; refreshPerf() }
        addSwitchRow(card, t("show_ram_free"), prefs.showRamFree) { prefs.showRamFree = it; refreshPerf() }
        addSwitchRow(card, t("show_ram_used"), prefs.showRamUsed) { prefs.showRamUsed = it; refreshPerf() }
        addSwitchRow(card, t("perf_lock"), prefs.perfClickThroughLocked) {
            prefs.perfClickThroughLocked = it
            refreshPerf()
        }

        // 3 Overlay Styles (Thin Bar 1-line, Vertical Box, No Background Transparent)
        card.addView(TextView(this).apply {
            text = t("layout_title")
            setTextColor(cText())
            textSize = 13.5f
            setTypeface(null, android.graphics.Typeface.BOLD)
            setPadding(0, dp(10), 0, dp(6))
        })
        val styleRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        listOf(t("layout_bar"), t("layout_box"), t("layout_nobg")).forEachIndexed { idx, label ->
            val active = prefs.perfLayoutMode == idx
            styleRow.addView(TextView(this).apply {
                text = label
                gravity = Gravity.CENTER
                textSize = 11.5f
                setTypeface(null, android.graphics.Typeface.BOLD)
                setTextColor(if (active) Color.parseColor("#04120A") else cText())
                background = roundedDrawable(if (active) cNeon else cSurface(), 10)
                setPadding(dp(6), dp(9), dp(6), dp(9))
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = if (idx < 2) dp(6) else 0
                }
                setOnClickListener {
                    prefs.perfLayoutMode = idx
                    refreshPerf()
                    renderCurrentTab()
                }
            })
        }
        card.addView(styleRow)

        // Ultra-compact Text Size Slider (6sp..16sp) & Background Opacity Slider (0%..100%)
        addSliderRow(card, t("text_size"), 6, 16, prefs.perfTextSizeSp, "sp") {
            prefs.perfTextSizeSp = it
            refreshPerf()
        }
        addSliderRow(card, t("bg_opacity"), 0, 100, prefs.perfBgOpacityPercent, "%") {
            prefs.perfBgOpacityPercent = it
            refreshPerf()
        }

        // Separate START (Green) and STOP (Red) buttons in Perf tab
        card.addView(makeStartStopRow(
            isRunning = PerfOverlayService.isRunning,
            onStart = {
                if (!Settings.canDrawOverlays(this)) {
                    OverlayHelper.showFloatingBanner(this, "Allow Overlay permission first", isError = true)
                    return@makeStartStopRow
                }
                if (ShizukuFpsManager.isShizukuRunning() && !ShizukuFpsManager.hasShizukuPermission()) {
                    ShizukuFpsManager.requestPermissionIfNeeded()
                }
                ContextCompat.startForegroundService(this, Intent(this, PerfOverlayService::class.java))
                rootLayout.postDelayed({ renderCurrentTab() }, 180L)
            },
            onStop = {
                stopService(Intent(this, PerfOverlayService::class.java))
                rootLayout.postDelayed({ renderCurrentTab() }, 150L)
            }
        ))

        page.addView(card)
    }

    private fun refreshPerf() {
        if (PerfOverlayService.isRunning) {
            startService(Intent(this, PerfOverlayService::class.java).apply {
                action = PerfOverlayService.ACTION_REFRESH_STYLE
            })
        }
    }

    // ==================== TAB 3: TRANSLATE (15 LANGUAGES SYNCED) ====================
    private fun buildTranslateTab(page: LinearLayout) {
        val rtl = LangManager.isRtl(prefs.appLang)
        val card = makeCard()
        card.addView(makeSectionTitle(t("tr_title"), rtl))

        val srcLabel = if (prefs.translateSourceLang == "auto") {
            t("tr_auto")
        } else {
            LangManager.ALL_LANGUAGES.firstOrNull { it.code == prefs.translateSourceLang }?.label ?: prefs.translateSourceLang
        }
        addPickerRow(card, t("tr_src"), srcLabel) {
            val items = listOf(LangManager.LanguageItem("auto", t("tr_auto"))) + LangManager.ALL_LANGUAGES
            showModernListDialog(t("tr_src"), items.map { it.label }) { idx ->
                prefs.translateSourceLang = items[idx].code
                renderCurrentTab()
            }
        }

        val tgtLabel = LangManager.ALL_LANGUAGES.firstOrNull { it.code == prefs.translateTargetLang }?.label ?: prefs.translateTargetLang
        addPickerRow(card, t("tr_tgt"), tgtLabel) {
            val items = LangManager.ALL_LANGUAGES
            showModernListDialog(t("tr_tgt"), items.map { it.label }) { idx ->
                prefs.translateTargetLang = items[idx].code
                renderCurrentTab()
            }
        }

        addSwitchRow(card, t("tr_online"), prefs.translateUseOnline) {
            prefs.translateUseOnline = it
        }

        addSliderRow(card, t("bubble_opacity"), 20, 100, prefs.translateBubbleOpacityPercent, "%") {
            prefs.translateBubbleOpacityPercent = it
            if (TranslateOverlayService.isRunning) {
                startService(Intent(this, TranslateOverlayService::class.java).apply {
                    action = TranslateOverlayService.ACTION_REFRESH_UI
                })
            }
        }

        card.addView(makeStartStopRow(
            isRunning = TranslateOverlayService.isRunning,
            onStart = {
                if (!Settings.canDrawOverlays(this)) {
                    OverlayHelper.showFloatingBanner(this, "Allow Overlay permission first", isError = true)
                    return@makeStartStopRow
                }
                pendingProjectionTarget = 2
                val mpm = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
                projectionLauncher.launch(mpm.createScreenCaptureIntent())
            },
            onStop = {
                stopService(Intent(this, TranslateOverlayService::class.java))
                rootLayout.postDelayed({ renderCurrentTab() }, 150L)
            }
        ))

        page.addView(card)
    }

    // ==================== UPDATE CHECK + ONE-TIME WHAT'S NEW DIALOG ====================
    private fun checkForUpdatesThenWhatsNew() {
        netExecutor.execute {
            var updateFound = false
            try {
                val url = URL("https://raw.githubusercontent.com/imBROLY/ReClip/main/version.json")
                val conn = (url.openConnection() as HttpURLConnection).apply {
                    connectTimeout = 4000
                    readTimeout = 4000
                }
                if (conn.responseCode == 200) {
                    val json = JSONObject(conn.inputStream.bufferedReader().readText())
                    val remoteCode = json.optInt("versionCode", 0)
                    val remoteName = json.optString("versionName", "")
                    val apkUrl = json.optString("apkUrl", "")
                    if (remoteCode > BuildConfig.VERSION_CODE && apkUrl.isNotEmpty()) {
                        updateFound = true
                        runOnUiThread {
                            updateDialogShowing = true
                            showModernMessageDialog(
                                title = "${t("update_title")} (v$remoteName)",
                                body = json.optJSONObject("changelog")?.optString(prefs.appLang)
                                    ?: json.optJSONObject("changelog")?.optString("en")
                                    ?: "",
                                positiveText = t("update_btn"),
                                negativeText = t("btn_later"),
                                onPositive = {
                                    startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(apkUrl)))
                                }
                            )
                        }
                    }
                }
            } catch (_: Throwable) {}

            if (!updateFound) {
                runOnUiThread { showWhatsNewOnceIfNeeded() }
            }
        }
    }

    private fun showWhatsNewOnceIfNeeded() {
        if (updateDialogShowing) return
        if (prefs.lastSeenVersionCode < BuildConfig.VERSION_CODE) {
            // Mark seen immediately so rotation or outside tap NEVER triggers it again
            prefs.lastSeenVersionCode = BuildConfig.VERSION_CODE
            showModernMessageDialog(
                title = t("whats_new_title"),
                body = t("whats_new_body"),
                positiveText = t("btn_got_it"),
                negativeText = null,
                onPositive = {}
            )
        }
    }

    // ==================== MODERN UI HELPERS ====================
    private fun roundedDrawable(color: Int, radiusDp: Int): GradientDrawable = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadius = dp(radiusDp).toFloat()
        setColor(color)
    }

    private fun makeCard(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = roundedDrawable(cCard(), 16)
        setPadding(dp(16), dp(14), dp(16), dp(16))
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(12) }
    }

    private fun makeSectionTitle(text: String, rtl: Boolean): TextView = TextView(this).apply {
        this.text = text
        setTextColor(cNeon)
        textSize = 15.5f
        setTypeface(null, android.graphics.Typeface.BOLD)
        setPadding(0, 0, 0, dp(6))
        if (rtl) {
            textDirection = View.TEXT_DIRECTION_RTL
            gravity = Gravity.END
        }
    }

    private fun addPermRow(parent: LinearLayout, label: String, granted: Boolean, onClick: () -> Unit) {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(6), 0, dp(6))
        }
        row.addView(TextView(this).apply {
            text = label
            setTextColor(cText())
            textSize = 13f
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        row.addView(TextView(this).apply {
            text = if (granted) "✓ " + t("perm_granted") else t("perm_grant")
            setTextColor(if (granted) Color.parseColor("#04120A") else cText())
            textSize = 12f
            setTypeface(null, android.graphics.Typeface.BOLD)
            setPadding(dp(12), dp(6), dp(12), dp(6))
            background = roundedDrawable(if (granted) cNeon else cSurface(), 10)
            if (!granted) setOnClickListener { onClick() }
        })
        parent.addView(row)
    }

    private fun addSwitchRow(parent: LinearLayout, label: String, initial: Boolean, onChange: (Boolean) -> Unit) {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(6), 0, dp(6))
        }
        row.addView(TextView(this).apply {
            text = label
            setTextColor(cText())
            textSize = 13.5f
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        val sw = ModernSwitch(this).apply {
            isDarkTheme = isDark()
            setChecked(initial, animate = false, notify = false)
            onCheckedChangeListener = onChange
        }
        row.addView(sw)
        parent.addView(row)
    }

    private fun addSliderRow(
        parent: LinearLayout,
        label: String,
        min: Int,
        max: Int,
        initial: Int,
        suffix: String,
        onChange: (Int) -> Unit
    ) {
        val header = TextView(this).apply {
            text = "$label : $initial$suffix"
            setTextColor(cText())
            textSize = 13f
            setPadding(0, dp(8), 0, dp(2))
        }
        val slider = ModernSlider(this).apply {
            isDarkTheme = isDark()
            minValue = min
            maxValue = max
            value = initial
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            )
            onValueChanged = { v, _ ->
                header.text = "$label : $v$suffix"
                onChange(v)
            }
        }
        parent.addView(header)
        parent.addView(slider)
    }

    private fun addPickerRow(parent: LinearLayout, label: String, currentVal: String, onClick: () -> Unit) {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(8), 0, dp(8))
        }
        row.addView(TextView(this).apply {
            text = label
            setTextColor(cText())
            textSize = 13.5f
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        row.addView(TextView(this).apply {
            text = "$currentVal  ▾"
            setTextColor(cNeon)
            textSize = 13f
            setTypeface(null, android.graphics.Typeface.BOLD)
            setPadding(dp(12), dp(8), dp(12), dp(8))
            background = roundedDrawable(cSurface(), 10)
            setOnClickListener { onClick() }
        })
        parent.addView(row)
    }

    private fun makeStartStopRow(isRunning: Boolean, onStart: () -> Unit, onStop: () -> Unit): LinearLayout {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(14), 0, 0)
        }
        val startBtn = TextView(this).apply {
            text = t("btn_start")
            gravity = Gravity.CENTER
            textSize = 14f
            setTypeface(null, android.graphics.Typeface.BOLD)
            setTextColor(if (!isRunning) Color.parseColor("#04120A") else cSubText())
            background = roundedDrawable(if (!isRunning) cNeon else cSurface(), 12)
            setPadding(dp(12), dp(13), dp(12), dp(13))
            alpha = if (!isRunning) 1f else 0.45f
            isEnabled = !isRunning
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(8)
            }
            setOnClickListener { if (!isRunning) onStart() }
        }
        val stopBtn = TextView(this).apply {
            text = t("btn_stop")
            gravity = Gravity.CENTER
            textSize = 14f
            setTypeface(null, android.graphics.Typeface.BOLD)
            setTextColor(if (isRunning) Color.WHITE else cSubText())
            background = roundedDrawable(if (isRunning) cDanger else cSurface(), 12)
            setPadding(dp(12), dp(13), dp(12), dp(13))
            alpha = if (isRunning) 1f else 0.45f
            isEnabled = isRunning
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            setOnClickListener { if (isRunning) onStop() }
        }
        row.addView(startBtn)
        row.addView(stopBtn)
        return row
    }

    private fun showLanguagePickerDialog() {
        val items = LangManager.ALL_LANGUAGES
        showModernListDialog("Language", items.map { it.label }) { idx ->
            prefs.appLang = items[idx].code
            buildShell()
            renderCurrentTab()
        }
    }

    private fun showModernListDialog(title: String, items: List<String>, onSelect: (Int) -> Unit) {
        val dialog = Dialog(this)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))

        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = roundedDrawable(cCard(), 18)
            setPadding(dp(16), dp(16), dp(16), dp(16))
        }
        box.addView(TextView(this).apply {
            text = title
            setTextColor(cNeon)
            textSize = 16f
            setTypeface(null, android.graphics.Typeface.BOLD)
            setPadding(0, 0, 0, dp(10))
        })
        val scroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(280), dp(340))
        }
        val listCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        items.forEachIndexed { i, item ->
            listCol.addView(TextView(this).apply {
                text = item
                setTextColor(cText())
                textSize = 14.5f
                setPadding(dp(10), dp(11), dp(10), dp(11))
                setOnClickListener {
                    dialog.dismiss()
                    onSelect(i)
                }
            })
        }
        scroll.addView(listCol)
        box.addView(scroll)
        dialog.setContentView(box)
        dialog.show()
    }

    private fun showModernMessageDialog(
        title: String,
        body: String,
        positiveText: String,
        negativeText: String?,
        onPositive: () -> Unit
    ) {
        val rtl = LangManager.isRtl(prefs.appLang)
        val dialog = Dialog(this)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))

        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = roundedDrawable(cCard(), 20)
            setPadding(dp(20), dp(18), dp(20), dp(18))
            layoutParams = LinearLayout.LayoutParams(dp(310), LinearLayout.LayoutParams.WRAP_CONTENT)
        }
        box.addView(TextView(this).apply {
            text = title
            setTextColor(cNeon)
            textSize = 17f
            setTypeface(null, android.graphics.Typeface.BOLD)
            setPadding(0, 0, 0, dp(10))
            if (rtl) { textDirection = View.TEXT_DIRECTION_RTL; gravity = Gravity.END }
        })
        val scroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        scroll.addView(TextView(this).apply {
            text = body
            setTextColor(cText())
            textSize = 13.5f
            setLineSpacing(dp(4).toFloat(), 1f)
            if (rtl) { textDirection = View.TEXT_DIRECTION_RTL; gravity = Gravity.END }
        })
        box.addView(scroll)

        val btnRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(16), 0, 0)
        }
        if (negativeText != null) {
            btnRow.addView(TextView(this).apply {
                text = negativeText
                gravity = Gravity.CENTER
                setTextColor(cSubText())
                textSize = 14f
                setTypeface(null, android.graphics.Typeface.BOLD)
                background = roundedDrawable(cSurface(), 12)
                setPadding(dp(12), dp(11), dp(12), dp(11))
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = dp(8)
                }
                setOnClickListener { dialog.dismiss() }
            })
        }
        btnRow.addView(TextView(this).apply {
            text = positiveText
            gravity = Gravity.CENTER
            setTextColor(Color.parseColor("#04120A"))
            textSize = 14f
            setTypeface(null, android.graphics.Typeface.BOLD)
            background = roundedDrawable(cNeon, 12)
            setPadding(dp(12), dp(11), dp(12), dp(11))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            setOnClickListener {
                dialog.dismiss()
                onPositive()
            }
        })
        box.addView(btnRow)
        dialog.setContentView(box)
        dialog.show()
    }
}
