package com.rommyapps.empiredroid;

import android.app.Activity;
import android.app.Application;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;

import androidx.core.view.GravityCompat;
import androidx.drawerlayout.widget.DrawerLayout;

import com.winlator.star.core.Failure;
import com.winlator.star.core.Phase;
import com.winlator.star.core.PreloaderState;
import com.winlator.star.core.PreloaderUi;
import com.winlator.star.inputcontrols.ControlsProfile;
import com.winlator.star.inputcontrols.InputControlsManager;
import com.winlator.star.ui.XServerDrawerState;

import org.json.JSONObject;

import java.lang.reflect.Method;

/**
 * Empire Droid's own face on the engine's game screen: the loading screen, the side menu and the
 * exit screen. The engine's Compose overlay and drawer stay in place but are never shown; this
 * draws over them from the same state (PreloaderState) and drives the engine through the same
 * callbacks its own menu uses (XServerDrawerState).
 */
final class InGameUi implements Application.ActivityLifecycleCallbacks {
    private static final String TAG = "InGameUi";
    private static final String GAME_ACTIVITY = "com.winlator.star.XServerDisplayActivity";
    private static boolean installed;

    static final int BG = 0xFF0A1216, PANEL = 0xF20D171B, INK = 0xFFEFE9DF, MUTE = 0xFF9AA6A6,
            DIM = 0xFF66726F, NEON = 0xFFFF3B4A, LINE = 0x1AFFFFFF, LINE2 = 0x2EFFFFFF;

    static void install(Application app) {
        if (installed) return;
        installed = true;
        app.registerActivityLifecycleCallbacks(new InGameUi());
    }

    private Session session;

    @Override public void onActivityCreated(Activity a, Bundle b) {
        if (!GAME_ACTIVITY.equals(a.getClass().getName())) return;
        if (session != null) session.stop();
        session = new Session(a);
        // after the activity's own onCreate: its views (and the engine overlay) exist by then
        a.getWindow().getDecorView().post(session::start);
    }

    @Override public void onActivityDestroyed(Activity a) {
        if (session != null && session.activity == a) { session.stop(); session = null; }
    }

    @Override public void onActivityStarted(Activity a) {}
    @Override public void onActivityResumed(Activity a) {}
    @Override public void onActivityPaused(Activity a) {}
    @Override public void onActivityStopped(Activity a) {}
    @Override public void onActivitySaveInstanceState(Activity a, Bundle b) {}

    // ------------------------------------------------------------------------------------------

    private static final class Session {
        final Activity activity;
        final Handler h = new Handler(Looper.getMainLooper());
        final float dp;
        FrameLayout root, loading, menu;
        TextView loadKicker, loadTitle, loadStatus, loadHint, loadButton;
        Bar loadBar;
        LinearLayout fpsRow, ctlRow;
        TextView exitButton, pauseButton, swap;
        DrawerLayout drawer;
        boolean stopped, seenState, menuOpen, paused, exitArmed;
        long startedAt;
        long startedWall;
        int controls = 0; // 0 foot, 1 car, 2 hidden

        Session(Activity a) {
            activity = a;
            dp = a.getResources().getDisplayMetrics().density;
        }

        void start() {
            if (stopped) return;
            startedAt = SystemClock.uptimeMillis();
            startedWall = System.currentTimeMillis();
            ViewGroup decor = (ViewGroup) activity.getWindow().getDecorView();
            root = new FrameLayout(activity);
            root.setClickable(false);
            buildLoading();
            buildMenu();
            root.addView(loading, match());
            root.addView(menu, match());
            menu.setVisibility(View.GONE);
            buildSwap();
            decor.addView(root, match());
            if (android.os.Build.VERSION.SDK_INT >= 21) root.setElevation(1000f);
            hookDrawer(decor);
            tick.run();
        }

        void stop() {
            stopped = true;
            h.removeCallbacksAndMessages(null);
        }

        ViewGroup.LayoutParams match() {
            return new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
        }

        int px(float v) { return Math.round(v * dp); }

        // ---------------------------------------------------------------- engine overlay + drawer

        /** Hides the engine's own launch/exit overlay (a ComposeView straight on the decor view). */
        void hideEngineOverlay(ViewGroup decor) {
            for (int i = 0; i < decor.getChildCount(); i++) {
                View v = decor.getChildAt(i);
                if (v != root && v.getClass().getName().equals("androidx.compose.ui.platform.ComposeView")
                        && v.getVisibility() != View.GONE) v.setVisibility(View.GONE);
            }
        }

        void hookDrawer(ViewGroup decor) {
            drawer = findDrawer(decor);
            if (drawer == null) { Log.w(TAG, "no drawer found"); return; }
            drawer.setDrawerLockMode(DrawerLayout.LOCK_MODE_LOCKED_CLOSED);
            drawer.setScrimColor(Color.TRANSPARENT);
            hideEngineDrawer();
            drawer.addDrawerListener(new DrawerLayout.SimpleDrawerListener() {
                boolean swallowing;
                @Override public void onDrawerSlide(View v, float offset) {
                    hideEngineDrawer();
                    if (offset <= 0f || swallowing) return;
                    // The engine opens its drawer for Back, the menu button and its gestures:
                    // shut it at once and toggle ours instead.
                    swallowing = true;
                    try { drawer.closeDrawer(GravityCompat.START, false); } catch (RuntimeException ignored) {}
                    h.post(() -> swallowing = false);
                    toggleMenu();
                }
            });
        }

        /**
         * The engine's drawer panel stays in the layout (its open/close is how we learn the menu was
         * asked for) but is never drawn: invisible children, no scrim, so nothing flashes.
         */
        void hideEngineDrawer() {
            if (drawer == null) return;
            for (int i = 0; i < drawer.getChildCount(); i++) {
                View c = drawer.getChildAt(i);
                ViewGroup.LayoutParams lp = c.getLayoutParams();
                if (lp instanceof DrawerLayout.LayoutParams && ((DrawerLayout.LayoutParams) lp).gravity != Gravity.NO_GRAVITY) {
                    c.setAlpha(0f);
                    if (c.getVisibility() == View.VISIBLE) c.setVisibility(View.INVISIBLE);
                }
            }
        }

        static DrawerLayout findDrawer(View v) {
            if (v instanceof DrawerLayout) return (DrawerLayout) v;
            if (v instanceof ViewGroup) {
                ViewGroup g = (ViewGroup) v;
                for (int i = 0; i < g.getChildCount(); i++) {
                    DrawerLayout d = findDrawer(g.getChildAt(i));
                    if (d != null) return d;
                }
            }
            return null;
        }

        // ---------------------------------------------------------------- state loop

        final Runnable tick = new Runnable() {
            @Override public void run() {
                if (stopped) return;
                try { update(); } catch (Throwable t) { Log.w(TAG, "update", t); }
                h.postDelayed(this, 120);
            }
        };

        void update() {
            hideEngineOverlay((ViewGroup) activity.getWindow().getDecorView());
            hideEngineDrawer();
            watchVulkan();
            if (driverFailed != null) {
                loading.setVisibility(View.VISIBLE);
                if (menuOpen) setMenu(false);
                renderDriverFailure();
                syncSwap();
                return;
            }
            PreloaderUi ui = PreloaderState.INSTANCE.getUi().getValue();
            if (ui != null) seenState = true;
            boolean show = ui != null || (!seenState && SystemClock.uptimeMillis() - startedAt < 5000);
            loading.setVisibility(show ? View.VISIBLE : View.GONE);
            if (show) {
                if (menuOpen) setMenu(false);
                render(ui);
            }
            loadBar.invalidate();
            syncSwap();
        }

        // ---------------------------------------------------------------- Vulkan watchdog

        /** Lines DXVK / winevulkan print when the game gets no Vulkan device at all. */
        static final String[] VULKAN_DEAD = {
                "Failed to create Vulkan", "No adapters found", "No suitable adapter",
                "VK_ERROR_INITIALIZATION_FAILED", "Failed to load libvulkan",
                "Required Vulkan extension VK_KHR_surface not supported"};
        String driverFailed;      // driver id that failed, once seen
        long lastScan;
        boolean scanning;

        void watchVulkan() {
            long now = SystemClock.uptimeMillis();
            if (driverFailed != null || scanning || now - lastScan < 2500 || now - startedAt > 10 * 60_000) return;
            lastScan = now;
            scanning = true;
            new Thread(() -> {
                String hit = scanLog();
                h.post(() -> {
                    scanning = false;
                    if (stopped) return;
                    if (hit == null) { checkStall(); return; }
                    SharedPreferences p = activity.getSharedPreferences(LauncherActivity.PREFS, Context.MODE_PRIVATE);
                    String drv = p.getString("lastDriver", "System");
                    Log.w(TAG, "Vulkan failed on driver " + drv + ": " + hit);
                    // next launch skips this driver (LaunchConfig.driverWorks reads the same key)
                    activity.getSharedPreferences("driver_probe", Context.MODE_PRIVATE).edit()
                            .putBoolean(drv + "@" + android.os.Build.FINGERPRINT, false).apply();
                    driverFailed = drv;
                });
            }, "vk-watch").start();
        }

        /** The first Vulkan-failure line in this run's Wine log, or null. */
        String scanLog() {
            try {
                File newest = null;
                java.util.ArrayDeque<File> q = new java.util.ArrayDeque<>();
                q.add(new File(activity.getFilesDir(), "logs"));
                while (!q.isEmpty()) {
                    File[] fs = q.poll().listFiles();
                    if (fs == null) continue;
                    for (File f : fs) {
                        if (f.isDirectory()) { if (!f.getName().equals("previous")) q.add(f); }
                        else if (isDxvkLog(f)) dxvkSeen = true;
                        else if (f.getName().equals("wine_debug.log") && (newest == null || f.lastModified() > newest.lastModified())) newest = f;
                    }
                }
                if (newest == null || newest.lastModified() < startedWall - 5000) return null;
                long len = newest.length(), from = Math.max(0, len - 256 * 1024);
                byte[] buf = new byte[(int) (len - from)];
                try (java.io.RandomAccessFile raf = new java.io.RandomAccessFile(newest, "r")) {
                    raf.seek(from);
                    raf.readFully(buf);
                }
                String s = new String(buf, java.nio.charset.StandardCharsets.UTF_8);
                for (String line : s.split("\n")) {
                    if (line.contains("ZINK") || line.contains("zink")) continue; // GL path, not the game's
                    for (String m : VULKAN_DEAD) if (line.contains(m)) return line.trim();
                }
            } catch (Throwable ignored) {}
            return null;
        }

        volatile boolean dxvkSeen;
        boolean stalled;

        boolean isDxvkLog(File f) {
            String n = f.getName();
            return f.lastModified() >= startedWall - 5000
                    && (n.endsWith("_d3d9.log") || n.endsWith("_d3d11.log") || n.endsWith("_dxgi.log") || n.endsWith("_d3d10.log"));
        }

        /** Fast (arm64ec) mode that never reached DXVK in 3 minutes: fall back to the proven x86_64 runtime. */
        void checkStall() {
            if (stalled || dxvkSeen || SystemClock.uptimeMillis() - startedAt < 180_000) return;
            SharedPreferences p = activity.getSharedPreferences(LauncherActivity.PREFS, Context.MODE_PRIVATE);
            if (!"arm".equals(p.getString("lastRuntime", "")) || !p.getBoolean("lastDxvk", false)) return;
            if (LaunchConfig.findProtonX86(activity) == null) return;
            try {
                JSONObject st = new JSONObject(p.getString("settings", "{}"));
                st.put("cpu", 0);
                st.put("display", 0);
                p.edit().putString("settings", st.toString()).apply();
            } catch (Exception ignored) {}
            Log.w(TAG, "no DXVK after 3 min on arm64ec, switching to reliable");
            stalled = true;
            driverFailed = "#stall";
        }

        void renderDriverFailure() {
            if ("#stall".equals(driverFailed)) {
                loadKicker.setText("РЕЖИМ ПРОЦЕССОРА");
                loadStatus.setText("Режим не запустил игру");
                loadBar.setVisibility(View.GONE);
                loadHint.setText("За 3 минуты игра так и не вывела картинку. Лаунчер переключил режим на «Надёжный» — он медленнее, но работает на большинстве телефонов. Выйдите и нажмите «Играть» ещё раз.");
                loadHint.setVisibility(View.VISIBLE);
                loadButton.setText("Выйти");
                loadButton.setOnClickListener(v -> run(XServerDrawerState.onExit));
                loadButton.setVisibility(View.VISIBLE);
                return;
            }
            loadKicker.setText("ВИДЕОДРАЙВЕР");
            loadStatus.setText("Драйвер не подошёл этому телефону");
            loadBar.setVisibility(View.GONE);
            boolean last = "System".equals(driverFailed);
            loadHint.setText(last
                    ? "Даже встроенный драйвер телефона не дал игре Vulkan. Выйдите, нажмите «Отчёт» в настройках лаунчера и пришлите файл."
                    : "Драйвер «" + driverFailed + "» не запустился на этом телефоне. Он отключён — при следующем запуске лаунчер сам возьмёт другой. Выйдите и нажмите «Играть» ещё раз.");
            loadHint.setVisibility(View.VISIBLE);
            loadButton.setText("Выйти");
            loadButton.setOnClickListener(v -> run(XServerDrawerState.onExit));
            loadButton.setVisibility(View.VISIBLE);
        }

        void render(PreloaderUi ui) {
            loadButton.setVisibility(View.GONE);
            loadHint.setVisibility(View.GONE);
            loadBar.setVisibility(View.VISIBLE);
            if (ui == null) {
                loadKicker.setText("ЗАПУСК");
                loadStatus.setText("Подготовка…");
                loadBar.set(-1);
                return;
            }
            if (ui.getExitSince() > 0 || ui.getClosingSince() > 0) {
                loadKicker.setText("ВЫХОД");
                loadStatus.setText("Сохраняем и закрываем игру…");
                loadBar.set(-1);
                return;
            }
            if (ui.getPhase() == Phase.FAILED) {
                Failure f = ui.getFailure();
                loadKicker.setText("ОШИБКА");
                loadStatus.setText("Игра не запустилась");
                StringBuilder sb = new StringBuilder();
                if (f != null && f.getWhat() != null) sb.append(f.getWhat());
                if (f != null && f.getDetail() != null) sb.append(sb.length() > 0 ? "\n" : "").append(f.getDetail());
                sb.append(sb.length() > 0 ? "\n\n" : "").append("Закройте, нажмите «Отчёт» в настройках лаунчера и пришлите файл.");
                loadHint.setText(sb);
                loadHint.setVisibility(View.VISIBLE);
                loadBar.setVisibility(View.GONE);
                loadButton.setText("Закрыть");
                loadButton.setOnClickListener(v -> run(PreloaderState.getOnClose()));
                loadButton.setVisibility(View.VISIBLE);
                return;
            }
            loadKicker.setText("ЗАПУСК");
            int step = ui.getStepIndex(), total = Math.max(1, ui.getStepTotal());
            String status;
            if (ui.getPhase() == Phase.GUEST) status = "Загрузка игры…";
            else switch (step) {
                case 1: status = "Подготовка системы…"; break;
                case 2: status = "Подготовка графики…"; break;
                case 3: status = "Сборка окружения…"; break;
                case 4: status = "Запуск Windows-части…"; break;
                default: status = "Подготовка…";
            }
            loadStatus.setText(status);
            if (ui.getPhase() == Phase.GUEST) loadBar.set(-1);
            else loadBar.set(Math.min(1f, step / (float) (total + 1)));
            if (ui.getHint() != null && ui.getPhase() == Phase.GUEST) {
                loadHint.setText("Первый запуск дольше обычного: собираются шейдеры.");
                loadHint.setVisibility(View.VISIBLE);
            }
            if (ui.getCancellable()) {
                loadButton.setText("Отменить");
                loadButton.setOnClickListener(v -> run(PreloaderState.getOnCancel()));
                loadButton.setVisibility(View.VISIBLE);
            }
        }

        static void run(Runnable r) { if (r != null) r.run(); }

        // ---------------------------------------------------------------- loading screen

        void buildLoading() {
            loading = new FrameLayout(activity);
            loading.setBackgroundColor(BG);
            loading.setClickable(true); // nothing reaches the game underneath

            ImageView icon = new ImageView(activity);
            icon.setImageResource(activity.getApplicationInfo().icon);
            FrameLayout.LayoutParams ip = new FrameLayout.LayoutParams(px(150), px(150), Gravity.END | Gravity.CENTER_VERTICAL);
            ip.rightMargin = px(64);
            icon.setAlpha(0.9f);
            loading.addView(icon, ip);

            LinearLayout col = new LinearLayout(activity);
            col.setOrientation(LinearLayout.VERTICAL);
            FrameLayout.LayoutParams cp = new FrameLayout.LayoutParams(px(420), ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.START | Gravity.CENTER_VERTICAL);
            cp.leftMargin = px(56);
            loading.addView(col, cp);

            TextView brand = text("EMPIRE DROID", 11, NEON, true);
            brand.setLetterSpacing(0.3f);
            col.addView(brand);
            loadTitle = text("Mafia II", 40, INK, true);
            col.addView(loadTitle, lp(0, 6, 0, 0));
            loadKicker = text("ЗАПУСК", 11, DIM, true);
            loadKicker.setLetterSpacing(0.25f);
            col.addView(loadKicker, lp(0, 22, 0, 0));
            loadStatus = text("Подготовка…", 18, INK, false);
            col.addView(loadStatus, lp(0, 6, 0, 0));
            loadBar = new Bar(activity);
            col.addView(loadBar, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, px(4)) {{ topMargin = px(16); }});
            loadHint = text("", 13, MUTE, false);
            loadHint.setLineSpacing(0, 1.25f);
            col.addView(loadHint, lp(0, 14, 0, 0));
            loadButton = pill("Отменить", false);
            col.addView(loadButton, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, px(44)) {{ topMargin = px(22); }});
        }

        // ---------------------------------------------------------------- side menu

        void buildMenu() {
            menu = new FrameLayout(activity);
            View scrim = new View(activity);
            scrim.setBackgroundColor(0x99000000);
            scrim.setOnClickListener(v -> setMenu(false));
            menu.addView(scrim, match());

            int w = Math.min(px(400), Math.round(activity.getResources().getDisplayMetrics().widthPixels * 0.45f));
            ScrollView scroll = new ScrollView(activity);
            GradientDrawable bg = new GradientDrawable();
            bg.setColor(PANEL);
            bg.setStroke(px(1), LINE2);
            scroll.setBackground(bg);
            scroll.setClickable(true);
            menu.addView(scroll, new FrameLayout.LayoutParams(w, ViewGroup.LayoutParams.MATCH_PARENT, Gravity.START));

            LinearLayout col = new LinearLayout(activity);
            col.setOrientation(LinearLayout.VERTICAL);
            col.setPadding(px(22), px(22), px(22), px(22));
            scroll.addView(col);

            TextView brand = text("EMPIRE DROID", 10, NEON, true);
            brand.setLetterSpacing(0.3f);
            col.addView(brand);
            col.addView(text("Mafia II", 24, INK, true), lp(0, 2, 0, 14));

            TextView resume = pill("Вернуться в игру", true);
            resume.setOnClickListener(v -> setMenu(false));
            col.addView(resume, full(48, 0));

            LinearLayout two = new LinearLayout(activity);
            two.setOrientation(LinearLayout.HORIZONTAL);
            TextView kb = pill("Клавиатура", false);
            kb.setOnClickListener(v -> { setMenu(false); run(XServerDrawerState.onKeyboard); });
            pauseButton = pill("Пауза", false);
            pauseButton.setOnClickListener(v -> {
                paused = !paused;
                pauseButton.setText(paused ? "Снять паузу" : "Пауза");
                run(XServerDrawerState.onPauseResume);
            });
            two.addView(kb, new LinearLayout.LayoutParams(0, px(44), 1f));
            two.addView(pauseButton, new LinearLayout.LayoutParams(0, px(44), 1f) {{ leftMargin = px(8); }});
            col.addView(two, full(44, 10));

            col.addView(label("УПРАВЛЕНИЕ"), lp(0, 22, 0, 8));
            ctlRow = segments(new String[]{"Пешком", "За рулём", "Скрыть"}, this::setControls);
            col.addView(ctlRow, full(40, 0));

            col.addView(label("ЛИМИТ КАДРОВ"), lp(0, 22, 0, 8));
            String[] names = new String[LaunchConfig.FPS_VALUES.length];
            for (int i = 0; i < names.length; i++) names[i] = LaunchConfig.FPS_VALUES[i] == 0 ? "∞" : String.valueOf(LaunchConfig.FPS_VALUES[i]);
            fpsRow = segments(names, this::setFps);
            col.addView(fpsRow, full(40, 0));
            TextView fpsNote = text("80–90 — для флагманов: плавнее, но телефон греется сильнее.", 12, DIM, false);
            col.addView(fpsNote, lp(0, 8, 0, 0));

            TextView report = pill("Сохранить отчёт", false);
            report.setOnClickListener(v -> {
                report.setText("Сохраняю…");
                new Thread(() -> {
                    String msg;
                    try {
                        File f = LauncherActivity.writeReport(activity, "(из игры)");
                        msg = "Готово: Загрузки/" + f.getName();
                    } catch (Throwable t) {
                        msg = "Не получилось: " + t.getMessage();
                    }
                    final String m = msg;
                    h.post(() -> {
                        report.setText("Сохранить отчёт");
                        Toast.makeText(activity, m, Toast.LENGTH_LONG).show();
                    });
                }, "report").start();
            });
            col.addView(report, full(44, 22));

            exitButton = pill("Выйти из игры", false);
            exitButton.setTextColor(NEON);
            ((GradientDrawable) exitButton.getBackground()).setStroke(px(1), 0x66FF3B4A);
            exitButton.setOnClickListener(v -> {
                if (!exitArmed) {
                    exitArmed = true;
                    exitButton.setText("Нажмите ещё раз — выйти");
                    h.postDelayed(() -> { exitArmed = false; exitButton.setText("Выйти из игры"); }, 3000);
                    return;
                }
                setMenu(false);
                run(XServerDrawerState.onExit);
            });
            col.addView(exitButton, full(48, 10));
        }

        /** Always-on chip at the top: one tap swaps the foot and car layouts. */
        void buildSwap() {
            swap = pill("", false);
            swap.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
            GradientDrawable d = (GradientDrawable) swap.getBackground();
            d.setColor(0x990A1216);
            d.setCornerRadius(px(18));
            swap.setOnClickListener(v -> setControls(controls == 1 ? 0 : 1));
            FrameLayout.LayoutParams p = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, px(36), Gravity.TOP | Gravity.CENTER_HORIZONTAL);
            p.topMargin = px(10);
            root.addView(swap, p);
            syncSwap();
        }

        void syncSwap() {
            if (swap == null) return;
            swap.setText(controls == 1 ? "За рулём  ⇄" : "Пешком  ⇄");
            boolean show = controls != 2 && !menuOpen && loading.getVisibility() != View.VISIBLE;
            swap.setVisibility(show ? View.VISIBLE : View.GONE);
        }

        void toggleMenu() { setMenu(!menuOpen); }

        void setMenu(boolean open) {
            if (open && loading.getVisibility() == View.VISIBLE) return;
            menuOpen = open;
            if (open) syncMenu();
            menu.setVisibility(open ? View.VISIBLE : View.GONE);
            syncSwap();
            if (!open) activity.getWindow().getDecorView().requestFocus();
        }

        void syncMenu() {
            int fps = 0;
            try {
                XServerDrawerState s = XServerDrawerState.INSTANCE;
                if (s.getFpsLimiterEnabled().getValue()) fps = s.getFpsLimit().getValue();
            } catch (Throwable ignored) {}
            int sel = LaunchConfig.FPS_VALUES.length - 1;
            for (int i = 0; i < LaunchConfig.FPS_VALUES.length; i++) if (LaunchConfig.FPS_VALUES[i] == fps) sel = i;
            select(fpsRow, sel);
            select(ctlRow, controls);
        }

        void setFps(int index) {
            int v = LaunchConfig.FPS_VALUES[index];
            try {
                XServerDrawerState s = XServerDrawerState.INSTANCE;
                s.setFpsLimiterEnabled(v > 0);
                if (v > 0) s.setFpsLimit(v);
                run(XServerDrawerState.onFpsLimitChange);
            } catch (Throwable t) { Log.w(TAG, "fps", t); }
            // remembered for the next launch too
            SharedPreferences p = activity.getSharedPreferences(LauncherActivity.PREFS, Context.MODE_PRIVATE);
            try {
                JSONObject st = new JSONObject(p.getString("settings", "{}"));
                st.put("fps", index);
                p.edit().putString("settings", st.toString()).apply();
            } catch (Exception ignored) {}
            select(fpsRow, index);
        }

        void setControls(int index) {
            try {
                if (index == 2) {
                    invoke("hideInputControls", new Class<?>[0]);
                } else {
                    ControlsProfile profile = new InputControlsManager(activity)
                            .getProfile(index == 0 ? LauncherActivity.PROFILE_FOOT : LauncherActivity.PROFILE_CAR);
                    if (profile == null) return;
                    invoke("showInputControls", new Class<?>[]{ControlsProfile.class}, profile);
                }
                controls = index;
                select(ctlRow, index);
                syncSwap();
            } catch (Throwable t) { Log.w(TAG, "controls", t); }
        }

        void invoke(String name, Class<?>[] types, Object... args) throws Exception {
            Method m = activity.getClass().getDeclaredMethod(name, types);
            m.setAccessible(true);
            m.invoke(activity, args);
        }

        // ---------------------------------------------------------------- widgets

        interface Pick { void on(int i); }

        LinearLayout segments(String[] names, Pick pick) {
            LinearLayout row = new LinearLayout(activity);
            row.setOrientation(LinearLayout.HORIZONTAL);
            for (int i = 0; i < names.length; i++) {
                final int idx = i;
                TextView t = pill(names[i], false);
                t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
                t.setOnClickListener(v -> pick.on(idx));
                LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f);
                if (i > 0) p.leftMargin = px(6);
                row.addView(t, p);
            }
            return row;
        }

        void select(LinearLayout row, int index) {
            for (int i = 0; i < row.getChildCount(); i++) {
                TextView t = (TextView) row.getChildAt(i);
                GradientDrawable d = (GradientDrawable) t.getBackground();
                boolean on = i == index;
                d.setColor(on ? NEON : 0x0FFFFFFF);
                d.setStroke(px(1), on ? NEON : LINE2);
                t.setTextColor(on ? Color.WHITE : INK);
            }
        }

        TextView pill(String s, boolean primary) {
            TextView t = text(s, 15, primary ? Color.WHITE : INK, true);
            t.setGravity(Gravity.CENTER);
            t.setPadding(px(18), 0, px(18), 0);
            GradientDrawable d = new GradientDrawable();
            d.setCornerRadius(px(12));
            d.setColor(primary ? NEON : 0x0FFFFFFF);
            d.setStroke(px(1), primary ? NEON : LINE2);
            t.setBackground(d);
            t.setClickable(true);
            return t;
        }

        TextView label(String s) {
            TextView t = text(s, 11, DIM, true);
            t.setLetterSpacing(0.2f);
            return t;
        }

        TextView text(String s, float sp, int color, boolean bold) {
            TextView t = new TextView(activity);
            t.setText(s);
            t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
            t.setTextColor(color);
            t.setTypeface(Typeface.create("sans-serif", bold ? Typeface.BOLD : Typeface.NORMAL));
            t.setIncludeFontPadding(false);
            return t;
        }

        LinearLayout.LayoutParams lp(int l, int t, int r, int b) {
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            p.setMargins(px(l), px(t), px(r), px(b));
            return p;
        }

        LinearLayout.LayoutParams full(int heightDp, int topDp) {
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, px(heightDp));
            p.topMargin = px(topDp);
            return p;
        }
    }

    /** Thin progress line: a fill for a known fraction, a sliding segment while waiting. */
    static final class Bar extends View {
        private final Paint track = new Paint(Paint.ANTI_ALIAS_FLAG), fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF r = new RectF();
        private float value = -1, shown = 0;

        Bar(Context c) {
            super(c);
            track.setColor(LINE);
            fill.setColor(NEON);
        }

        void set(float v) { value = v; invalidate(); }

        @Override protected void onDraw(Canvas c) {
            float w = getWidth(), hgt = getHeight(), rad = hgt / 2f;
            r.set(0, 0, w, hgt);
            c.drawRoundRect(r, rad, rad, track);
            if (value < 0) {
                float t = (SystemClock.uptimeMillis() % 1400) / 1400f;
                float seg = w * 0.28f, x = -seg + (w + seg) * t;
                r.set(Math.max(0, x), 0, Math.min(w, x + seg), hgt);
                c.drawRoundRect(r, rad, rad, fill);
                postInvalidateOnAnimation();
            } else {
                shown += (value - shown) * 0.2f;
                r.set(0, 0, w * shown, hgt);
                c.drawRoundRect(r, rad, rad, fill);
                if (Math.abs(value - shown) > 0.002f) postInvalidateOnAnimation();
            }
        }
    }
}
