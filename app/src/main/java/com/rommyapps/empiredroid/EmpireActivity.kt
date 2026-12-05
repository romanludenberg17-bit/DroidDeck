package com.rommyapps.empiredroid

import android.annotation.SuppressLint
import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Color
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.DocumentsContract
import android.provider.Settings
import android.util.Log
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import com.droiddeck.launcher.core.PhantomProcessLimit
import com.droiddeck.launcher.core.WirelessAdbFix
import com.droiddeck.launcher.core.WirelessAdbPairingService
import com.droiddeck.launcher.session.SessionState
import org.json.JSONObject
import java.io.File
import java.util.concurrent.Executors

/** The launcher's only screen: a WebView with the launcher page and a bridge to DroidDeck's engine. */
class EmpireActivity : Activity() {
    private lateinit var web: WebView
    private val ui = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor()
    @Volatile private var hw: HardwareProfile? = null
    @Volatile private var busy = false
    private val prefs get() = EmpirePrefs.of(this)

    @SuppressLint("SetJavaScriptEnabled", "AddJavascriptInterface")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Lang.load(this)
        EmpireSession.install(application)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        if (Build.VERSION.SDK_INT >= 28)
            window.attributes.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        web = WebView(this)
        web.setBackgroundColor(Color.parseColor("#0a1216"))
        setContentView(web)
        hideSystemBars()
        with(web.settings) {
            javaScriptEnabled = true
            domStorageEnabled = true
            allowFileAccess = false
            mediaPlaybackRequiresUserGesture = true
            textZoom = 100
        }
        web.webChromeClient = WebChromeClient()
        web.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val url = request.url.toString()
                if (url.startsWith("file:///android_asset/")) return false
                openExternal(url)
                return true
            }
        }
        web.addJavascriptInterface(Bridge(), "Native")
        web.loadUrl("file:///android_asset/empire/index.html")
        bg { hw = HardwareProfile(this) }
    }

    private fun bg(onError: ((Exception) -> Unit)? = null, block: () -> Unit) = worker.execute {
        try { block() } catch (e: Exception) {
            Log.e(TAG, "worker", e)
            onError?.invoke(e)
        }
    }

    override fun onDestroy() {
        ui.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    override fun onResume() {
        super.onResume()
        hideSystemBars()
        afterSessionWhenStopped(0)
    }

    private fun afterSessionWhenStopped(attempt: Int) {
        if (SessionState.running && attempt < 20) { ui.postDelayed({ afterSessionWhenStopped(attempt + 1) }, 750); return }
        bg {
            afterSession()
            emit("resume", stateJson())
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        web.evaluateJavascript("window.onNativeBack&&window.onNativeBack()") { v ->
            @Suppress("DEPRECATION")
            if (v != "true") super.onBackPressed()
        }
    }

    private fun hideSystemBars() {
        if (Build.VERSION.SDK_INT >= 30) {
            window.insetsController?.let {
                it.hide(WindowInsets.Type.systemBars())
                it.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            }
        } else {
            @Suppress("DEPRECATION")
            window.decorView.systemUiVisibility = (android.view.View.SYSTEM_UI_FLAG_FULLSCREEN or android.view.View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                or android.view.View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or android.view.View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                or android.view.View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION)
        }
    }

    private fun emit(name: String, data: Any?) {
        val payload = data?.toString() ?: "null"
        val js = "window.onNative&&window.onNative(" + JSONObject.quote(name) + "," + payload + ")"
        ui.post { if (!isDestroyed) runCatching { web.evaluateJavascript(js, null) } }
    }

    private fun emitText(name: String, text: String) = emit(name, JSONObject.quote(text))

    private fun openExternal(url: String) {
        runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
    }

    private fun hardware(): HardwareProfile = hw ?: HardwareProfile(this).also { hw = it }

    private fun filesAccess(): Boolean =
        if (Build.VERSION.SDK_INT >= 30) Environment.isExternalStorageManager()
        else checkSelfPermission(android.Manifest.permission.READ_EXTERNAL_STORAGE) == android.content.pm.PackageManager.PERMISSION_GRANTED

    private fun stateJson(): JSONObject {
        val o = JSONObject()
        try {
            o.put("device", hardware().toJson())
            o.put("lang", EmpirePrefs.of(this).getString(EmpirePrefs.LANG, null) ?: JSONObject.NULL)
            o.put("files", filesAccess())
            o.put("engine", EmpireEngine.ready(this))
            o.put("game", prefs.getString(EmpirePrefs.GAME, null)?.let(::JSONObject) ?: JSONObject.NULL)
            o.put("settings", prefs.getString(EmpirePrefs.SETTINGS, null)?.let(::JSONObject) ?: JSONObject.NULL)
            o.put("layout", prefs.getString(EmpirePrefs.LAYOUT, null)?.let(::JSONObject) ?: JSONObject.NULL)
            o.put("lastPlay", prefs.getLong(EmpirePrefs.LAST_PLAY, 0))
            o.put("batteryOpt", getSystemService(PowerManager::class.java)?.isIgnoringBatteryOptimizations(packageName) == false)
            val status = PhantomProcessLimit.read(this)
            o.put("phantom", JSONObject()
                .put("blocks", PhantomProcessLimit.blocksSteam(status))
                .put("title", PhantomProcessLimit.title(this, status))
                .put("text", PhantomProcessLimit.gateInstructions(this, status))
                .put("toggle", PhantomProcessLimit.hasDeveloperToggle())
                .put("adb", PhantomProcessLimit.adbCommand()))
            registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))?.let { b ->
                val lvl = b.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
                val sc = b.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
                o.put("battery", if (lvl >= 0) Math.round(lvl * 100f / sc) else -1)
                o.put("temp", Math.round(b.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) / 10f))
                o.put("charging", b.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0)
            }
            o.put("version", packageManager.getPackageInfo(packageName, 0).versionName)
        } catch (e: Exception) {
            Log.w(TAG, "state", e)
        }
        return o
    }

    /** Runs on the worker when the launcher comes back: chains PhysX into the game, or steps back after a failed start. */
    private fun gameJson(): JSONObject? = prefs.getString(EmpirePrefs.GAME, null)?.let { runCatching { JSONObject(it) }.getOrNull() }

    private fun afterSession() {
        if (SessionState.running) return
        if (prefs.getBoolean(EmpirePrefs.PENDING_PHYSX, false)) {
            prefs.edit().putBoolean(EmpirePrefs.PENDING_PHYSX, false).apply()
            if (EmpireEngine.physxInstalled(this)) ui.post { play() }
            else emitText("gameError", Lang.t("PhysX не установился из файла ${EmpireEngine.findPhysxInstaller(gameRoot())?.name ?: "установщика"}. " +
                "Нужен установщик «NVIDIA PhysX System Software» версии 9.x. Сохраните отчёт, если не получается.",
                "PhysX did not install from ${EmpireEngine.findPhysxInstaller(gameRoot())?.name ?: "the installer"}. " +
                "You need the NVIDIA PhysX System Software 9.x installer. Save a report if it keeps failing."))
            return
        }
        if (prefs.getBoolean(EmpirePrefs.LAUNCH_STARTED, false)) {
            val ok = prefs.getBoolean(EmpirePrefs.LAUNCH_OK, false)
            prefs.edit().putBoolean(EmpirePrefs.LAUNCH_STARTED, false).apply()
            if (!ok) {
                val note = EmpireFallback.stepBack(this, hardware())
                val steamHint = if (gameJson()?.optBoolean("steam") == true && EmpirePrefs.settings(this).optInt("steam", 0) == 0)
                    Lang.t(" Если у вас версия из Steam, включите «Запуск через Steam» в настройках, раздел «Совместимость».",
                        " If you have the Steam version, turn on Launch through Steam in Settings, Compatibility.") else ""
                emitText("gameError", Lang.t("Игра не вывела картинку. ", "The game showed no picture. ") + (note ?: Lang.t(
                    "Все запасные режимы уже испробованы — сохраните отчёт и пришлите его нам.",
                    "Every fallback mode has been tried. Save a report and send it to us.")) + steamHint)
            }
        }
    }

    private fun gameRoot(): File? = EmpireEngine.gameRoot(gameJson())

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQ_TREE) return
        val uri = data?.data
        if (resultCode != RESULT_OK || uri == null) { emit("game", null); return }
        val dir = treeToFile(uri)
        if (dir == null) {
            emitText("gameError", Lang.t("Эту папку нельзя открыть напрямую. Положите игру во внутреннюю память и выберите её снова.",
                "This folder cannot be opened directly. Put the game in internal storage and pick it again."))
            return
        }
        verifyAsync(dir)
    }

    private fun treeToFile(tree: Uri): File? = runCatching {
        val id = DocumentsContract.getTreeDocumentId(tree)
        val colon = id.indexOf(':')
        if (colon < 0) return null
        val vol = id.substring(0, colon)
        val rel = id.substring(colon + 1)
        val base = if (vol.equals("primary", true)) Environment.getExternalStorageDirectory().absolutePath else "/storage/$vol"
        if (rel.isEmpty()) File(base) else File(base, rel)
    }.getOrNull()

    private fun verifyAsync(dir: File) {
        bg({ emit("game", "{\"ok\":false,\"notFound\":true}") }) {
            emit("verifying", null)
            val res = GameLocator.verify(dir, true)
            if (res.optBoolean("ok") || res.has("root")) prefs.edit().putString(EmpirePrefs.GAME, res.toString()).apply()
            emit("game", res)
        }
    }

    private fun screenAspect(): Float {
        val m = resources.displayMetrics
        return maxOf(m.widthPixels, m.heightPixels).toFloat() / minOf(m.widthPixels, m.heightPixels).coerceAtLeast(1)
    }

    private fun screenSize(): Pair<Int, Int> {
        val m = if (Build.VERSION.SDK_INT >= 30) windowManager.maximumWindowMetrics.bounds.let { it.width() to it.height() }
        else resources.displayMetrics.let { it.widthPixels to it.heightPixels }
        return m
    }

    private fun installEngine() {
        if (busy) return
        busy = true
        val failed: (Exception) -> Unit = { e ->
            busy = false
            emitText("installError", e.message ?: Lang.t("Ошибка установки", "Installation failed"))
        }
        bg(failed) {
            var last = 0
            val error = runCatching {
                EmpireEngine.installBase(this) { stage, pct ->
                    if (pct >= 0) last = (pct * 9 / 10).coerceIn(0, 90)
                    emit("install", JSONObject().put("p", last).put("s", stage))
                }
            }.getOrElse { it.message ?: Lang.t("Ошибка установки", "Installation failed") }
            if (error != null) {
                busy = false
                emitText("installError", error)
                return@bg
            }
            emit("install", JSONObject().put("p", 92).put("s", Lang.t("Подбираем драйвер видеочипа", "Choosing the graphics driver")))
            ui.post {
                val finishInstall: (String) -> Unit = { status ->
                    prefs.edit().putString(EmpirePrefs.DRIVER_APPLIED, EmpirePrefs.settings(this).optInt("driver", 0).toString()).apply()
                    bg(failed) {
                        runCatching { EmpireControls.prepare(this, prefs.getString(EmpirePrefs.LAYOUT, null), screenAspect()) }
                            .onFailure { Log.w(TAG, "controls", it) }
                        busy = false
                        emit("install", JSONObject().put("p", 100).put("s", status.ifEmpty { Lang.t("Готово", "Done") }))
                        emit("installed", stateJson())
                    }
                }
                try {
                    EmpireDrivers.apply(this, hardware(), EmpirePrefs.settings(this).optInt("driver", 0),
                        { emit("install", JSONObject().put("p", 95).put("s", it)) }, finishInstall)
                } catch (e: Exception) {
                    Log.w(TAG, "drivers", e)
                    finishInstall("")
                }
            }
        }
    }

    private fun play() {
        if (busy) return
        val gameJson = prefs.getString(EmpirePrefs.GAME, null)
        if (gameJson == null || !EmpireEngine.ready(this)) { emit("needSetup", null); return }
        if (PhantomProcessLimit.blocksSteam(PhantomProcessLimit.read(this))) { emit("needSetup", null); return }
        busy = true
        emit("preparing", null)
        val settings = EmpirePrefs.settings(this)
        val go: (String) -> Unit = { _ ->
            worker.execute {
                try {
                    launch(JSONObject(gameJson), settings)
                } catch (e: Exception) {
                    Log.e(TAG, "play", e)
                    emitText("gameError", Lang.t("Ошибка запуска: ", "Launch error: ") + (e.message ?: e.javaClass.simpleName))
                } finally {
                    busy = false
                }
            }
        }
        try {
            EmpireDrivers.apply(this, hardware(), settings.optInt("driver", 0), { emitText("progress", it) }, go)
        } catch (e: Exception) {
            Log.w(TAG, "drivers", e)
            go("")
        }
    }

    private fun startSession(intent: Intent, flag: String) = ui.post {
        try {
            startActivity(intent)
            overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out)
        } catch (e: Exception) {
            Log.e(TAG, "start session", e)
            EmpireSession.cancel()
            prefs.edit().putBoolean(flag, false).apply()
            emitText("gameError", Lang.t("Не удалось открыть игру: ", "Could not open the game: ") + (e.message ?: e.javaClass.simpleName))
        }
    }

    private fun launch(game: JSONObject, settings: JSONObject) {
        val root = File(game.getString("root"))
        val exe = EmpireEngine.exeOf(root)
        if (exe == null || !exe.isFile) {
            emitText("gameError", Lang.t("Папка с игрой больше не найдена. Выберите её заново.", "The game folder is gone. Pick it again."))
            return
        }
        val target = EmpireEngine.target(this, exe, settings.optInt("steam", 0) == 1)
        if (target == null) {
            emitText("gameError", Lang.t("Папка с игрой лежит там, куда среда запуска не дотягивается. Перенесите игру во внутреннюю память.", "The game folder is somewhere the game environment cannot reach. Move the game to internal storage."))
            return
        }
        val (w, h) = screenSize()
        EmpireEngine.applySettings(this, target, settings, w, h)
        EmpireControls.prepare(this, prefs.getString(EmpirePrefs.LAYOUT, null), screenAspect())
        if (!EmpireEngine.physxInstalled(this, target.scope)) {
            val installer = EmpireEngine.findPhysxInstaller(root)
            if (installer == null) {
                emitText("gameError", Lang.t("Для Mafia II нужен NVIDIA PhysX. Положите установщик «PhysX System Software» (.exe) из своей копии игры " +
                    "или с сайта NVIDIA в папку игры или в «Загрузки», затем снова нажмите «Играть».",
                    "Mafia II needs NVIDIA PhysX. Put the PhysX System Software installer (.exe) from your copy of the game " +
                    "or from NVIDIA's site into the game folder or Downloads, then tap Play again."))
                return
            }
            val intent = EmpireEngine.physxIntent(this, target.scope, installer)
            if (intent == null) {
                emitText("gameError", Lang.t("Установщик PhysX лежит в папке, которую среда запуска не видит. Перенесите его в папку игры.",
                    "The PhysX installer is in a folder the game environment cannot see. Move it into the game folder."))
                return
            }
            prefs.edit().putBoolean(EmpirePrefs.PENDING_PHYSX, true).apply()
            EmpireSession.begin(this, EmpireSession.Kind.PHYSX)
            startSession(intent, EmpirePrefs.PENDING_PHYSX)
            return
        }
        val intent = EmpireEngine.gameIntent(this, target, exe)
        if (intent == null) {
            emitText("gameError", Lang.t("Папка с игрой лежит там, куда среда запуска не дотягивается. Перенесите игру во внутреннюю память.", "The game folder is somewhere the game environment cannot reach. Move the game to internal storage."))
            return
        }
        prefs.edit().putLong(EmpirePrefs.LAST_PLAY, System.currentTimeMillis())
            .putBoolean(EmpirePrefs.LAUNCH_STARTED, true).putBoolean(EmpirePrefs.LAUNCH_OK, false).apply()
        EmpireSession.begin(this, EmpireSession.Kind.GAME)
        startSession(intent, EmpirePrefs.LAUNCH_STARTED)
    }

    private fun openDeveloperOptions() {
        val intent = Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)
        if (!PhantomProcessLimit.hasDeveloperToggle()) intent.putExtra(":settings:fragment_args_key", "toggle_adb_wireless")
        runCatching { startActivity(intent) }.onFailure { runCatching { startActivity(Intent(Settings.ACTION_SETTINGS)) } }
    }

    private inner class Bridge {
        @JavascriptInterface fun state(): String = stateJson().toString()

        @JavascriptInterface fun requestFiles() = ui.post {
            try {
                if (Build.VERSION.SDK_INT >= 30)
                    startActivity(Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:$packageName")))
                else requestPermissions(arrayOf(android.Manifest.permission.READ_EXTERNAL_STORAGE, android.Manifest.permission.WRITE_EXTERNAL_STORAGE), 7)
            } catch (e: Exception) {
                runCatching { startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)) }
            }
        }

        @SuppressLint("BatteryLife")
        @JavascriptInterface fun requestBattery() = ui.post {
            runCatching { startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName"))) }
                .onFailure { runCatching { startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) } }
        }

        @JavascriptInterface fun findGame() = bg({ emit("game", "{\"ok\":false,\"notFound\":true}") }) {
            emit("searching", null)
            val root = GameLocator.autoFind()
            if (root == null) emit("game", "{\"ok\":false,\"notFound\":true}") else verifyAsync(root)
        }

        @Suppress("DEPRECATION")
        @JavascriptInterface fun pickFolder() = ui.post {
            runCatching { startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT_TREE), REQ_TREE) }.onFailure {
                emitText("gameError", Lang.t("На телефоне нет окна выбора папок. Нажмите «Найти автоматически».", "This phone has no folder picker. Tap Find automatically."))
            }
        }

        @JavascriptInterface fun recheck() { gameRoot()?.let(::verifyAsync) }
        @JavascriptInterface fun install() = installEngine()
        @JavascriptInterface fun saveSettings(json: String) { prefs.edit().putString(EmpirePrefs.SETTINGS, json).apply() }
        @JavascriptInterface fun saveLayout(json: String) { prefs.edit().putString(EmpirePrefs.LAYOUT, json).apply() }
        @JavascriptInterface fun play() = ui.post { this@EmpireActivity.play() }

        @JavascriptInterface fun openUrl(url: String?) {
            if (url != null && (url.startsWith("https://t.me/") || url.startsWith("https://game-icons.net") ||
                    url.startsWith("https://github.com/") || url.startsWith("https://www.gnu.org/"))) ui.post { openExternal(url) }
        }

        @JavascriptInterface fun report() = bg({ emitText("report", "") }) {
            val path = runCatching { EmpireReport.write(this@EmpireActivity, "launcher state:\n" + stateJson().toString(2)).absolutePath }.getOrDefault("")
            emitText("report", path)
        }

        @JavascriptInterface fun licenses(): String = runCatching { EmpireLicenses.text(this@EmpireActivity) }.getOrDefault("")

        @JavascriptInterface fun phantomSettings() = ui.post { openDeveloperOptions() }

        @JavascriptInterface fun phantomPair() = ui.post {
            runCatching { WirelessAdbPairingService.start(this@EmpireActivity) }.onFailure { Log.w(TAG, "pairing", it) }
            openDeveloperOptions()
        }

        @JavascriptInterface fun phantomApply() = bg {
            val error = runCatching { WirelessAdbFix.setUsingSavedPairing(this@EmpireActivity, false) }.exceptionOrNull()
            if (error != null) emitText("gameError", Lang.t("Не получилось: ${error.localizedMessage ?: "отладка по Wi-Fi недоступна"}. " +
                "Включите «Отладку по Wi-Fi», выполните сопряжение через уведомление и попробуйте снова.",
                "That did not work: ${error.localizedMessage ?: "wireless debugging is unavailable"}. " +
                "Turn on Wireless debugging, pair through the notification and try again."))
            emit("resume", stateJson())
        }

        @JavascriptInterface fun phantomCopy() = ui.post {
            runCatching { getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("adb", PhantomProcessLimit.adbCommand())) }
        }

        @JavascriptInterface fun exit() = ui.post { finish() }

        @JavascriptInterface fun setLang(lang: String) { runCatching { Lang.set(this@EmpireActivity, lang) }.onFailure { Log.w(TAG, "lang", it) } }
    }

    companion object {
        private const val TAG = "EmpireActivity"
        private const val REQ_TREE = 41
    }
}
