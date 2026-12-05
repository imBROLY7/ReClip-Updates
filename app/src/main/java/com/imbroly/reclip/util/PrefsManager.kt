package com.imbroly.reclip.util

import android.content.Context
import android.content.SharedPreferences

class PrefsManager(context: Context) {
    private val prefs: SharedPreferences =
        context.getSharedPreferences("reclip_prefs_v102", Context.MODE_PRIVATE)

    var appLang: String
        get() = prefs.getString("app_lang", "en") ?: "en"
        set(v) = prefs.edit().putString("app_lang", v).apply()

    var themeMode: Int // 0 = Dark, 1 = Light, 2 = System
        get() = prefs.getInt("theme_mode", 0)
        set(v) = prefs.edit().putInt("theme_mode", v).apply()

    var lastSeenVersionCode: Int
        get() = prefs.getInt("last_seen_version_code", 0)
        set(v) = prefs.edit().putInt("last_seen_version_code", v).apply()

    // ReClip settings
    var clipDurationSec: Int
        get() = prefs.getInt("clip_duration_sec", 30)
        set(v) = prefs.edit().putInt("clip_duration_sec", v.coerceIn(10, 120)).apply()

    var videoResolution: Int // 720, 1080, 1440
        get() = prefs.getInt("video_res", 1080)
        set(v) = prefs.edit().putInt("video_res", v).apply()

    var videoFps: Int // 30, 60, 120
        get() = prefs.getInt("video_fps", 60)
        set(v) = prefs.edit().putInt("video_fps", v).apply()

    var videoBitrateMbps: Int
        get() = prefs.getInt("video_bitrate", 14)
        set(v) = prefs.edit().putInt("video_bitrate", v.coerceIn(4, 50)).apply()

    var recordInternalAudio: Boolean
        get() = prefs.getBoolean("rec_internal_audio", true)
        set(v) = prefs.edit().putBoolean("rec_internal_audio", v).apply()

    var recordMicAudio: Boolean
        get() = prefs.getBoolean("rec_mic_audio", false)
        set(v) = prefs.edit().putBoolean("rec_mic_audio", v).apply()

    var gameVolumePercent: Int
        get() = prefs.getInt("game_vol_pct", 100)
        set(v) = prefs.edit().putInt("game_vol_pct", v.coerceIn(0, 200)).apply()

    var micVolumePercent: Int
        get() = prefs.getInt("mic_vol_pct", 100)
        set(v) = prefs.edit().putInt("mic_vol_pct", v.coerceIn(0, 200)).apply()

    var bubbleOpacityPercent: Int // Min 20% so bubble can never become invisible
        get() = prefs.getInt("bubble_opacity_pct", 90).coerceIn(20, 100)
        set(v) = prefs.edit().putInt("bubble_opacity_pct", v.coerceIn(20, 100)).apply()

    var replayBubbleLocked: Boolean
        get() = prefs.getBoolean("replay_bubble_locked", false)
        set(v) = prefs.edit().putBoolean("replay_bubble_locked", v).apply()

    // Perf overlay settings
    var showFps: Boolean
        get() = prefs.getBoolean("perf_show_fps", true)
        set(v) = prefs.edit().putBoolean("perf_show_fps", v).apply()

    var showCpu: Boolean
        get() = prefs.getBoolean("perf_show_cpu", true)
        set(v) = prefs.edit().putBoolean("perf_show_cpu", v).apply()

    var showGpu: Boolean
        get() = prefs.getBoolean("perf_show_gpu", true)
        set(v) = prefs.edit().putBoolean("perf_show_gpu", v).apply()

    var showBatTemp: Boolean
        get() = prefs.getBoolean("perf_show_bat_temp", true)
        set(v) = prefs.edit().putBoolean("perf_show_bat_temp", v).apply()

    var showBatLevel: Boolean
        get() = prefs.getBoolean("perf_show_bat_lvl", true)
        set(v) = prefs.edit().putBoolean("perf_show_bat_lvl", v).apply()

    var showRamFree: Boolean
        get() = prefs.getBoolean("perf_show_ram_free", true)
        set(v) = prefs.edit().putBoolean("perf_show_ram_free", v).apply()

    var showRamUsed: Boolean
        get() = prefs.getBoolean("perf_show_ram_used", true)
        set(v) = prefs.edit().putBoolean("perf_show_ram_used", v).apply()

    var perfLayoutMode: Int // 0 = Thin bar (1 line), 1 = Vertical box, 2 = Transparent (No BG)
        get() = prefs.getInt("perf_layout_mode", 0)
        set(v) = prefs.edit().putInt("perf_layout_mode", v).apply()

    var perfTextSizeSp: Int // 6..16
        get() = prefs.getInt("perf_text_size", 10).coerceIn(6, 16)
        set(v) = prefs.edit().putInt("perf_text_size", v.coerceIn(6, 16)).apply()

    var perfBgOpacityPercent: Int // 0..100
        get() = prefs.getInt("perf_bg_opacity", 80).coerceIn(0, 100)
        set(v) = prefs.edit().putInt("perf_bg_opacity", v.coerceIn(0, 100)).apply()

    var perfClickThroughLocked: Boolean
        get() = prefs.getBoolean("perf_click_through_locked", false)
        set(v) = prefs.edit().putBoolean("perf_click_through_locked", v).apply()

    // Translate settings
    var translateSourceLang: String
        get() = prefs.getString("tr_src_lang", "auto") ?: "auto"
        set(v) = prefs.edit().putString("tr_src_lang", v).apply()

    var translateTargetLang: String
        get() = prefs.getString("tr_tgt_lang", "ar") ?: "ar"
        set(v) = prefs.edit().putString("tr_tgt_lang", v).apply()

    var translateUseOnline: Boolean
        get() = prefs.getBoolean("tr_use_online", true)
        set(v) = prefs.edit().putBoolean("tr_use_online", v).apply()

    var translateBubbleLocked: Boolean
        get() = prefs.getBoolean("tr_bubble_locked", false)
        set(v) = prefs.edit().putBoolean("tr_bubble_locked", v).apply()

    var translateBubbleOpacityPercent: Int
        get() = prefs.getInt("tr_bubble_opacity_pct", 90).coerceIn(20, 100)
        set(v) = prefs.edit().putInt("tr_bubble_opacity_pct", v.coerceIn(20, 100)).apply()
}
