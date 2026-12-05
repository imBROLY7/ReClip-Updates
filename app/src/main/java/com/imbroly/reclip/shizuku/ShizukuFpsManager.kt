package com.imbroly.reclip.shizuku

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.IBinder
import com.imbroly.reclip.BuildConfig
import com.imbroly.reclip.IFpsService
import rikka.shizuku.Shizuku

object ShizukuFpsManager {
    private const val SHIZUKU_REQ_CODE = 10201
    private var fpsService: IFpsService? = null
    private var isBound = false
    private var onStateChanged: (() -> Unit)? = null

    private val userServiceArgs by lazy {
        Shizuku.UserServiceArgs(
            ComponentName(BuildConfig.APPLICATION_ID, FpsUserService::class.java.name)
        )
            .daemon(false)
            .processNameSuffix("fps_service")
            .debuggable(BuildConfig.DEBUG)
            .version(BuildConfig.VERSION_CODE)
    }

    private val serviceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            if (service != null && service.pingBinder()) {
                fpsService = IFpsService.Stub.asInterface(service)
                isBound = true
                onStateChanged?.invoke()
            }
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            fpsService = null
            isBound = false
            onStateChanged?.invoke()
        }
    }

    private val binderDeadListener = Shizuku.OnBinderDeadListener {
        fpsService = null
        isBound = false
        onStateChanged?.invoke()
    }

    private val permissionListener = Shizuku.OnRequestPermissionResultListener { code, result ->
        if (code == SHIZUKU_REQ_CODE && result == PackageManager.PERMISSION_GRANTED) {
            bindIfReady()
        }
        onStateChanged?.invoke()
    }

    fun init(listener: () -> Unit) {
        onStateChanged = listener
        try {
            Shizuku.addBinderDeadListener(binderDeadListener)
            Shizuku.addRequestPermissionResultListener(permissionListener)
        } catch (_: Throwable) { }
    }

    fun isShizukuInstalled(context: Context): Boolean {
        return try {
            context.packageManager.getPackageInfo("moe.shizuku.privileged.api", 0)
            true
        } catch (_: Throwable) {
            false
        }
    }

    fun isShizukuRunning(): Boolean {
        return try {
            Shizuku.pingBinder()
        } catch (_: Throwable) {
            false
        }
    }

    fun hasShizukuPermission(): Boolean {
        return try {
            if (!isShizukuRunning()) false
            else if (Shizuku.isPreV11()) false
            else Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
        } catch (_: Throwable) {
            false
        }
    }

    fun requestPermissionIfNeeded() {
        try {
            if (isShizukuRunning() && !hasShizukuPermission()) {
                Shizuku.requestPermission(SHIZUKU_REQ_CODE)
            } else if (hasShizukuPermission()) {
                bindIfReady()
            }
        } catch (_: Throwable) { }
    }

    fun bindIfReady() {
        if (!hasShizukuPermission() || isBound) return
        try {
            Shizuku.bindUserService(userServiceArgs, serviceConnection)
        } catch (_: Throwable) { }
    }

    fun unbind() {
        if (!isBound) return
        try {
            Shizuku.unbindUserService(userServiceArgs, serviceConnection, true)
        } catch (_: Throwable) { }
        fpsService = null
        isBound = false
    }

    /**
     * Returns real game FPS (>= 0) if Shizuku is active & authorized,
     * or -1f when Shizuku is unavailable/stopped (NEVER returns fake 120Hz!).
     */
    fun readRealFps(): Float {
        if (!hasShizukuPermission()) {
            fpsService = null
            isBound = false
            return -1f
        }
        if (!isBound) {
            bindIfReady()
            return -1f
        }
        return try {
            fpsService?.getRealGameFps() ?: -1f
        } catch (_: Throwable) {
            fpsService = null
            isBound = false
            -1f
        }
    }
}
