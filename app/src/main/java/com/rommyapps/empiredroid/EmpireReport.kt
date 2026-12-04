package com.rommyapps.empiredroid

import android.content.Context
import android.os.Build
import android.os.Environment
import com.droiddeck.launcher.core.PhantomProcessLimit
import com.droiddeck.launcher.session.SessionPaths
import com.droiddeck.launcher.session.SessionPrefs
import com.droiddeck.launcher.session.SessionState
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object EmpireReport {
    private const val TAIL = 60_000

    /** Writes Downloads/EmpireDroid-report-*.txt. Call off the main thread. */
    fun write(context: Context, extra: String? = null): File {
        val prefs = EmpirePrefs.of(context)
        val out = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
            "EmpireDroid-report-" + SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date()) + ".txt")
        val sb = StringBuilder()
        sb.append("Empire Droid report\n")
        sb.append(Build.MANUFACTURER).append(' ').append(Build.MODEL).append(", Android ").append(Build.VERSION.RELEASE)
            .append(" (SDK ").append(Build.VERSION.SDK_INT).append(")\n")
        runCatching { sb.append("version ").append(context.packageManager.getPackageInfo(context.packageName, 0).versionName).append('\n') }
        sb.append("\n--- device ---\n").append(runCatching { HardwareProfile(context).toJson().toString(2) }.getOrElse { it.toString() })
        sb.append("\n\n--- settings ---\n").append(prefs.getString(EmpirePrefs.SETTINGS, "{}"))
        sb.append("\n\n--- game ---\n").append(prefs.getString(EmpirePrefs.GAME, "(не выбрана)"))
        sb.append("\n\n--- launcher ---\n")
        for ((k, v) in prefs.all.toSortedMap()) if (k != EmpirePrefs.SETTINGS && k != EmpirePrefs.GAME && k != EmpirePrefs.LAYOUT) sb.append(k).append('=').append(v).append('\n')
        sb.append("\n--- engine ---\n")
        sb.append("runtime=").append(EmpireEngine.runtimeInstalled(context)).append(" proton=").append(EmpireEngine.protonInstalled(context))
            .append(" physx=").append(EmpireEngine.physxInstalled(context)).append('\n')
        sb.append("gpuDriverMode=").append(SessionPrefs.gpuDriverMode(context)).append(" linuxDriver=").append(SessionPrefs.linuxDriver(context).ifEmpty { "runtime" })
            .append(" androidDriver=").append(SessionPrefs.androidDriver(context).ifEmpty { "auto" })
            .append(" venus=").append(SessionPrefs.venus(context)).append(" vkBridge=").append(SessionPrefs.vkBridge(context)).append('\n')
        sb.append("phantom=").append(PhantomProcessLimit.reportValue(PhantomProcessLimit.read(context))).append('\n')
        sb.append("session phase=").append(SessionState.phase).append(" running=").append(SessionState.running)
            .append(" firstFrame=").append(SessionState.firstFrameSeen).append('\n')
        extra?.let { sb.append('\n').append(it).append('\n') }
        val logs = EmpireEngine.logDir(context).listFiles()?.filter { it.isFile }?.sortedByDescending { it.lastModified() }.orEmpty()
        for (f in logs.take(6)) sb.append("\n\n--- ").append(f.name).append(" ---\n").append(tail(f))
        for (folder in SessionPaths.sessionFolders(context).takeLast(2).reversed()) {
            val files = folder.walkTopDown().filter { it.isFile && it.length() > 0 }.sortedByDescending { it.lastModified() }.take(6)
            for (f in files) sb.append("\n\n--- session/").append(folder.name).append('/').append(f.relativeTo(folder).path).append(" ---\n").append(tail(f))
        }
        sb.append("\n\n--- logcat ---\n").append(logcat())
        out.parentFile?.mkdirs()
        out.writeText(sb.toString())
        return out
    }

    private fun tail(f: File): String = runCatching {
        val len = f.length()
        if (len <= TAIL) return f.readText()
        f.inputStream().use { input ->
            input.skip(len - TAIL)
            "…\n" + input.readBytes().toString(Charsets.UTF_8)
        }
    }.getOrElse { "(не читается: ${it.message})" }

    fun logcat(): String = runCatching {
        val p = ProcessBuilder("logcat", "-d", "-t", "3000", "-v", "time").redirectErrorStream(true).start()
        val text = p.inputStream.bufferedReader().readText()
        p.waitFor()
        text
    }.getOrElse { "(logcat: ${it.message})" }
}
