package com.rommyapps.empiredroid;

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.net.Uri;
import android.os.BatteryManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.PowerManager;
import android.provider.DocumentsContract;
import android.provider.Settings;
import android.util.Log;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.webkit.JavascriptInterface;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import androidx.preference.PreferenceManager;

import com.winlator.star.XServerDisplayActivity;
import com.winlator.star.contents.AdrenotoolsManager;
import com.winlator.star.container.Container;
import com.winlator.star.container.ContainerManager;
import com.winlator.star.contents.ContentProfile;
import com.winlator.star.contents.ContentsManager;
import com.winlator.star.core.FileUtils;
import com.winlator.star.core.TarCompressorUtils;
import com.winlator.star.inputcontrols.InputControlsManager;
import com.winlator.star.xenvironment.ImageFs;
import com.winlator.star.xenvironment.ImageFsInstaller;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicLong;

/**
 * The launcher's only screen: a WebView with the launcher UI and a small bridge to the engine.
 */
public class LauncherActivity extends AppCompatActivity {
    private static final String TAG = "Launcher";
    private static final int REQ_TREE = 41;
    public static final String PREFS = "launcher";
    public static final int PROFILE_FOOT = 101, PROFILE_CAR = 102;

    private WebView web;
    private SharedPreferences prefs;
    private HardwareProfile hw;
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private volatile boolean busy = false;

    @SuppressLint({"SetJavaScriptEnabled", "AddJavascriptInterface"})
    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        InGameUi.install(getApplication());
        engineDefaults();
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        if (Build.VERSION.SDK_INT >= 28)
            getWindow().getAttributes().layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;

        web = new WebView(this);
        web.setBackgroundColor(Color.parseColor("#0a1216"));
        setContentView(web);
        hideSystemBars();

        WebSettings ws = web.getSettings();
        ws.setJavaScriptEnabled(true);
        ws.setDomStorageEnabled(true);
        ws.setAllowFileAccess(false);
        ws.setMediaPlaybackRequiresUserGesture(true);
        ws.setTextZoom(100);
        web.setWebChromeClient(new WebChromeClient());
        web.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, String url) {
                if (url.startsWith("file:///android_asset/")) return false;
                openExternal(url);
                return true;
            }
        });
        web.addJavascriptInterface(new Bridge(), "Native");
        web.loadUrl("file:///android_asset/launcher/index.html");

        worker.execute(() -> hw = new HardwareProfile(this));
        web.postDelayed(() -> worker.execute(() -> {
            String crash = CrashReporter.collectExits(this);
            if (crash != null) {
                String note = fallBack();
                emit("gameError", JSONObject.quote(
                        "Прошлый запуск вылетел. Отчёт сохранён: Загрузки/" + new File(crash).getName() + "." + note));
                emit("resume", stateJson());
            }
        }), 2500);
    }

    @Override
    protected void onResume() {
        super.onResume();
        hideSystemBars();
        emit("resume", stateJson());
    }

    @Override
    public void onBackPressed() {
        web.evaluateJavascript("window.onNativeBack&&window.onNativeBack()", v -> {
            if (!"true".equals(v)) finish();
        });
    }

    private void hideSystemBars() {
        if (Build.VERSION.SDK_INT >= 30) {
            WindowInsetsController c = getWindow().getInsetsController();
            if (c != null) {
                c.hide(WindowInsets.Type.systemBars());
                c.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
            }
        } else {
            getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                    | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
        }
    }

    /** Sends an event to the page: window.onNative(name, data). */
    private void emit(String name, Object data) {
        String payload = data == null ? "null" : data.toString();
        String js = "window.onNative&&window.onNative(" + JSONObject.quote(name) + "," + payload + ")";
        runOnUiThread(() -> { if (web != null) web.evaluateJavascript(js, null); });
    }

    private void openExternal(String url) {
        try { startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url))); } catch (Exception ignored) {}
    }

    // ---------------------------------------------------------------- state

    private boolean engineInstalled() {
        ImageFs fs = ImageFs.find(this);
        return fs.isValid() && fs.getVersion() >= ImageFsInstaller.LATEST_VERSION && prefs.getBoolean("contents_v2", false);
    }

    private JSONObject stateJson() {
        JSONObject o = new JSONObject();
        try {
            if (hw != null) o.put("device", hw.toJson());
            o.put("files", HardwareProfile.hasAllFilesAccess());
            o.put("engine", engineInstalled());
            String game = prefs.getString("game", null);
            o.put("game", game != null ? new JSONObject(game) : JSONObject.NULL);
            o.put("settings", prefs.getString("settings", null) != null ? new JSONObject(prefs.getString("settings", "{}")) : JSONObject.NULL);
            o.put("layout", prefs.getString("layout", null) != null ? new JSONObject(prefs.getString("layout", "{}")) : JSONObject.NULL);
            o.put("lastPlay", prefs.getLong("lastPlay", 0));
            o.put("lastSession", prefs.getLong("lastSession", 0));
            o.put("batteryOpt", batteryOptimized());
            Intent b = registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
            if (b != null) {
                int lvl = b.getIntExtra(BatteryManager.EXTRA_LEVEL, -1), sc = b.getIntExtra(BatteryManager.EXTRA_SCALE, 100);
                o.put("battery", lvl >= 0 ? Math.round(lvl * 100f / sc) : -1);
                o.put("temp", Math.round(b.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) / 10f));
                o.put("charging", b.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0);
            }
            o.put("version", getPackageManager().getPackageInfo(getPackageName(), 0).versionName);
        } catch (Exception e) {
            Log.w(TAG, "state", e);
        }
        return o;
    }

    private boolean batteryOptimized() {
        PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
        return pm != null && !pm.isIgnoringBatteryOptimizations(getPackageName());
    }

    // ---------------------------------------------------------------- folder picking

    @Override
    protected void onActivityResult(int requestCode, int resultCode, @Nullable Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_TREE) {
            if (resultCode != RESULT_OK || data == null || data.getData() == null) { emit("game", null); return; }
            File dir = treeToFile(data.getData());
            if (dir == null) {
                emit("gameError", JSONObject.quote("Эту папку нельзя открыть напрямую. Положите игру во внутреннюю память или на карту памяти и выберите её снова."));
                return;
            }
            verifyAsync(dir);
        }
    }

    private static File treeToFile(Uri tree) {
        try {
            String id = DocumentsContract.getTreeDocumentId(tree);
            int colon = id.indexOf(':');
            if (colon < 0) return null;
            String vol = id.substring(0, colon), rel = id.substring(colon + 1);
            String base = vol.equalsIgnoreCase("primary") ? Environment.getExternalStorageDirectory().getAbsolutePath() : "/storage/" + vol;
            return rel.isEmpty() ? new File(base) : new File(base, rel);
        } catch (Exception e) {
            return null;
        }
    }

    private void verifyAsync(File dir) {
        worker.execute(() -> {
            emit("verifying", null);
            JSONObject res = GameLocator.verify(dir, true);
            if (res.optBoolean("ok") || res.has("root")) prefs.edit().putString("game", res.toString()).apply();
            emit("game", res);
        });
    }

    // ---------------------------------------------------------------- install

    private void installEngine() {
        if (busy) return;
        busy = true;
        worker.execute(() -> {
            try {
                ImageFs imageFs = ImageFs.find(this);
                boolean needFs = !imageFs.isValid() || imageFs.getVersion() < ImageFsInstaller.LATEST_VERSION;
                long need = (needFs ? 2500L : 0) + (prefs.getBoolean("contents_v2", false) ? 0 : 1300L); // MB
                long free = getFilesDir().getUsableSpace() >> 20;
                if (need > 0 && free < need)
                    throw new IllegalStateException("Мало памяти на телефоне: свободно " + free + " МБ, нужно около " + need + " МБ. Освободите место и нажмите «Повторить».");
                if (needFs) {
                    File root = imageFs.getRootDir();
                    clearRoot(root);
                    PreferenceManager.getDefaultSharedPreferences(this).edit()
                            .remove("current_box64_version").remove("current_wowbox64_version").remove("current_fexcore_version").apply();
                    // Same steps as the engine's ImageFsInstaller.installFromAssets, minus its dialogs.
                    long total = (long) (FileUtils.getSize(this, "imagefs.tar.zst") * (100f / 22f));
                    AtomicLong done = new AtomicLong();
                    final int[] lastPct = {-1};
                    boolean ok = TarCompressorUtils.extract(TarCompressorUtils.Type.ZSTD, this, "imagefs.tar.zst", root, (file, size) -> {
                        if (size > 0) {
                            int pct = (int) Math.min(75, done.addAndGet(size) * 75 / Math.max(1, total));
                            if (pct != lastPct[0]) { lastPct[0] = pct; emit("install", "{\"p\":" + pct + ",\"s\":\"Распаковка системных файлов\"}"); }
                        }
                        return file;
                    });
                    if (!ok) throw new IllegalStateException("Не удалось распаковать системные файлы (свободно " + (getFilesDir().getUsableSpace() >> 20) + " МБ). Нажмите «Повторить»; если не поможет — пришлите отчёт.");
                    emit("install", "{\"p\":78,\"s\":\"Установка драйверов\"}");
                    int drvId = getResources().getIdentifier("wrapper_graphics_driver_version_entries", "array", getPackageName());
                    if (drvId != 0) {
                        AdrenotoolsManager am = new AdrenotoolsManager(this);
                        for (String d : getResources().getStringArray(drvId)) am.extractDriverFromResources(d);
                    }
                    imageFs.createImgVersionFile(ImageFsInstaller.LATEST_VERSION);
                    FileUtils.symlink("libSDL2-2.0.so", new File(imageFs.getLibDir(), "libSDL2-2.0.so.0").getAbsolutePath());
                    emit("install", "{\"p\":82,\"s\":\"Установка компонентов\"}");
                    ImageFsInstaller.stageBundledComponents(this, imageFs);
                    prefs.edit().putBoolean("contents_v2", false).apply();
                }
                if (!prefs.getBoolean("contents_v2", false)) {
                    emit("install", "{\"p\":94,\"s\":\"Установка компонентов графики\"}");
                    installContents();
                    if (LaunchConfig.findProton(this) == null && LaunchConfig.findProtonX86(this) == null)
                        throw new IllegalStateException("Не удалось установить Proton (свободно " + (getFilesDir().getUsableSpace() >> 20) + " МБ). Нажмите «Повторить»; если не поможет — пришлите отчёт.");
                    prefs.edit().putBoolean("contents_v2", true).apply();
                }
                prepareControls();
                emit("install", "{\"p\":100,\"s\":\"Готово\"}");
                emit("installed", stateJson());
            } catch (Exception e) {
                Log.e(TAG, "install", e);
                emit("installError", JSONObject.quote(e.getMessage() != null ? e.getMessage() : "Ошибка установки"));
            } finally {
                busy = false;
            }
        });
    }

    /**
     * Engine settings Empire Droid owns: the Classic in-game layout (its drawer is what InGameUi
     * replaces; the Deck panel would bypass it) and a small Wine log kept in app storage for reports.
     */
    private void engineDefaults() {
        getSharedPreferences("winlator_theme", MODE_PRIVATE).edit()
                .putString("ui_style", com.winlator.star.ui.theme.AppThemeState.UI_STYLE_CLASSIC)
                .putBoolean("simple_home", false).apply();
        try { com.winlator.star.ui.theme.AppThemeState.INSTANCE.setUiStyle(com.winlator.star.ui.theme.AppThemeState.UI_STYLE_CLASSIC); }
        catch (Throwable ignored) {}
        File logs = new File(getFilesDir(), "logs");
        logs.mkdirs();
        PreferenceManager.getDefaultSharedPreferences(this).edit()
                .putBoolean("enable_wine_debug", true)
                .putString("wine_debug_channels", "")
                .putBoolean("enable_box64_logs", false)
                .putString("log_location_mode", "custom")
                .putString("log_location_custom_path", logs.getAbsolutePath())
                .putBoolean("log_per_game_folders", true)
                .putInt("log_keep_last_runs", 2)
                .putBoolean("deck_ingame_corner_button", false)
                .apply();
    }

    /** Last lines of the newest Wine log the engine wrote (see engineDefaults). */
    static String wineLogTail(Context ctx) {
        File newest = null;
        java.util.ArrayDeque<File> q = new java.util.ArrayDeque<>();
        q.add(new File(ctx.getFilesDir(), "logs"));
        while (!q.isEmpty()) {
            File[] fs = q.poll().listFiles();
            if (fs == null) continue;
            for (File f : fs) {
                if (f.isDirectory()) { if (!f.getName().equals("previous")) q.add(f); }
                else if (f.getName().equals("wine_debug.log") && (newest == null || f.lastModified() > newest.lastModified())) newest = f;
            }
        }
        if (newest == null) return "(нет)";
        String s = FileUtils.readString(newest);
        if (s == null) s = "(пусто)";
        StringBuilder out = new StringBuilder(s.length() > 60000 ? "…\n" + s.substring(s.length() - 60000) : s);
        // DXVK writes its own logs next to the Wine one
        File[] side = newest.getParentFile().listFiles();
        if (side != null) for (File f : side) {
            if (!f.isFile() || !f.getName().endsWith(".log") || f.equals(newest)) continue;
            String t = FileUtils.readString(f);
            if (t == null) continue;
            out.append("\n\n--- ").append(f.getName()).append(" ---\n")
               .append(t.length() > 20000 ? "…\n" + t.substring(t.length() - 20000) : t);
        }
        out.append("\n\n--- driver probe ---\n").append(ctx.getSharedPreferences("driver_probe", MODE_PRIVATE).getAll())
           .append("\nlastDriver=").append(ctx.getSharedPreferences(PREFS, MODE_PRIVATE).getString("lastDriver", "?"))
           .append("\nlastWayland=").append(ctx.getSharedPreferences(PREFS, MODE_PRIVATE).getBoolean("lastWayland", false));
        return out.toString();
    }

    private static void clearRoot(File root) {
        File[] files = root.listFiles();
        if (files == null) { root.mkdirs(); return; }
        for (File f : files) if (!(f.isDirectory() && f.getName().equals("home"))) FileUtils.delete(f);
    }

    private void installContents() throws Exception {
        String[] assets = getAssets().list("contents");
        if (assets == null) return;
        ContentsManager cm = new ContentsManager(this);
        File tmpDir = new File(getCacheDir(), "wcp_asset_tmp");
        tmpDir.mkdirs();
        for (String asset : assets) {
            if (!asset.endsWith(".wcp")) continue;
            File tmp = new File(tmpDir, asset);
            try (InputStream in = getAssets().open("contents/" + asset); OutputStream out = new FileOutputStream(tmp)) {
                byte[] buf = new byte[1 << 16];
                int n;
                while ((n = in.read(buf)) != -1) out.write(buf, 0, n);
            }
            try {
                cm.extraContentFile(Uri.fromFile(tmp), new ContentsManager.OnInstallFinishedCallback() {
                    private boolean first = true;
                    @Override public void onSucceed(ContentProfile p) {
                        if (!first) return;
                        first = false;
                        cm.syncContents();
                        File dir = ContentsManager.getInstallDir(LauncherActivity.this, p);
                        if (cm.getProfileByEntryName(ContentsManager.getEntryName(p)) != null) return; // already in place
                        if (dir.exists()) FileUtils.delete(dir); // left half-done by an interrupted install
                        cm.finishInstallContent(p, this);
                    }
                    @Override public void onFailed(ContentsManager.InstallFailedReason r, Exception e) { Log.w(TAG, "content " + asset + ": " + r); }
                });
            } finally {
                tmp.delete();
            }
        }
    }

    // ---------------------------------------------------------------- controls

    /** Bump when the default touch layout changes; saved layouts of an older version are dropped. */
    static final int LAYOUT_VERSION = 3;

    private void prepareControls() {
        new InputControlsManager(this).getProfiles();  // seeds the profiles folder first
        String layout = prefs.getString("layout", null);
        try {
            JSONObject l = layout != null ? new JSONObject(layout) : new JSONObject();
            if (l.optInt("v", 1) < LAYOUT_VERSION) l = new JSONObject(); // older default layout: start from the new one
            File dir = InputControlsManager.getProfilesDir(this);
            FileUtils.writeString(new File(dir, "controls-" + PROFILE_FOOT + ".icp"),
                    ControlsExporter.export(PROFILE_FOOT, "Пешком", "foot", l.optJSONArray("foot"), "stick").toString());
            FileUtils.writeString(new File(dir, "controls-" + PROFILE_CAR + ".icp"),
                    ControlsExporter.export(PROFILE_CAR, "За рулём", "car", l.optJSONArray("car"), l.optString("steer", "stick")).toString());
        } catch (Exception e) {
            Log.w(TAG, "controls", e);
        }
    }

    /**
     * After a crash, step back one risky choice: "Скорость" → "Баланс", else Turnip on Adreno 8xx →
     * the phone's own driver. Returns the note for the player, or "" if nothing was changed.
     */
    private String fallBack() {
        try {
            String raw = prefs.getString("settings", null);
            if (raw == null) return "";
            JSONObject s = new JSONObject(raw);
            String note;
            if (s.optInt("cpu", 0) == 2) {
                s.put("cpu", 1);
                note = " Режим процессора переключён на «Баланс» (другой транслятор) — он стабильнее.";
        } else if (s.optInt("cpu", 0) == 1) {
            s.put("cpu", 0);
            note = " Режим процессора переключён на «Надёжный» — он медленнее, но запускается почти везде.";
            } else if (hw != null && hw.isAdreno8xx() && s.optInt("driver", 0) != 2) {
                s.put("driver", 2);
                note = " Драйвер видеочипа переключён на «Системный». Вернуть «Игровой» можно в настройках.";
            } else {
                return "";
            }
            prefs.edit().putString("settings", s.toString()).apply();
            return note;
        } catch (Exception e) {
            return "";
        }
    }

    // ---------------------------------------------------------------- launch

    private void play() {
        if (busy) return;
        String gameJson = prefs.getString("game", null);
        if (gameJson == null) { emit("needSetup", null); return; }
        if (!engineInstalled()) { emit("needSetup", null); return; }
        try {
            JSONObject game = new JSONObject(gameJson);
            File root = new File(game.getString("root"));
            if (!new File(root, "pc").isDirectory() && GameLocator.normalize(root) == null) {
                emit("gameError", JSONObject.quote("Папка с игрой больше не найдена. Выберите её заново."));
                return;
            }
            JSONObject settings = new JSONObject(prefs.getString("settings", "{}"));
            prepareControls();
            LaunchConfig cfg = new LaunchConfig(this, hw != null ? hw : new HardwareProfile(this), settings, root);
            if (cfg.runtime == null) {
                // Proton did not land (failed or interrupted install): put it back, then retry.
                Log.w(TAG, "play: no Proton installed, reinstalling contents");
                prefs.edit().putBoolean("contents_v2", false).apply();
                emit("needSetup", null);
                return;
            }
            ContainerManager manager = new ContainerManager(this);
            ContentsManager contents = new ContentsManager(this);
            contents.syncContents();  // without it the engine cannot resolve the Proton entry
            int id = prefs.getInt("container_" + cfg.runtimeKey, -1);
            Container existing = id > 0 ? manager.getContainerById(id) : null;
            if (existing != null) {
                cfg.apply(existing);
                launch(existing, cfg);
            } else {
                busy = true;
                emit("preparing", null);
                manager.createContainerAsync(cfg.toContainerData(), contents, container -> {
                    busy = false;
                    if (container == null) {
                        long free = getFilesDir().getUsableSpace();
                        Log.e(TAG, "createContainer failed: runtime=" + cfg.runtime + " free=" + (free >> 20) + "MB");
                        emit("gameError", JSONObject.quote(free < (1L << 30)
                                ? "Не удалось подготовить игру: мало памяти на телефоне (свободно " + (free >> 20) + " МБ, нужно хотя бы 1 ГБ)."
                                : "Не удалось подготовить игру. Нажмите «Отчёт» в настройках и пришлите файл."));
                        return;
                    }
                    prefs.edit().putInt("container_" + cfg.runtimeKey, container.id).apply();
                    cfg.apply(container);
                    launch(container, cfg);
                });
            }
        } catch (Exception e) {
            Log.e(TAG, "play", e);
            emit("gameError", JSONObject.quote("Ошибка запуска: " + e.getMessage()));
        }
    }

    /** PhysX first (unpacked from the player's NVIDIA installer, off the UI thread), then the game. */
    private void launch(Container container, LaunchConfig cfg) {
        File wineDir = new File(container.getRootDir(), ".wine");
        if (PhysxSetup.installed(new File(wineDir, "drive_c"))) { startGame(container, cfg); return; }
        busy = true;
        emit("preparing", null);
        worker.execute(() -> {
            String error;
            File installer = PhysxSetup.findInstaller(cfg.gameRoot());
            if (installer == null) {
                error = "Для Mafia II нужен NVIDIA PhysX. Скачайте «PhysX System Software» с сайта NVIDIA "
                        + "и положите файл установщика (.exe) в папку «Загрузки» или в папку игры, затем снова нажмите «Играть».";
            } else {
                String why = PhysxSetup.install(installer, wineDir);
                error = why == null ? null : "Не удалось установить PhysX из файла " + installer.getName()
                        + ". Скачайте свежий установщик PhysX System Software с сайта NVIDIA. (" + why + ")";
            }
            runOnUiThread(() -> {
                busy = false;
                if (error != null) emit("gameError", JSONObject.quote(error));
                else startGame(container, cfg);
            });
        });
    }

    private void startGame(Container container, LaunchConfig cfg) {
        File desktop = container.getDesktopDir();
        desktop.mkdirs();
        File shortcut = new File(desktop, "Mafia II.desktop");
        FileUtils.writeString(shortcut, cfg.desktopEntry(container));
        prefs.edit().putLong("lastPlay", System.currentTimeMillis()).putString("lastDriver", cfg.driverId).putString("lastRuntime", cfg.runtimeKey).putBoolean("lastDxvk", cfg.dxwrapper.contains("dxvk")).putBoolean("lastWayland", cfg.wayland).apply();
        Intent intent = new Intent(this, XServerDisplayActivity.class);
        intent.putExtra("container_id", container.id);
        intent.putExtra("shortcut_path", shortcut.getPath());
        intent.putExtra("shortcut_name", "Mafia II");
        intent.putExtra("disableXinput", "0");
        startActivity(intent);
        overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out);
    }

    private void writeReport() {
        worker.execute(() -> {
            try {
                File out = writeReport(this, stateJson().toString(2));
                emit("report", JSONObject.quote(out.getAbsolutePath()));
            } catch (Exception e) {
                emit("report", JSONObject.quote(""));
            }
        });
    }

    /** Writes EmpireDroid-report-*.txt to Downloads; also used from the in-game menu. Call off the UI thread. */
    static File writeReport(Context ctx, String state) throws Exception {
        SharedPreferences prefs = ctx.getSharedPreferences(PREFS, MODE_PRIVATE);
        File out = new File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                "EmpireDroid-report-" + new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(new Date()) + ".txt");
        StringBuilder sb = new StringBuilder();
        sb.append("Empire Droid report\n").append(Build.MANUFACTURER).append(' ').append(Build.MODEL)
                .append(", Android ").append(Build.VERSION.RELEASE).append("\n\n").append(state);
        sb.append("\n\n--- settings ---\n").append(prefs.getString("settings", "{}"));
        File log = new File(ctx.getFilesDir(), "imagefs/home/xuser/.cache/launch.log");
        if (log.isFile()) sb.append("\n\n--- log ---\n").append(FileUtils.readString(log));
        try {
            String gj = prefs.getString("game", null);
            File groot = gj != null ? new File(new JSONObject(gj).getString("root")) : null;
            sb.append("\n\n--- physx ---\n").append(LaunchConfig.physxReport(groot, new File(ctx.getFilesDir(), "imagefs/home")));
        } catch (Exception ignored) {}
        sb.append("\n\n--- wine ---\n").append(wineLogTail(ctx));
        sb.append("\n\n--- logcat ---\n").append(CrashReporter.logcat());
        FileUtils.writeString(out, sb.toString());
        return out;
    }

    // ---------------------------------------------------------------- bridge

    private class Bridge {
        @JavascriptInterface public String state() { return stateJson().toString(); }

        @JavascriptInterface public void requestFiles() {
            runOnUiThread(() -> {
                try {
                    if (Build.VERSION.SDK_INT >= 30) {
                        Intent i = new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:" + getPackageName()));
                        startActivity(i);
                    } else {
                        requestPermissions(new String[]{android.Manifest.permission.READ_EXTERNAL_STORAGE, android.Manifest.permission.WRITE_EXTERNAL_STORAGE}, 7);
                    }
                } catch (Exception e) {
                    startActivity(new Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION));
                }
            });
        }

        @JavascriptInterface public void requestBattery() {
            runOnUiThread(() -> {
                try {
                    startActivity(new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:" + getPackageName())));
                } catch (Exception e) {
                    try { startActivity(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)); } catch (Exception ignored) {}
                }
            });
        }

        @JavascriptInterface public void findGame() {
            worker.execute(() -> {
                emit("searching", null);
                File root = GameLocator.autoFind();
                if (root == null) emit("game", "{\"ok\":false,\"notFound\":true}");
                else verifyAsync(root);
            });
        }

        @JavascriptInterface public void pickFolder() {
            runOnUiThread(() -> {
                Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
                startActivityForResult(i, REQ_TREE);
            });
        }

        @JavascriptInterface public void recheck() {
            String g = prefs.getString("game", null);
            try { if (g != null) verifyAsync(new File(new JSONObject(g).getString("root"))); } catch (Exception ignored) {}
        }

        @JavascriptInterface public void install() { installEngine(); }
        @JavascriptInterface public void saveSettings(String json) { prefs.edit().putString("settings", json).apply(); }
        @JavascriptInterface public void saveLayout(String json) { prefs.edit().putString("layout", json).apply(); }
        @JavascriptInterface public void play() { runOnUiThread(LauncherActivity.this::play); }
        @JavascriptInterface public void openUrl(String url) {
            if (url != null && (url.startsWith("https://t.me/") || url.startsWith("https://game-icons.net"))) runOnUiThread(() -> openExternal(url));
        }
        @JavascriptInterface public void report() { writeReport(); }
        @JavascriptInterface public String licenses() {
            StringBuilder sb = new StringBuilder();
            appendLicenses("licenses/engine", sb);
            appendLicenses("licenses", sb);
            return sb.toString();
        }

        private void appendLicenses(String path, StringBuilder sb) {
            try {
                String[] kids = getAssets().list(path);
                if (kids != null && kids.length > 0) {
                    for (String k : kids) {
                        if (path.equals("licenses") && k.equals("engine")) continue;   // already listed first
                        appendLicenses(path + "/" + k, sb);
                    }
                    return;
                }
                try (InputStream in = getAssets().open(path)) {
                    java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
                    byte[] b = new byte[8192];
                    int n;
                    while ((n = in.read(b)) > 0) bo.write(b, 0, n);
                    sb.append("=== ").append(path.substring(9)).append(" ===\n").append(bo.toString("UTF-8")).append("\n\n");
                }
            } catch (Exception ignored) {}
        }
        @JavascriptInterface public void exit() { runOnUiThread(LauncherActivity.this::finish); }
    }
}
