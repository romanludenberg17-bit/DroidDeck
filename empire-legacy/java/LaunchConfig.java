package com.rommyapps.empiredroid;

import android.content.Context;

import com.winlator.star.container.Container;
import com.winlator.star.contents.ContentProfile;
import com.winlator.star.contents.ContentsManager;
import com.winlator.star.core.DefaultVersion;
import com.winlator.star.core.EnvVars;
import com.winlator.star.core.KeyValueSet;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Turns the launcher's settings (plain words in the UI) plus the detected hardware into parameters
 * for the Bannerlator engine.
 *
 * Settings keys (all integers, index of the option in the UI):
 *   res 0..3 (540p/720p/900p/1080p), fps 0..5 (30/45/60/80/90/unlimited), cpu 0..2 (reliable/balance/speed),
 *   cores 0..2 (all/big/prime), hud 0..2, render 0..2 (fast/new/compatible),
 *   driver 0..2 (game/experimental/system), vsync 0..1, sharp 0..1
 */
public class LaunchConfig {
    /** Bundled as a content package (assets/contents): DroidDeck Proton, arm64ec build. */
    static final String RUNTIME_FAST_NEEDLE = "arm64ec";

    private final Context context;
    private final HardwareProfile hw;
    private final JSONObject s;
    private final File gameRoot;

    public final String runtime;
    public final String runtimeKey;
    final boolean arm64ec;
    final String screenSize;
    final String graphicsDriverConfig;
    final String graphicsDriver;
    final String driverId;
    final String dxwrapper;
    final String dxwrapperConfig;
    final String envVars;
    final String cpuList;
    final String emulator;
    final String box64Preset;
    final String fexPreset;
    final String box64Version;
    final String drives;
    /** Picture goes through the engine's Wayland compositor instead of the X server. */
    final boolean wayland;
    /** Bundled Banners-AIO Turnip (every Adreno 6xx/7xx/8xx, A829 included): assets/graphics_driver. */
    static final String TURNIP_AIO = "turnip-aio27";
    /** The same driver built for Wayland, imported as the game's driver on a Wayland launch. */
    static final String WAYLAND_AIO_ASSET = "wayland/turnip-aio27-wayland.zip";
    /** Frame cap for the engine limiter, 0 = none. */
    final int fpsLimit;
    static final int[] FPS_VALUES = {30, 45, 60, 80, 90, 0};

    public LaunchConfig(Context context, HardwareProfile hw, JSONObject settings, File gameRoot) {
        this.context = context;
        this.hw = hw;
        this.s = settings;
        this.gameRoot = gameRoot;

        int cpu = get("cpu", 0);
        // Two bundled runtimes (assets/contents). "Надёжный": the x86_64 Proton 9.0 the game is known
        // to run on, whole under Box64 (slow, sure). "Скорость"/"Баланс": DroidDeck Proton arm64ec,
        // Mafia II's 32-bit code through FEX WoW64. Either falls back to the other if missing;
        // null only when neither is installed (the launcher reinstalls them then).
        String arm = findProton(context), x86 = findProtonX86(context);
        // Picture output: X11 (default) or Wayland. Wayland draws the game through the Wayland Turnip
        // and needs the arm64ec layer (only it ships winewayland), so it overrides "Надёжный".
        wayland = get("display", 0) == 1 && hw.isAdreno() && arm != null;
        boolean useArm = wayland || (cpu == 0 ? x86 == null : arm != null);
        runtime = useArm ? arm : x86;
        arm64ec = useArm;
        runtimeKey = useArm ? "arm" : "x86";
        emulator = useArm ? "FEXCore" : "Box64";
        box64Preset = "COMPATIBILITY";
        fexPreset = cpu == 2 ? "EXTREME_TSO" : "PERFORMANCE_TSO"; // GameHub "Экстрим" with TSO on
        box64Version = useArm ? DefaultVersion.WOWBOX64 : DefaultVersion.BOX64;

        int res = get("res", defaultRes());
        screenSize = screenSize(context, new int[]{540, 720, 900, 1080}[clamp(res, 0, 3)]);

        // Adreno: the engine's bundled Turnip (covers 6xx-8xx) or Qualcomm's newer v819 build;
        // everything else runs on the phone's own driver.
        int drv = get("driver", hw.isAdreno() ? 0 : 2);
        driverId = pickDriver(context, hw.isAdreno(), drv);
        // Mali / Xclipse / PowerVR take the wrapper built for them; Adreno the standard one.
        graphicsDriver = hw.isAdreno() ? "wrapper" : "wrapper-gamenative";
        graphicsDriverConfig = "vulkanVersion=" + (hw.vulkan11Only() ? "1.1" : "1.3") + ";version=" + driverId + ";blacklistedExtensions=;maxDeviceMemory=0"
                + ";presentMode=mailbox;syncFrame=0;disablePresentWait=0;resourceType=auto;bcnEmulation=auto"
                + ";bcnEmulationType=compute;bcnEmulationCache=0;gpuName=Device;fdDevFeatures=0";

        int render = get("render", 0);
        fpsLimit = FPS_VALUES[clamp(get("fps", defaultFps()), 0, FPS_VALUES.length - 1)];
        String dxvkVersion;
        if (hw.vulkan11Only()) dxvkVersion = "1.11.1-sarek";
        else if (!arm64ec) dxvkVersion = render == 1 ? "2.3.1" : "1.10.3";
        else dxvkVersion = render == 1 ? "1.10.3-arm64ec-async" : "2.3.1-arm64ec-gplasync";
        dxwrapper = render == 2 ? "wined3d" : "dxvk";
        boolean async = dxvkVersion.contains("async");
        KeyValueSet dx = new KeyValueSet(Container.DEFAULT_DXWRAPPERCONFIG);
        dx.put("version", dxvkVersion);
        dx.put("framerate", 0); // the engine frame limiter caps instead, so the in-game menu can change it live
        dx.put("async", async ? 1 : 0);
        dx.put("asyncCache", async ? 1 : 0);
        dx.put("vsync", get("vsync", 0));
        dx.put("vkd3dVersion", "None");
        dx.put("ddrawrapper", "none");
        dxwrapperConfig = dx.toString();

        EnvVars env = new EnvVars();
        env.put("WINEESYNC", "1");
        env.put("WINEDEBUG", "-all,err+all"); // errors only: cheap, and they land in the report
        env.put("MANGOHUD", "0");
        int hud = get("hud", 0);
        env.put("DXVK_HUD", hud == 0 ? "0" : hud == 1 ? "fps" : "fps,frametimes,gpuload,memory");
        if (async) {
            env.put("DXVK_ASYNC", "1");
            env.put("DXVK_GPLASYNCCACHE", "1");
        }
        envVars = env.toString();

        cpuList = CpuTopology.cpuList(get("cores", 1));
        drives = "D:" + gameRoot.getAbsolutePath() + "E:" + new File(context.getFilesDir().getParentFile(), "storage").getAbsolutePath();
    }

    /** Render height from the settings, width from the phone's own aspect ratio, so no black bars. */
    private static String screenSize(Context context, int height) {
        float aspect = 16f / 9f;
        try {
            android.util.DisplayMetrics dm = new android.util.DisplayMetrics();
            ((android.view.WindowManager) context.getSystemService(Context.WINDOW_SERVICE)).getDefaultDisplay().getRealMetrics(dm);
            int lo = Math.min(dm.widthPixels, dm.heightPixels), hi = Math.max(dm.widthPixels, dm.heightPixels);
            if (lo > 0) aspect = Math.max(4f / 3f, Math.min(hi / (float) lo, 24f / 9f));
        } catch (Exception ignored) {}
        int width = Math.round(height * aspect / 8f) * 8;
        return width + "x" + height;
    }

    File gameRoot() { return gameRoot; }

    private int get(String key, int def) { return s.optInt(key, def); }

    private static int clamp(int v, int lo, int hi) { return Math.max(lo, Math.min(hi, v)); }

    private int defaultRes() {
        // 720p even on flagships: the game is CPU-bound under emulation, extra pixels only cost frames.
        switch (hw.tier) { case HIGH: case MID: return 1; default: return 0; }
    }

    private int defaultFps() {
        // 60 is the cap even on flagships: uncapped, the phone runs flat out and overheats.
        switch (hw.tier) { case HIGH: case MID: return 2; default: return 0; }
    }

    /**
     * The Vulkan driver this phone can really load. Every candidate goes through the engine's own
     * probe (it loads the driver and asks it for the GPU), so a Turnip build that does not know a
     * new Adreno is skipped instead of leaving the game without Vulkan (black screen).
     * pref: 0 = game driver (Banners-AIO Turnip v27), 1 = Qualcomm v819, 2 = the phone's own.
     * Only one Turnip is tried: Banners-AIO knows every Adreno up to the 8xx (A829 included). If even
     * it is refused, older builds would be too (their probe can still say yes and leave the game with
     * no Vulkan surface), so the phone's own driver is used. Same for v819.
     */
    static String pickDriver(Context ctx, boolean adreno, int pref) {
        if (!adreno || pref == 2) return "System";
        String id = pref == 1 ? "v819" : TURNIP_AIO;
        return driverWorks(ctx, id) ? id : "System";
    }

    /**
     * The id of the Wayland game driver (Banners-AIO, Wayland build) in the engine's store, importing
     * it from the APK the first time. Null when it cannot be installed (the engine then takes a
     * Wayland Turnip bundled in the Proton layer by GPU).
     */
    static String ensureWaylandDriver(Context ctx) {
        android.content.SharedPreferences p = ctx.getSharedPreferences(LauncherActivity.PREFS, Context.MODE_PRIVATE);
        com.winlator.star.contents.WaylandGameDriverManager m = new com.winlator.star.contents.WaylandGameDriverManager(ctx);
        String id = p.getString("waylandDriver_" + TURNIP_AIO, null);
        if (id != null && m.isInstalled(id)) return id;
        File tmp = new File(ctx.getCacheDir(), "turnip-aio27-wayland.zip");
        try {
            try (java.io.InputStream in = ctx.getAssets().open(WAYLAND_AIO_ASSET);
                 java.io.OutputStream out = new java.io.FileOutputStream(tmp)) {
                byte[] buf = new byte[1 << 16];
                for (int n; (n = in.read(buf)) > 0; ) out.write(buf, 0, n);
            }
            id = m.installDriver(android.net.Uri.fromFile(tmp), "turnip-aio27-wayland.zip");
            p.edit().putString("waylandDriver_" + TURNIP_AIO, id).apply();
            android.util.Log.i("LaunchConfig", "Wayland game driver installed: " + id);
            return id;
        } catch (Throwable t) {
            android.util.Log.w("LaunchConfig", "Wayland game driver install failed", t);
            return null;
        } finally {
            //noinspection ResultOfMethodCallIgnored
            tmp.delete();
        }
    }

    /** Engine probe, cached per driver and system build (it loads a whole driver). */
    static boolean driverWorks(Context ctx, String id) {
        android.content.SharedPreferences p = ctx.getSharedPreferences("driver_probe", Context.MODE_PRIVATE);
        String key = id + "@" + android.os.Build.FINGERPRINT;
        if (p.contains(key)) return p.getBoolean(key, false);
        boolean ok;
        try {
            ok = com.winlator.star.core.GPUInformation.isDriverSupported(id, ctx);
        } catch (Throwable t) {
            ok = false;
        }
        android.util.Log.i("LaunchConfig", "driver probe " + id + ": " + ok);
        p.edit().putBoolean(key, ok).apply();
        return ok;
    }

    /** Entry name of the installed x86_64 Proton (whole Wine under Box64), or null. */
    static String findProtonX86(Context context) {
        return findContentEntry(context, ContentProfile.ContentType.CONTENT_TYPE_PROTON, "x86_64");
    }

    /** Entry name of the installed bundled Proton, or null when it is not installed. */
    static String findProton(Context context) {
        return findContentEntry(context, ContentProfile.ContentType.CONTENT_TYPE_PROTON, RUNTIME_FAST_NEEDLE);
    }

    /** Entry name (the id containers store) of an installed content package whose name contains needle. */
    static String findContentEntry(Context context, ContentProfile.ContentType type, String needle) {
        try {
            ContentsManager cm = new ContentsManager(context);
            cm.syncContents();
            List<ContentProfile> list = cm.getProfiles(type);
            if (list == null) return null;
            for (ContentProfile p : list) {
                String entry = ContentsManager.getEntryName(p);
                // installed (its folder exists), not just listed
                if (p.verName.toLowerCase(Locale.ENGLISH).contains(needle) && cm.getProfileByEntryName(entry) != null) return entry;
            }
        } catch (Exception ignored) {}
        return null;
    }

    public JSONObject toContainerData() throws JSONException {
        JSONObject d = new JSONObject();
        d.put("name", "Mafia II");
        d.put("screenSize", screenSize);
        d.put("envVars", envVars);
        d.put("cpuList", cpuList);
        d.put("graphicsDriver", graphicsDriver);
        d.put("graphicsDriverConfig", graphicsDriverConfig);
        d.put("dxwrapper", dxwrapper);
        d.put("dxwrapperConfig", dxwrapperConfig);
        d.put("audioDriver", Container.DEFAULT_AUDIO_DRIVER);
        d.put("emulator", emulator);
        d.put("wincomponents", Container.DEFAULT_WINCOMPONENTS);
        d.put("drives", drives);
        d.put("showFPS", false);
        d.put("fullscreenStretched", true);
        d.put("startupSelection", Container.STARTUP_SELECTION_ESSENTIAL);
        d.put("box64Version", box64Version);
        d.put("box64Preset", box64Preset);
        d.put("fexcorePreset", fexPreset);
        d.put("wineVersion", runtime);
        d.put("lc_all", "ru_RU.UTF-8");
        d.put("primaryController", 1);
        return d;
    }

    /** Re-applies the current settings to an existing profile before each launch. */
    public void apply(Container c) {
        c.setScreenSize(screenSize);
        c.setEnvVars(envVars);
        c.setCPUList(cpuList);
        c.setGraphicsDriver(graphicsDriver);
        c.setGraphicsDriverConfig(graphicsDriverConfig);
        c.setDXWrapper(dxwrapper);
        c.setDXWrapperConfig(dxwrapperConfig);
        c.setEmulator(emulator);
        c.setFpsLimiterEnabled(fpsLimit > 0);
        if (fpsLimit > 0) c.setFpsLimiterValue(fpsLimit);
        c.setDrives(drives);
        c.setShowFPS(false);
        c.setBox64Preset(box64Preset);
        c.setFEXCorePreset(fexPreset);
        c.setStartupSelection(Container.STARTUP_SELECTION_ESSENTIAL);
        c.setDisplayBackend(wayland ? Container.DISPLAY_BACKEND_WAYLAND : Container.DISPLAY_BACKEND_X11);
        if (wayland) {
            String wd = ensureWaylandDriver(context);
            c.putExtra("waylandGameDriver", wd != null
                    ? Container.WAYLAND_GAME_DRIVER_IMPORTED_PREFIX + wd : Container.WAYLAND_GAME_DRIVER_AUTO);
        }
        c.saveData();
    }

    /** PhysX section of the support report: what the game folder ships and what each prefix has. */
    static String physxReport(File gameRoot, File homeParent) {
        StringBuilder sb = new StringBuilder();
        if (gameRoot != null) {
            File inst = PhysxSetup.findInstaller(gameRoot);
            sb.append("installer: ").append(inst != null ? inst.getAbsolutePath() : "none").append('\n');
            listPhysxFiles(gameRoot, gameRoot, 0, sb);
        }
        File[] homes = homeParent.listFiles();
        if (homes != null) for (File h : homes) {
            File driveC = new File(h, ".wine/drive_c");
            if (!driveC.isDirectory()) continue;
            sb.append(h.getName()).append(": installed=").append(PhysxSetup.installed(driveC));
            sb.append('\n');
        }
        return sb.toString();
    }

    private static void listPhysxFiles(File root, File dir, int depth, StringBuilder sb) {
        File[] list = dir.listFiles();
        if (list == null) return;
        for (File f : list) {
            String n = f.getName().toLowerCase(Locale.ROOT);
            if (f.isDirectory()) {
                if (depth < 3 && !n.equals("edit") && !n.equals("sds") && !n.startsWith("sds_"))
                    listPhysxFiles(root, f, depth + 1, sb);
            } else if (n.contains("physx") || n.contains("nxcooking") || n.startsWith("apex") || n.contains("cudart")
                    || n.equals("nxcharacter.dll") || n.endsWith(".msi") || n.equals("3rd")) {
                sb.append("  ").append(f.getAbsolutePath().substring(root.getAbsolutePath().length()))
                  .append(" (").append(f.length()).append(")\n");
            }
        }
    }

    /** The shortcut that XServerDisplayActivity reads. Paths use the engine's escaped form. */
    public String desktopEntry(Container c) {
        String exe = "D:\\\\\\\\pc\\\\\\\\mafia2.exe";
        String home = context.getFilesDir().getAbsolutePath() + "/imagefs/home/xuser";
        StringBuilder sb = new StringBuilder();
        sb.append("[Desktop Entry]\n")
          .append("Name=Mafia II\n")
          .append("Exec=env WINEPREFIX=\"").append(home).append("/.wine\" wine ").append(exe).append('\n')
          .append("Type=Application\n")
          .append("StartupNotify=true\n")
          .append("Path=").append(home).append("/.wine/dosdevices/d:/pc\n")
          .append("Icon=\n")
          .append("StartupWMClass=mafia2.exe\n\n")
          .append("[Extra Data]\n")
          .append("container_id=").append(c.id).append('\n')
          .append("controlsProfile=").append(LauncherActivity.PROFILE_FOOT).append('\n')
          .append("altControlsProfile=").append(LauncherActivity.PROFILE_CAR).append('\n')
          .append("disableXinput=0\n")
          .append("fpsLimiterEnabled=").append(fpsLimit > 0 ? 1 : 0).append('\n')
          .append("fpsLimiterValue=").append(fpsLimit > 0 ? fpsLimit : 60).append('\n')
          .append("forceFullscreen=1\n")
          .append("fullscreenStretched=1\n");
        if (get("sharp", 1) == 1 && !hw.vulkan11Only()) {
            sb.append("sharpnessEffect=CAS\nsharpnessLevel=60\nsharpnessDenoise=100\n");
        }
        return sb.toString();
    }

    /** Big/prime core detection from cpufreq. */
    static class CpuTopology {
        static String cpuList(int mode) {
            int n = Runtime.getRuntime().availableProcessors();
            long[] freq = new long[n];
            long max = 0;
            for (int i = 0; i < n; i++) {
                freq[i] = readLong("/sys/devices/system/cpu/cpu" + i + "/cpufreq/cpuinfo_max_freq");
                max = Math.max(max, freq[i]);
            }
            List<Integer> picked = new ArrayList<>();
            if (mode == 0 || max == 0) {
                for (int i = 0; i < n; i++) picked.add(i);
            } else {
                long min = Long.MAX_VALUE;
                for (long f : freq) if (f > 0) min = Math.min(min, f);
                for (int i = 0; i < n; i++) {
                    if (mode == 2 ? freq[i] == max : freq[i] > min) picked.add(i);
                }
                if (mode == 2 && picked.size() < 2) {     // a single prime core is too few for the game
                    picked.clear();
                    for (int i = 0; i < n; i++) if (freq[i] > min) picked.add(i);
                }
                if (picked.size() < 2) { picked.clear(); for (int i = 0; i < n; i++) picked.add(i); }
            }
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < picked.size(); i++) { if (i > 0) sb.append(','); sb.append(picked.get(i)); }
            return sb.toString();
        }

        private static long readLong(String path) {
            try (java.io.BufferedReader r = new java.io.BufferedReader(new java.io.FileReader(path))) {
                return Long.parseLong(r.readLine().trim());
            } catch (Exception e) {
                return 0;
            }
        }
    }
}
