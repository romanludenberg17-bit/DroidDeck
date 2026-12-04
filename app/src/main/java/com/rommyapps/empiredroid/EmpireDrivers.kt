package com.rommyapps.empiredroid

import android.app.Activity
import android.os.Handler
import android.os.Looper
import android.util.Log
import com.droiddeck.launcher.DriverMenus
import com.droiddeck.launcher.gpu.TurnipDriver
import com.droiddeck.launcher.session.SessionPrefs

/** Applies the player's GPU driver choice through DroidDeck's own driver logic. Index 0 is always Auto. */
object EmpireDrivers {
    private const val TIMEOUT_MS = 10 * 60_000L

    fun describe(activity: Activity): String = buildString {
        append("mode=").append(SessionPrefs.gpuDriverMode(activity))
        append(" linux=").append(SessionPrefs.linuxDriver(activity).ifEmpty { "runtime" })
        append(" android=").append(SessionPrefs.androidDriver(activity).ifEmpty { "auto" })
        append(" venus=").append(SessionPrefs.venus(activity))
        append(" vkBridge=").append(SessionPrefs.vkBridge(activity))
    }

    /** Main thread only. Calls [done] on the main thread with DroidDeck's status line (may be empty). */
    fun apply(activity: Activity, hw: HardwareProfile, choice: Int, progress: (String) -> Unit, done: (String) -> Unit) {
        val ui = Handler(Looper.getMainLooper())
        val pick = choice.coerceIn(0, hw.driverChoices().size - 1)
        when {
            hw.vendor == HardwareProfile.Vendor.ADRENO && pick == 1 -> {
                SessionPrefs.setGpuDriverMode(activity, SessionPrefs.GPU_DRIVERS_MANUAL)
                SessionPrefs.setLinuxDriver(activity, "")
                SessionPrefs.setAndroidDriver(activity, TurnipDriver.AUTO)
                done(""); return
            }
            hw.vendor == HardwareProfile.Vendor.MALI && pick > 0 -> {
                SessionPrefs.setGpuDriverMode(activity, SessionPrefs.GPU_DRIVERS_MANUAL)
                SessionPrefs.setLinuxDriver(activity, "")
                SessionPrefs.setAndroidDriver(activity, TurnipDriver.AUTO)
                SessionPrefs.setVenus(activity, pick == 1)
                SessionPrefs.setVkBridge(activity, pick == 2)
                done(""); return
            }
        }
        val menus = runCatching { DriverMenus(activity, ui) }.getOrElse {
            Log.w("EmpireDrivers", "driver menus", it)
            SessionPrefs.setGpuDriverMode(activity, SessionPrefs.GPU_DRIVERS_AUTO)
            SessionPrefs.ensurePowerVrAutoDrivers(activity)
            done(""); return
        }
        menus.setMode(auto = true)
        menus.ensureAuto(force = true)
        val started = System.currentTimeMillis()
        val poll = object : Runnable {
            override fun run() {
                val busy = menus.pairBusy != null || menus.releaseChecking
                if (busy && System.currentTimeMillis() - started < TIMEOUT_MS) {
                    progress(menus.autoStatus.ifEmpty { Lang.t("Подбираем драйвер видеочипа", "Choosing the graphics driver") })
                    ui.postDelayed(this, 500)
                } else {
                    Log.i("EmpireDrivers", "auto: ${menus.autoStatus} (${describe(activity)})")
                    done(menus.autoStatus)
                }
            }
        }
        ui.postDelayed(poll, 300)
    }
}
