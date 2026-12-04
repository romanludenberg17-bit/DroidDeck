package com.rommyapps.empiredroid;

import android.app.ActivityManager;
import android.app.ApplicationExitInfo;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;
import android.os.Environment;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * Saves crash reports to Download/EmpireDroid-crash-*.txt so players (and we) can see why a launch died.
 * Java crashes are written immediately; native crashes and ANRs of any of the app's processes are
 * collected on the next start from ApplicationExitInfo (Android 11+). Both include the app's logcat.
 */
public final class CrashReporter {
    private static final String PREFS = "crash_reporter";

    private CrashReporter() {}

    public static void install(Context ctx) {
        final Context app = ctx.getApplicationContext();
        final Thread.UncaughtExceptionHandler prev = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler((t, e) -> {
            try {
                StringWriter sw = new StringWriter();
                e.printStackTrace(new PrintWriter(sw));
                write(app, "Java crash in thread " + t.getName() + "\n\n" + sw);
                // the exit-info pass would report this one again
                app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                        .putLong("last", System.currentTimeMillis()).commit();
            } catch (Throwable ignored) {}
            if (prev != null) prev.uncaughtException(t, e);
        });
    }

    /** Returns the path of a report about crashes since the last check, or null. */
    public static String collectExits(Context ctx) {
        if (Build.VERSION.SDK_INT < 30) return null;
        SharedPreferences p = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        long last = p.getLong("last", 0);
        long newest = last;
        StringBuilder sb = new StringBuilder();
        try {
            ActivityManager am = (ActivityManager) ctx.getSystemService(Context.ACTIVITY_SERVICE);
            List<ApplicationExitInfo> list = am.getHistoricalProcessExitReasons(null, 0, 10);
            for (ApplicationExitInfo info : list) {
                if (info.getTimestamp() <= last) continue;
                int r = info.getReason();
                if (r != ApplicationExitInfo.REASON_CRASH && r != ApplicationExitInfo.REASON_CRASH_NATIVE
                        && r != ApplicationExitInfo.REASON_ANR && r != ApplicationExitInfo.REASON_INITIALIZATION_FAILURE
                        && r != ApplicationExitInfo.REASON_SIGNALED && r != ApplicationExitInfo.REASON_LOW_MEMORY)
                    continue;
                newest = Math.max(newest, info.getTimestamp());
                sb.append("=== ").append(reasonName(r)).append(" · ").append(info.getProcessName())
                  .append(" · ").append(new Date(info.getTimestamp())).append('\n')
                  .append("status=").append(info.getStatus())
                  .append(" pss=").append(info.getPss() / 1024).append("MB rss=").append(info.getRss() / 1024).append("MB\n");
                if (info.getDescription() != null) sb.append(info.getDescription()).append('\n');
                try (InputStream in = info.getTraceInputStream()) {
                    if (in != null) {
                        sb.append("--- trace ---\n");
                        if (r == ApplicationExitInfo.REASON_CRASH_NATIVE) sb.append("(binary tombstone, ").append(in.available()).append(" bytes)\n");
                        else sb.append(readAll(in, 64 * 1024)).append('\n');
                    }
                } catch (Exception ignored) {}
                sb.append('\n');
            }
        } catch (Exception e) {
            return null;
        }
        if (sb.length() == 0) return null;
        p.edit().putLong("last", newest).apply();
        return write(ctx, sb.toString());
    }

    static String write(Context ctx, String body) {
        try {
            StringBuilder sb = new StringBuilder();
            sb.append("Empire Droid crash report\n")
              .append(Build.MANUFACTURER).append(' ').append(Build.MODEL).append(" (").append(Build.HARDWARE).append(")")
              .append(", Android ").append(Build.VERSION.RELEASE).append(" / API ").append(Build.VERSION.SDK_INT)
              .append(", page ").append(pageSize()).append('\n')
              .append(new Date()).append("\n\n")
              .append(body).append("\n\n--- logcat ---\n").append(logcat());
            File out = new File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                    "EmpireDroid-crash-" + new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(new Date()) + ".txt");
            try (FileOutputStream fos = new FileOutputStream(out)) {
                fos.write(sb.toString().getBytes(StandardCharsets.UTF_8));
            }
            return out.getAbsolutePath();
        } catch (Exception e) {
            return null;
        }
    }

    public static String logcat() {
        try {
            Process proc = Runtime.getRuntime().exec(new String[]{"logcat", "-d", "-v", "threadtime", "-t", "3000"});
            String s = readAll(proc.getInputStream(), 2 * 1024 * 1024);
            proc.destroy();
            return s;
        } catch (Exception e) {
            return "(logcat unavailable: " + e + ")";
        }
    }

    static String pageSize() {
        try {
            return String.valueOf(android.system.Os.sysconf(android.system.OsConstants._SC_PAGESIZE));
        } catch (Throwable t) {
            return "?";
        }
    }

    private static String readAll(InputStream in, int max) throws java.io.IOException {
        StringBuilder sb = new StringBuilder();
        BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
        String line;
        while ((line = r.readLine()) != null && sb.length() < max) sb.append(line).append('\n');
        return sb.toString();
    }

    private static String reasonName(int r) {
        switch (r) {
            case ApplicationExitInfo.REASON_CRASH: return "JAVA CRASH";
            case ApplicationExitInfo.REASON_CRASH_NATIVE: return "NATIVE CRASH";
            case ApplicationExitInfo.REASON_ANR: return "ANR";
            case ApplicationExitInfo.REASON_INITIALIZATION_FAILURE: return "INIT FAILURE";
            case ApplicationExitInfo.REASON_SIGNALED: return "SIGNALED";
            case ApplicationExitInfo.REASON_LOW_MEMORY: return "LOW MEMORY";
            default: return "EXIT " + r;
        }
    }
}
