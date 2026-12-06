package com.rommyapps.empiredroid

import android.app.Activity
import android.app.Application
import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.droiddeck.launcher.SessionActivity
import com.droiddeck.launcher.session.SessionPrefs
import com.droiddeck.launcher.session.SessionState

/**
 * Empire Droid's face on DroidDeck's game screen: the loading screen, the side menu, the
 * Foot/Car chip and the "no picture" watchdog. DroidDeck's drawer and loading overlay are
 * switched off through [SessionActivity.menuOverride] and [SessionActivity.hideLoadingOverlay].
 */
object EmpireSession : Application.ActivityLifecycleCallbacks {
    enum class Kind { GAME, PHYSX }

    private var installed = false
    @Volatile private var kind: Kind? = null
    private var overlay: Overlay? = null

    fun install(app: Application) {
        if (installed) return
        installed = true
        app.registerActivityLifecycleCallbacks(this)
    }

    /** Undoes [begin] when the session activity could not be started. */
    fun cancel() { if (overlay == null) end() }

    fun begin(context: Context, what: Kind) {
        kind = what
        SessionState.firstFrameSeen = false
        SessionActivity.hideLoadingOverlay = true
        SessionActivity.forceRelativeMouse = what == Kind.GAME
        com.droiddeck.launcher.session.SessionService.ignoreGuestSteamLaunch = true
        com.droiddeck.launcher.session.SessionService.stretchGame = true
        SessionState.takeRelaunch()
        com.droiddeck.launcher.input.OnScreenControls.quickToggleHidden = true
        SessionActivity.menuOverride = { a -> overlay?.takeIf { it.activity === a }?.openMenu() }
    }

    private fun end() {
        kind = null
        SessionActivity.hideLoadingOverlay = false
        SessionActivity.forceRelativeMouse = false
        com.droiddeck.launcher.session.SessionService.ignoreGuestSteamLaunch = false
        com.droiddeck.launcher.session.SessionService.stretchGame = false
        SessionActivity.menuOverride = null
        com.droiddeck.launcher.input.OnScreenControls.quickToggleHidden = false
    }

    override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {
        if (activity !is SessionActivity) return
        val k = kind ?: return
        overlay?.stop()
        overlay = Overlay(activity, k).also { o -> activity.window.decorView.post { o.start() } }
    }

    override fun onActivityDestroyed(activity: Activity) {
        val o = overlay ?: return
        if (o.activity !== activity) return
        o.stop()
        overlay = null
        if (!activity.isChangingConfigurations) end()
    }

    override fun onActivityStarted(activity: Activity) {}
    override fun onActivityResumed(activity: Activity) {}
    override fun onActivityPaused(activity: Activity) {}
    override fun onActivityStopped(activity: Activity) {}
    override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) {}

    private const val BG = 0xFF0A1216.toInt()
    private const val PANEL = 0xF20D171B.toInt()
    private const val INK = 0xFFEFE9DF.toInt()
    private const val MUTE = 0xFF9AA6A6.toInt()
    private const val NEON = 0xFFFF3B4A.toInt()
    private const val LINE = 0x2EFFFFFF
    private const val CHIP = 0x990D171B.toInt()
    private const val GOOD = 0xFF3DDC84.toInt()
    private const val FAIR = 0xFFFFC14D.toInt()
    private const val WATCHDOG_MS = 4 * 60_000L
    private const val END_GRACE_MS = 2_000L

    class Overlay(val activity: SessionActivity, private val kind: Kind) {
        private val ui = Handler(Looper.getMainLooper())
        private val root = FrameLayout(activity)
        private val loading = LinearLayout(activity)
        private val title = text(24f, INK, bold = true)
        private val step = text(15f, MUTE)
        private val bar = ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal)
        private val actions = LinearLayout(activity)
        private val chips = LinearLayout(activity)
        private val chip = text(13f, INK, bold = true)
        private val menu = LinearLayout(activity)
        private val pauseButton = text(16f, INK)
        private val controlRow = LinearLayout(activity)
        private val fpsRow = LinearLayout(activity)
        private val fpsChip = LinearLayout(activity)
        private val fpsDot = View(activity)
        private val fpsValue = text(15f, INK, bold = true)
        private val fpsDetail = text(11f, MUTE)
        private val hud = EmpirePrefs.settings(activity).optInt("hud", 0)
        @Volatile private var statsLine = ""
        private var fpsFrames = -1L
        private var fpsAt = 0L
        @Volatile private var alive = true
        private var sawRunning = false
        private var sawFrame = false
        private var startedAt = 0L
        private var watchdogShown = false
        private var endedShown = false
        private var endedAt = 0L
        private var controlsMode = SessionPrefs.OSC_AUTO

        private fun dp(v: Float) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, activity.resources.displayMetrics).toInt()

        private fun text(size: Float, color: Int, bold: Boolean = false) = TextView(activity).apply {
            setTextColor(color)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, size)
            if (bold) typeface = Typeface.DEFAULT_BOLD
        }

        private fun round(color: Int, radius: Float, stroke: Int = 0) = GradientDrawable().apply {
            setColor(color)
            cornerRadius = dp(radius).toFloat()
            if (stroke != 0) setStroke(dp(1f), stroke)
        }

        private fun button(label: String, primary: Boolean = false, onClick: () -> Unit) = text(16f, INK, primary).apply {
            this.text = label
            setPadding(dp(16f), dp(11f), dp(16f), dp(11f))
            background = round(if (primary) NEON else 0x14FFFFFF, 10f, if (primary) 0 else LINE)
            isClickable = true
            setOnClickListener { onClick() }
        }

        private fun margins(v: View, l: Int = 0, t: Int = 0, r: Int = 0, b: Int = 0, w: Int = ViewGroup.LayoutParams.MATCH_PARENT) =
            v.apply { layoutParams = LinearLayout.LayoutParams(w, ViewGroup.LayoutParams.WRAP_CONTENT).also { it.setMargins(dp(l.toFloat()), dp(t.toFloat()), dp(r.toFloat()), dp(b.toFloat())) } }

        fun start() {
            startedAt = System.currentTimeMillis()
            controlsMode = SessionPrefs.oscMode(activity).takeIf { it == SessionPrefs.OSC_NEVER } ?: SessionPrefs.OSC_AUTO
            buildLoading()
            buildChips()
            buildMenu()
            (activity.window.decorView as ViewGroup).addView(root, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            tick.run()
        }

        fun stop() {
            alive = false
            ui.removeCallbacks(tick)
            (root.parent as? ViewGroup)?.removeView(root)
        }

        private fun buildLoading() {
            loading.orientation = LinearLayout.VERTICAL
            loading.gravity = Gravity.CENTER
            loading.setBackgroundColor(BG)
            loading.isClickable = true
            loading.setPadding(dp(48f), dp(24f), dp(48f), dp(24f))
            title.text = if (kind == Kind.PHYSX) Lang.t("Устанавливаем NVIDIA PhysX", "Installing NVIDIA PhysX") else "Mafia II"
            title.gravity = Gravity.CENTER
            step.gravity = Gravity.CENTER
            step.text = Lang.t("Запуск", "Starting")
            bar.isIndeterminate = true
            bar.progressDrawable?.setTint(NEON)
            bar.indeterminateDrawable?.setTint(NEON)
            actions.orientation = LinearLayout.HORIZONTAL
            actions.gravity = Gravity.CENTER
            loading.addView(title)
            loading.addView(margins(step, t = 12))
            loading.addView(margins(bar, l = 60, t = 18, r = 60))
            loading.addView(margins(actions, t = 22))
            root.addView(loading, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        }

        private fun showActions(vararg items: Pair<String, () -> Unit>) {
            actions.removeAllViews()
            items.forEachIndexed { i, (label, action) ->
                actions.addView(button(label, primary = i == 0, onClick = action).also {
                    it.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { setMargins(dp(6f), 0, dp(6f), 0) }
                })
            }
        }

        private fun buildChips() {
            chips.orientation = LinearLayout.HORIZONTAL
            chip.setPadding(dp(14f), dp(6f), dp(14f), dp(6f))
            chip.background = round(CHIP, 16f, LINE)
            chip.isClickable = true
            chip.setOnClickListener { swapControls() }
            val menuChip = text(13f, INK, bold = true).apply {
                text = "☰"
                setPadding(dp(14f), dp(6f), dp(14f), dp(6f))
                background = round(CHIP, 16f, LINE)
                isClickable = true
                setOnClickListener { openMenu() }
            }
            buildFps()
            chips.addView(chip)
            chips.addView(menuChip, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { leftMargin = dp(8f) })
            chips.visibility = View.GONE
            root.addView(chips, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply { topMargin = dp(8f) })
            updateChip()
        }

        /** The frame counter chip: frames the game presented to DroidDeck's compositor, plus CPU and memory when detailed. */
        private fun buildFps() {
            fpsChip.orientation = LinearLayout.HORIZONTAL
            fpsChip.gravity = Gravity.CENTER_VERTICAL
            fpsChip.setPadding(dp(12f), dp(5f), dp(14f), dp(5f))
            fpsChip.background = round(CHIP, 16f, LINE)
            fpsDot.background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(GOOD) }
            fpsChip.addView(fpsDot, LinearLayout.LayoutParams(dp(8f), dp(8f)).apply { rightMargin = dp(8f) })
            fpsValue.typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            fpsValue.text = "--"
            fpsChip.addView(fpsValue)
            fpsChip.addView(text(10f, MUTE, bold = true).apply { text = "FPS"; letterSpacing = .08f },
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { leftMargin = dp(4f) })
            if (hud == 2) {
                fpsChip.addView(View(activity).apply { setBackgroundColor(LINE) }, LinearLayout.LayoutParams(dp(1f), dp(14f)).apply { leftMargin = dp(10f); rightMargin = dp(10f) })
                fpsDetail.typeface = Typeface.MONOSPACE
                fpsChip.addView(fpsDetail)
            }
            fpsChip.visibility = if (hud == 0) View.GONE else View.VISIBLE
            chips.addView(fpsChip, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { rightMargin = dp(8f) })
            if (hud != 2) return
            Thread({
                val cpu = CpuLoad()
                while (alive) {
                    val load = cpu.sample()
                    val mem = com.droiddeck.launcher.session.MemoryReadout.device()
                    statsLine = listOfNotNull(
                        load?.let { Lang.t("ЦП", "CPU") + " $it%" },
                        mem?.let { Lang.t("ОЗУ", "RAM") + " ${com.droiddeck.launcher.session.MemoryReadout.gb(it.usedKb)}/${com.droiddeck.launcher.session.MemoryReadout.gb(it.totalKb)}" },
                    ).joinToString("  ")
                    try { Thread.sleep(1000) } catch (e: InterruptedException) { break }
                }
            }, "empire-stats").apply { isDaemon = true; start() }
        }

        private fun updateFps() {
            if (hud == 0) return
            val now = System.nanoTime()
            val frames = com.droiddeck.launcher.wayland.WaylandCompositor.gameFrameCount()
            if (fpsFrames < 0 || frames < fpsFrames) { fpsFrames = frames; fpsAt = now; return }
            val elapsed = now - fpsAt
            if (elapsed < 500_000_000L) return
            val fps = ((frames - fpsFrames) * 1e9 / elapsed).toFloat()
            fpsFrames = frames; fpsAt = now
            fpsValue.text = String.format(java.util.Locale.US, "%3d", kotlin.math.round(fps).toInt())
            (fpsDot.background as? GradientDrawable)?.setColor(when { fps >= 50f -> GOOD; fps >= 28f -> FAIR; else -> NEON })
            if (hud == 2) {
                val ms = if (fps > 0.5f) String.format(java.util.Locale.US, "%.1f ms", 1000f / fps) else "-- ms"
                fpsDetail.text = listOf(ms, statsLine).filter { it.isNotEmpty() }.joinToString("  ")
            }
        }

        private fun buildMenu() {
            menu.orientation = LinearLayout.VERTICAL
            menu.setPadding(dp(18f), dp(18f), dp(18f), dp(18f))
            menu.background = round(PANEL, 0f)
            menu.isClickable = true
            val heading = text(20f, INK, bold = true).apply { text = "Empire Droid" }
            menu.addView(heading)
            menu.addView(margins(button(Lang.t("Вернуться в игру", "Back to game"), primary = true) { closeMenu() }, t = 14))
            menu.addView(margins(button(Lang.t("Клавиатура", "Keyboard")) { closeMenu(); activity.overlayKeyboard() }, t = 8))
            pauseButton.apply {
                setPadding(dp(16f), dp(11f), dp(16f), dp(11f))
                background = round(0x14FFFFFF, 10f, LINE)
                isClickable = true
                setOnClickListener { activity.overlayPause(); closeMenu() }
            }
            menu.addView(margins(pauseButton, t = 8))
            menu.addView(margins(text(13f, MUTE).apply { text = Lang.t("Управление", "Controls") }, t = 16))
            controlRow.orientation = LinearLayout.HORIZONTAL
            menu.addView(margins(controlRow, t = 6))
            menu.addView(margins(text(13f, MUTE).apply { text = Lang.t("Лимит кадров", "Frame limit") }, t = 16))
            fpsRow.orientation = LinearLayout.HORIZONTAL
            menu.addView(margins(fpsRow, t = 6))
            menu.addView(margins(button(Lang.t("Сохранить отчёт", "Save report")) { saveReport() }, t = 16))
            menu.addView(margins(button(Lang.t("Выйти из игры", "Quit game")) { activity.overlayExit() }, t = 8))
            val scroll = ScrollView(activity).apply { addView(menu); visibility = View.GONE; isClickable = true }
            root.addView(scroll, FrameLayout.LayoutParams(dp(320f), ViewGroup.LayoutParams.MATCH_PARENT, Gravity.END))
            menuView = scroll
        }

        private var menuView: View? = null

        private fun segment(row: LinearLayout, items: List<Pair<String, Boolean>>, pick: (Int) -> Unit) {
            row.removeAllViews()
            items.forEachIndexed { i, (label, on) ->
                row.addView(text(14f, INK, on).apply {
                    text = label
                    gravity = Gravity.CENTER
                    setPadding(dp(4f), dp(9f), dp(4f), dp(9f))
                    background = round(if (on) NEON else 0x14FFFFFF, 8f, if (on) 0 else LINE)
                    isClickable = true
                    setOnClickListener { pick(i); refreshMenu() }
                }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { if (i > 0) leftMargin = dp(5f) })
            }
        }

        private fun refreshMenu() {
            pauseButton.text = if (SessionState.suspended) Lang.t("Продолжить", "Resume") else Lang.t("Пауза", "Pause")
            val active = EmpireControls.active(activity)
            val hidden = controlsMode == SessionPrefs.OSC_NEVER
            segment(controlRow, listOf(Lang.t("Пешком", "On foot") to (!hidden && active != EmpireControls.CAR), Lang.t("За рулём", "Driving") to (!hidden && active == EmpireControls.CAR), Lang.t("Скрыть", "Hide") to hidden)) { i ->
                when (i) {
                    0 -> setControls(EmpireControls.FOOT)
                    1 -> setControls(EmpireControls.CAR)
                    else -> { controlsMode = SessionPrefs.OSC_NEVER; activity.overlayControls(controlsMode); updateChip() }
                }
            }
            val current = EmpirePrefs.settings(activity).optInt("fps", 2)
            segment(fpsRow, EmpireEngine.FPS.mapIndexed { i, fps -> (if (fps == 0) "∞" else fps.toString()) to (i == current) }) { i ->
                val fps = EmpireEngine.FPS[i]
                activity.overlayFpsLimit(fps)
                val s = EmpirePrefs.settings(activity)
                s.put("fps", i)
                EmpirePrefs.saveSettings(activity, s)
            }
        }

        fun openMenu() {
            if (kind != Kind.GAME) return
            refreshMenu()
            menuView?.visibility = View.VISIBLE
        }

        private fun closeMenu() { menuView?.visibility = View.GONE }

        private fun setControls(id: String) {
            controlsMode = SessionPrefs.OSC_AUTO
            EmpireControls.select(activity, id)
            activity.overlayControls(controlsMode)
            updateChip()
        }

        private fun swapControls() =
            setControls(if (EmpireControls.active(activity) == EmpireControls.CAR) EmpireControls.FOOT else EmpireControls.CAR)

        private fun updateChip() {
            chip.text = if (EmpireControls.active(activity) == EmpireControls.CAR) Lang.t("За рулём", "Driving") + "  ⇄" else Lang.t("Пешком", "On foot") + "  ⇄"
            chip.visibility = if (controlsMode == SessionPrefs.OSC_NEVER) View.GONE else View.VISIBLE
        }

        private fun saveReport() {
            Thread({
                val path = runCatching { EmpireReport.write(activity).name }.getOrNull()
                ui.post {
                    Toast.makeText(activity, if (path != null) Lang.t("Отчёт сохранён: Загрузки/$path", "Report saved: Downloads/$path") else Lang.t("Не удалось сохранить отчёт", "Could not save the report"), Toast.LENGTH_LONG).show()
                }
            }, "empire-report").start()
        }

        private val tick = object : Runnable {
            override fun run() {
                try { update() } catch (e: Exception) { Log.w("EmpireSession", "overlay", e) }
                ui.postDelayed(this, 250)
            }
        }

        private fun update() {
            if (SessionState.running) sawRunning = true
            if (sawRunning && SessionState.firstFrameSeen && !sawFrame) {
                sawFrame = true
                if (kind == Kind.GAME) {
                    EmpirePrefs.of(activity).edit().putBoolean(EmpirePrefs.LAUNCH_OK, true).apply()
                    activity.overlayFpsLimit(EmpireEngine.FPS[EmpirePrefs.settings(activity).optInt("fps", 2).coerceIn(0, EmpireEngine.FPS.size - 1)])
                }
            }
            val snap = activity.overlayLoading()
            if (snap?.ended == true || sawFrame && !SessionState.running) {
                if (endedAt == 0L) endedAt = System.currentTimeMillis()
                // DroidDeck closes the session screen itself after a clean exit; redrawing while its surfaces are torn down crashes some vendor drivers.
                if (activity.isFinishing || System.currentTimeMillis() - endedAt < END_GRACE_MS) return
                if (!endedShown) {
                    endedShown = true
                    if (kind == Kind.PHYSX && EmpireEngine.physxInstalled(activity)) { activity.overlayExit(); return }
                    loading.visibility = View.VISIBLE
                    chips.visibility = View.GONE
                    closeMenu()
                    bar.visibility = View.GONE
                    title.text = if (kind == Kind.PHYSX) Lang.t("Установка PhysX завершилась с ошибкой", "PhysX installation failed") else Lang.t("Игра закрылась", "The game closed")
                    step.text = listOfNotNull(snap?.step?.takeIf { it.isNotBlank() },
                        if (sawFrame) null else Lang.t("Картинка так и не появилась. При следующем запуске лаунчер попробует другой режим.", "No picture appeared. The launcher will try another mode next time.")).joinToString("\n\n")
                    showActions(Lang.t("Выйти", "Exit") to { activity.overlayExit() }, Lang.t("Сохранить отчёт", "Save report") to { saveReport() })
                }
                return
            }
            val showGame = kind == Kind.GAME && sawFrame
            loading.visibility = if (showGame) View.GONE else View.VISIBLE
            chips.visibility = if (showGame) View.VISIBLE else View.GONE
            if (showGame) { updateFps(); return }
            if (snap != null) {
                if (!watchdogShown) step.text = snap.step
                if (snap.percent in 0..100) { bar.isIndeterminate = false; bar.progress = snap.percent } else bar.isIndeterminate = true
            }
            if (kind == Kind.GAME && !watchdogShown && System.currentTimeMillis() - startedAt > WATCHDOG_MS) {
                watchdogShown = true
                step.text = Lang.t("Игра долго не выводит картинку. Можно подождать ещё или выйти — тогда при следующем запуске лаунчер попробует другой драйвер или режим процессора.", "The game is taking long to show a picture. Wait a bit more, or exit and the launcher will try another driver or CPU mode next time.")
                showActions(Lang.t("Выйти", "Exit") to { activity.overlayExit() }, Lang.t("Ждать", "Wait") to { actions.removeAllViews() }, Lang.t("Сохранить отчёт", "Save report") to { saveReport() })
            } else if (!watchdogShown && actions.childCount == 0) {
                showActions(Lang.t("Отмена", "Cancel") to { activity.overlayExit() })
            }
        }
    }
}

/** Share of all cores used by this app's processes, the game and its Linux environment included. */
private class CpuLoad {
    private val tick = runCatching { android.system.Os.sysconf(android.system.OsConstants._SC_CLK_TCK) }.getOrDefault(100L).coerceAtLeast(1L)
    private val cores = Runtime.getRuntime().availableProcessors().coerceAtLeast(1)
    private val last = HashMap<Int, Long>()
    private var lastAt = 0L

    fun sample(): Int? {
        val now = System.nanoTime()
        var used = 0L
        val seen = HashMap<Int, Long>()
        for (dir in java.io.File("/proc").listFiles().orEmpty()) {
            val pid = dir.name.toIntOrNull() ?: continue
            val stat = runCatching { java.io.File(dir, "stat").readText() }.getOrNull() ?: continue
            val f = stat.substringAfterLast(')').trim().split(' ')
            val jiffies = (f.getOrNull(11)?.toLongOrNull() ?: continue) + (f.getOrNull(12)?.toLongOrNull() ?: 0L)
            seen[pid] = jiffies
            last[pid]?.let { used += (jiffies - it).coerceAtLeast(0L) }
        }
        val elapsed = now - lastAt
        val first = lastAt == 0L
        last.clear(); last.putAll(seen); lastAt = now
        if (first || elapsed <= 0) return null
        return (used * 1e9 * 100 / (elapsed.toDouble() * tick * cores)).toInt().coerceIn(0, 100)
    }
}
