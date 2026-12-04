package com.rommyapps.empiredroid;

import android.app.ActivityManager;
import android.content.Context;
import android.content.pm.FeatureInfo;
import android.content.pm.PackageManager;
import android.os.Build;

import com.winlator.star.core.GPUInformation;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.util.Locale;

/** Detects the phone's hardware once and derives a launch tier from it. */
public class HardwareProfile {
    public enum Vendor { ADRENO, MALI, XCLIPSE, POWERVR, OTHER }
    public enum Tier { LOW, MID, HIGH }

    public final String gpu;
    public final String soc;
    public final Vendor vendor;
    public final int adrenoModel;
    public final int vulkanMajor, vulkanMinor;
    public final long ramMb;
    public final int cores;
    public final Tier tier;

    public HardwareProfile(Context context) {
        String renderer = "";
        try { renderer = GPUInformation.getRenderer(null, context); } catch (Throwable ignored) {}
        if (renderer == null) renderer = "";
        gpu = renderer.trim();
        String lower = gpu.toLowerCase(Locale.ENGLISH);

        if (lower.contains("adreno") || lower.contains("turnip")) vendor = Vendor.ADRENO;
        else if (lower.contains("mali") || lower.contains("immortalis")) vendor = Vendor.MALI;
        else if (lower.contains("xclipse") || lower.contains("samsung")) vendor = Vendor.XCLIPSE;
        else if (lower.contains("powervr")) vendor = Vendor.POWERVR;
        else vendor = Vendor.OTHER;

        int model = 0;
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("(\\d{3})").matcher(lower);
        if (vendor == Vendor.ADRENO && m.find()) model = Integer.parseInt(m.group(1));
        adrenoModel = model;

        int vk = vulkanVersion(context);
        vulkanMajor = (vk >> 22) & 0x7f;
        vulkanMinor = (vk >> 12) & 0x3ff;

        ActivityManager am = (ActivityManager) context.getSystemService(Context.ACTIVITY_SERVICE);
        ActivityManager.MemoryInfo mi = new ActivityManager.MemoryInfo();
        am.getMemoryInfo(mi);
        ramMb = mi.totalMem / (1024 * 1024);
        cores = Runtime.getRuntime().availableProcessors();

        String s = Build.VERSION.SDK_INT >= 31 ? Build.SOC_MODEL : "";
        if (s == null || s.isEmpty() || s.equalsIgnoreCase("unknown")) s = Build.HARDWARE;
        soc = s;

        tier = computeTier();
    }

    private static int vulkanVersion(Context context) {
        PackageManager pm = context.getPackageManager();
        int best = 0;
        FeatureInfo[] features = pm.getSystemAvailableFeatures();
        if (features != null) {
            for (FeatureInfo f : features) {
                if (PackageManager.FEATURE_VULKAN_HARDWARE_VERSION.equals(f.name)) best = Math.max(best, f.version);
            }
        }
        return best;
    }

    private Tier computeTier() {
        boolean lowRam = ramMb < 5500;
        switch (vendor) {
            case ADRENO:
                if (adrenoModel >= 730) return lowRam ? Tier.MID : Tier.HIGH;
                if (adrenoModel >= 640) return Tier.MID;
                return Tier.LOW;
            case MALI: {
                String g = gpu.toLowerCase(Locale.ENGLISH);
                if (g.contains("immortalis") || g.matches(".*g7[1-9]\\d.*")) return lowRam ? Tier.MID : Tier.HIGH;
                if (g.matches(".*g7[0-9].*") || g.matches(".*g6[1-9]\\d.*")) return Tier.MID;
                return Tier.LOW; // G57, G52, G68 and older
            }
            case XCLIPSE:
                return lowRam ? Tier.MID : Tier.HIGH;
            default:
                return Tier.LOW;
        }
    }

    public boolean isAdreno() { return vendor == Vendor.ADRENO; }

    public boolean vulkan11Only() { return vulkanMajor == 1 && vulkanMinor < 3 && vulkanMajor > 0; }

    /** A device can load the custom game drivers only on Adreno and Android 9+. */
    /** Turnip builds we ship cover Adreno 6xx/7xx, plus the A8xx Turnip for Adreno 8xx (8 Elite and newer). */
    public boolean supportsGameDriver() { return isAdreno() && adrenoModel >= 600 && adrenoModel < 900 && Build.VERSION.SDK_INT >= 28; }

    public boolean isAdreno8xx() { return isAdreno() && adrenoModel >= 800 && adrenoModel < 900; }

    public static boolean hasAllFilesAccess() {
        if (Build.VERSION.SDK_INT >= 30) return android.os.Environment.isExternalStorageManager();
        return new File("/storage/emulated/0").canRead();
    }

    public JSONObject toJson() {
        JSONObject o = new JSONObject();
        try {
            o.put("gpu", gpu.isEmpty() ? "Видеочип" : gpu.replace("Turnip ", "").replace("(TM)", "").trim());
            o.put("soc", soc);
            o.put("vendor", vendor.name().toLowerCase(Locale.ENGLISH));
            o.put("adreno", adrenoModel);
            o.put("vulkan", vulkanMajor + "." + vulkanMinor);
            o.put("ramGb", Math.round(ramMb / 1024.0));
            o.put("cores", cores);
            o.put("tier", tier.name().toLowerCase(Locale.ENGLISH));
            o.put("gameDriver", supportsGameDriver());
            o.put("a8xx", isAdreno8xx());
            o.put("android", Build.VERSION.RELEASE);
            o.put("model", Build.MANUFACTURER + " " + Build.MODEL);
        } catch (JSONException ignored) {}
        return o;
    }
}
