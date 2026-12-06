package com.rommyapps.empiredroid

import android.content.Context
import android.content.Intent
import android.os.Environment
import android.os.StatFs
import android.util.Log
import com.droiddeck.launcher.SessionActivity
import com.droiddeck.launcher.core.GameEnvironment
import com.droiddeck.launcher.core.GameResolution
import com.droiddeck.launcher.frontend.AddedGames
import com.droiddeck.launcher.runtime.LinuxRuntime
import com.droiddeck.launcher.runtime.LinuxRuntimeInstaller
import com.droiddeck.launcher.runtime.RuntimeInstallService
import com.droiddeck.launcher.session.GameEnvironmentStore
import com.droiddeck.launcher.session.NoSteamLaunch
import com.droiddeck.launcher.session.ProtonExtras
import com.droiddeck.launcher.session.SessionPrefs
import com.droiddeck.launcher.session.SessionService
import org.json.JSONObject
import java.io.File
import java.util.Locale

object EmpireEngine {
    private const val TAG = "EmpireEngine"

    /** Fallback prefix and settings scope when the exe cannot be registered; in the shortcut range, so no Steam app id is set. */
    const val APP_ID = 2971203111L
    val SCOPE: String = APP_ID.toString()

    val FPS = intArrayOf(30, 45, 60, 80, 90, 0)
    val RES_HEIGHT = intArrayOf(540, 720, 900, 1080)
    private val CPU_PRESETS = arrayOf("COMPATIBILITY", "INTERMEDIATE", "EXTREME_TSO")
    const val LOG_GUEST = "/root/.cache/empire-droid"
    private const val NEED_MB = 4500L

    private val ownProton get() = ProtonExtras.tools.first { it.id == ProtonExtras.OWN }

    fun runtimeInstalled(context: Context) = LinuxRuntime.isInstalled(context)
    fun protonInstalled(context: Context) = ProtonExtras.installedAll(context, ownProton).isNotEmpty()
    fun ready(context: Context) = runtimeInstalled(context) && protonInstalled(context)

    fun logDir(context: Context) = File(LinuxRuntime.rootDir(context), LOG_GUEST.removePrefix("/"))

    fun prefixDir(context: Context, scope: String = currentScope(context)) =
        File(LinuxRuntime.rootDir(context), "root/.local/share/Steam/steamapps/compatdata/$scope/pfx")

    /** Scope of the last launch target: the prefix and settings id of the game's added-game entry. */
    fun currentScope(context: Context): String = EmpirePrefs.of(context).getString(EmpirePrefs.SCOPE, null) ?: SCOPE

    class Target(val scope: String, val added: AddedGames.Game? = null)

    /**
     * Registers mafia2.exe the way DroidDeck registers a game added from its exe. Its id is in the shortcut
     * range, so droiddeck-proton-run starts it in its own prefix with no Steam client or Steam app id. Runs on a worker thread.
     */
    fun target(context: Context, exe: File): Target {
        val app = context.applicationContext
        ensureSteamAppId(exe.parentFile)
        val game = when (val r = AddedGames.addExe(app, exe)) {
            is AddedGames.AddResult.Added -> r.game
            is AddedGames.AddResult.Existing -> r.game
            is AddedGames.AddResult.Switched -> r.game
            else -> null
        }
        if (game == null) Log.w(TAG, "addExe failed for ${exe.path}")
        val target = game?.let { Target((it.appId and 0xFFFFFFFFL).toString(), it) } ?: Target(SCOPE)
        EmpirePrefs.of(app).edit().putString(EmpirePrefs.SCOPE, target.scope).apply()
        return target
    }

    /** Runs on a worker thread. Returns null when the runtime and Proton are in place, else a message for the player. */
    fun installBase(context: Context, progress: (String, Int) -> Unit): String? {
        val app = context.applicationContext
        if (!runtimeInstalled(app)) {
            val free = StatFs(app.filesDir.path).availableBytes shr 20
            if (free < NEED_MB) return Lang.t("Мало памяти: свободно $free МБ, нужно около $NEED_MB МБ. Освободите место и нажмите «Повторить».", "Not enough storage: $free MB free, about $NEED_MB MB needed. Free some space and tap Retry.")
            progress(Lang.t("Проверяем последнюю версию среды", "Checking for the latest environment"), -1)
            val release = LinuxRuntimeInstaller.fetchRelease()
                ?: return Lang.t("Не удалось связаться с сервером компонентов (${LinuxRuntimeInstaller.catalogError() ?: "нет сети"}). Проверьте интернет и нажмите «Повторить».", "Could not reach the component server (${LinuxRuntimeInstaller.catalogError() ?: "no network"}). Check your connection and tap Retry.")
            RuntimeInstallService.start(app, release)
            val ok = LinuxRuntimeInstaller.install(app, release) { stage, pct -> progress(stage, pct) }
            if (!ok || !runtimeInstalled(app)) {
                return Lang.t("Не удалось установить среду запуска: ${LinuxRuntimeInstaller.installError() ?: "неизвестная ошибка"}. Нажмите «Повторить».", "Could not install the game environment: ${LinuxRuntimeInstaller.installError() ?: "unknown error"}. Tap Retry.")
            }
        }
        if (!protonInstalled(app)) {
            progress(Lang.t("Загрузка Proton", "Downloading Proton"), -1)
            val error = ProtonExtras.install(app, ownProton) { stage, pct -> progress(stage, pct) }
            if (error != null || !protonInstalled(app)) return Lang.t("Не удалось установить Proton: ${error ?: "нет файлов"}. Нажмите «Повторить».", "Could not install Proton: ${error ?: "no files"}. Tap Retry.")
        }
        runCatching { SessionPrefs.setLogsEnabled(app, true) }
        logDir(app).mkdirs()
        return null
    }

    /** Writes the player's settings into DroidDeck's per-game environment for the target's scope. */
    fun applySettings(context: Context, target: Target, s: JSONObject, outputW: Int, outputH: Int) {
        val scope = target.scope
        var config = GameEnvironmentStore.read(context)
        config = GameEnvironment.withGameNoSteam(config, scope, true)
        val cpu = s.optInt("cpu", 0).coerceIn(0, CPU_PRESETS.size - 1)
        config = GameEnvironment.withGameFexPreset(config, scope, CPU_PRESETS[cpu])
        val h = RES_HEIGHT[s.optInt("res", 1).coerceIn(0, RES_HEIGHT.size - 1)]
        val long = maxOf(outputW, outputH)
        val short = minOf(outputW, outputH).coerceAtLeast(1)
        val w = ((h.toLong() * long / short).toInt() and 1.inv()).coerceAtLeast(h)
        config = GameEnvironment.withGameResolution(config, scope, GameResolution.Fixed(w, h))
        val vsync = s.optInt("vsync", 0) == 1
        val g = gcd(w, h)
        // Mafia II keeps the resolution it saved, often 16:9; offering it only modes of the screen's shape makes it fill the screen.
        val dxvk = "d3d9.presentInterval = ${if (vsync) 1 else 0}; d3d9.forceAspectRatio = \"${w / g}:${h / g}\""
        val hud = when (s.optInt("hud", 0)) { 1 -> "fps"; 2 -> "fps,frametimes,gpuload"; else -> null }
        val values = mapOf(
            "DXVK_CONFIG" to dxvk,
            "DXVK_HUD" to hud,
            "DXVK_LOG_PATH" to LOG_GUEST,
            "DXVK_LOG_LEVEL" to "warn",
            "PROTON_LOG" to "1",
            "PROTON_LOG_DIR" to LOG_GUEST,
            // Every traced line is written to storage from the game's own threads, which stutters; these few cover the report.
            "WINEDEBUG" to "+loaddll,+debugstr,err+all,fixme-all",
            "PROTON_USE_WINED3D" to null,
            "WINE_LARGE_ADDRESS_AWARE" to "1",
        )
        for ((k, v) in values) config = GameEnvironment.withScopeValue(config, scope, k, v)
        GameEnvironmentStore.save(context, config)
        logDir(context).mkdirs()
    }

    private tailrec fun gcd(a: Int, b: Int): Int = if (b == 0) a.coerceAtLeast(1) else gcd(b, a % b)

    fun gameRoot(game: JSONObject?): File? = game?.optString("root")?.takeIf { it.isNotEmpty() }?.let(::File)

    fun exeOf(root: File): File? {
        val pc = GameLocator.findChild(root, "pc") ?: return null
        return GameLocator.findChild(pc, GameLocator.EXE)
    }

    /** Without steam_appid.txt next to steam_api.dll, SteamAPI_RestartAppIfNecessary asks for Steam and the game quits. */
    private fun ensureSteamAppId(pc: File?) {
        pc ?: return
        if (GameLocator.findChild(pc, "steam_api.dll") == null || GameLocator.findChild(pc, "steam_appid.txt") != null) return
        runCatching { File(pc, "steam_appid.txt").writeText("50130") }
    }

    fun physxInstalled(context: Context, scope: String = currentScope(context)): Boolean {
        val driveC = File(prefixDir(context, scope), "drive_c")
        for (pf in listOf("Program Files (x86)", "Program Files")) {
            val versions = File(driveC, "$pf/NVIDIA Corporation/PhysX/Engine").listFiles() ?: continue
            if (versions.any { it.name.startsWith("v2.8") && File(it, "PhysXCore.dll").isFile }) return true
        }
        return false
    }

    /** The player's own NVIDIA PhysX System Software installer, from the game folder or Downloads. */
    fun findPhysxInstaller(root: File?): File? {
        val places = listOfNotNull(root, root?.let { GameLocator.findChild(it, "pc") },
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS))
        return places.flatMap { dir ->
            dir.listFiles()?.filter { f ->
                val n = f.name.lowercase(Locale.ROOT)
                f.isFile && n.contains("physx") && (n.endsWith(".exe") || n.endsWith(".msi")) && f.length() > 1_000_000
            }.orEmpty()
        }.maxByOrNull { it.lastModified() }
    }

    fun guestPath(context: Context, file: File): String? = AddedGames.guestPath(context, file)

    private fun sessionIntent(context: Context, scope: String, args: List<String>): Intent {
        val command = NoSteamLaunch.Command(NoSteamLaunch.PROTON_RUN, args, "Mafia II")
        NoSteamLaunch.remember(command)
        return Intent(context, SessionActivity::class.java)
            .putExtra(SessionActivity.EXTRA_RETURN_HOME, false)
            .putExtra(SessionService.EXTRA_MODE, SessionService.MODE_RUN)
            .putExtra(SessionService.EXTRA_PROGRAM, command.program)
            .putExtra(SessionService.EXTRA_PROGRAM_ARGS, command.args.toTypedArray())
            .putExtra(SessionService.EXTRA_GAME_ID, scope)
    }

    fun gameIntent(context: Context, target: Target, exe: File): Intent? {
        target.added?.let { return sessionIntent(context, target.scope, NoSteamLaunch.addedCommand(it).args) }
        val guestExe = guestPath(context, exe) ?: return null
        val guestDir = guestExe.substringBeforeLast('/')
        return sessionIntent(context, target.scope, listOf("--app", target.scope, "--dir", guestDir, "--", guestExe))
    }

    fun physxIntent(context: Context, scope: String, installer: File): Intent? {
        val guest = guestPath(context, installer) ?: return null
        val silent = if (installer.name.lowercase(Locale.ROOT).endsWith(".msi")) listOf("/qn") else listOf("-s")
        return sessionIntent(context, scope, listOf("--app", scope, "--dir", guest.substringBeforeLast('/'), "--", guest) + silent)
    }

    private val MISSING_DLL = Regex("""Library (\S+\.dll) \(which is needed by [^)]*mafia2\.exe"?\) not found""", RegexOption.IGNORE_CASE)

    /** Why the game quit on its own, read from the newest Proton log written after [since]; null when nothing is recognised. */
    fun exitReason(context: Context, since: Long): String? {
        val log = logDir(context).listFiles()?.filter { it.isFile && it.name.endsWith(".log") && it.lastModified() >= since }
            ?.maxByOrNull { it.lastModified() } ?: return null
        val text = runCatching {
            java.io.RandomAccessFile(log, "r").use { f ->
                val n = minOf(f.length(), 4L shl 20)
                f.seek(f.length() - n)
                ByteArray(n.toInt()).also { f.readFully(it) }.toString(Charsets.UTF_8)
            }
        }.getOrNull() ?: return null
        MISSING_DLL.find(text)?.let { m ->
            val dll = m.groupValues[1]
            return Lang.t("Игра не смогла стартовать: в папке pc нет файла $dll, без которого mafia2.exe не запускается. Верните его из своей копии игры.",
                "The game could not start: $dll is missing from the pc folder, and mafia2.exe cannot run without it. Restore it from your copy of the game.")
        }
        if (text.contains("SteamAPI_Init() failed")) return Lang.t(
            "Игра закрылась сама: её проверка Steam не нашла клиент Steam. Сборки со своим эмулятором Steam могут так не запускаться.",
            "The game closed itself: its Steam check found no Steam client. Builds with their own Steam emulator may not start this way.")
        return null
    }

    fun log(msg: String) = Log.i(TAG, msg)
}

object EmpireFallback {
    /**
     * After a launch that never showed a frame, steps back one risky choice: the GPU driver first
     * (DroidDeck's Auto pick, then the next route for the chip), then the CPU mode.
     * Returns the note for the player, or null when nothing is left to change.
     */
    fun stepBack(context: Context, hw: HardwareProfile): String? {
        val s = EmpirePrefs.settings(context)
        val drivers = hw.driverChoices()
        val driver = s.optInt("driver", 0)
        val cpu = s.optInt("cpu", 0)
        val note = when {
            driver + 1 < drivers.size -> {
                s.put("driver", driver + 1)
                Lang.t("Драйвер видеочипа переключён на «${drivers[driver + 1]}». Вернуть прежний можно в настройках.", "Graphics driver switched to ${drivers[driver + 1]}. You can switch back in Settings.")
            }
            cpu > 0 -> {
                s.put("cpu", cpu - 1)
                if (cpu == 2) Lang.t("Режим процессора переключён на «Баланс» — он стабильнее.", "CPU mode switched to Balanced, which is more stable.")
                else Lang.t("Режим процессора переключён на «Надёжный» — он медленнее, но запускается почти везде.", "CPU mode switched to Safe: slower, but it starts almost everywhere.")
            }
            else -> return null
        }
        EmpirePrefs.saveSettings(context, s)
        return note
    }
}
