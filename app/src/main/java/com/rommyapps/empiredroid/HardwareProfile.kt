package com.rommyapps.empiredroid

import android.app.ActivityManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import com.droiddeck.launcher.gpu.GpuInfo
import com.droiddeck.launcher.gpu.SystemVulkanDriver
import org.json.JSONObject

class HardwareProfile(context: Context) {
    enum class Vendor { ADRENO, MALI, XCLIPSE, POWERVR, OTHER }
    enum class Tier { LOW, MID, HIGH }

    val gpu: GpuInfo = GpuInfo.detect()
    val vendor: Vendor = when {
        gpu.family.name.startsWith("A") -> Vendor.ADRENO
        gpu.family.mali -> Vendor.MALI
        SystemVulkanDriver.isXclipse() -> Vendor.XCLIPSE
        gpu.family == GpuInfo.Family.POWERVR -> Vendor.POWERVR
        else -> Vendor.OTHER
    }
    val name: String = when (vendor) {
        Vendor.XCLIPSE -> "Samsung Xclipse"
        else -> gpu.displayName(context).replace("(TM)", "").trim()
    }
    val adrenoModel: Int = if (vendor == Vendor.ADRENO) gpu.model else 0
    val ramMb: Long = ActivityManager.MemoryInfo().also {
        (context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).getMemoryInfo(it)
    }.totalMem / (1024 * 1024)
    val cores: Int = Runtime.getRuntime().availableProcessors()
    val soc: String = (if (Build.VERSION.SDK_INT >= 31) Build.SOC_MODEL else "").takeIf { it.isNotBlank() && it != Build.UNKNOWN } ?: Build.HARDWARE
    val vulkan: String = vulkanVersion(context)
    val tier: Tier = computeTier()

    private fun computeTier(): Tier {
        val lowRam = ramMb < 5500
        return when (vendor) {
            Vendor.ADRENO -> when {
                gpu.family == GpuInfo.Family.A7XX_LOW -> Tier.LOW
                adrenoModel >= 730 -> if (lowRam) Tier.MID else Tier.HIGH
                adrenoModel >= 640 -> Tier.MID
                else -> Tier.LOW
            }
            Vendor.MALI -> when (gpu.family) {
                GpuInfo.Family.MALI_LATEST, GpuInfo.Family.MALI_G720 -> if (lowRam) Tier.MID else Tier.HIGH
                GpuInfo.Family.MALI_G610_G710, GpuInfo.Family.MALI_G615 -> Tier.MID
                else -> Tier.LOW
            }
            Vendor.XCLIPSE -> if (lowRam) Tier.MID else Tier.HIGH
            else -> Tier.LOW
        }
    }

    /** Driver choices the settings page offers for this GPU: the first is always DroidDeck's automatic pick. */
    fun driverChoices(): List<String> = when (vendor) {
        Vendor.ADRENO -> listOf(Lang.t("Авто (DD-Turnip)", "Auto (DD-Turnip)"), Lang.t("Встроенный Turnip", "Bundled Turnip"))
        Vendor.MALI -> listOf(Lang.t("Авто", "Auto"), "Venus", Lang.t("Мост", "Bridge"))
        else -> listOf(Lang.t("Системный", "System"))
    }

    fun toJson(): JSONObject = JSONObject()
        .put("gpu", name)
        .put("soc", soc)
        .put("vendor", vendor.name.lowercase())
        .put("family", gpu.family.label)
        .put("adreno", adrenoModel)
        .put("vulkan", vulkan)
        .put("ramGb", Math.round(ramMb / 1024.0))
        .put("cores", cores)
        .put("tier", tier.name.lowercase())
        .put("drivers", org.json.JSONArray(driverChoices()))
        .put("android", Build.VERSION.RELEASE)
        .put("model", Build.MANUFACTURER + " " + Build.MODEL)

    companion object {
        private fun vulkanVersion(context: Context): String {
            val v = context.packageManager.systemAvailableFeatures
                .filter { it.name == PackageManager.FEATURE_VULKAN_HARDWARE_VERSION }
                .maxOfOrNull { it.version } ?: 0
            return "${(v shr 22) and 0x7f}.${(v shr 12) and 0x3ff}"
        }
    }
}
