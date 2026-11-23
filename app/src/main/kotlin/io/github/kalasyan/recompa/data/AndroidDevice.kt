package io.github.kalasyan.recompa.data

import android.app.ActivityManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import io.github.kalasyan.recompa.core.device.DeviceProfile
import kotlin.math.roundToInt

/** The device details a bug report can include; the player can leave them out. */
data class BugDevice(
    val device: String,
    val android: Int,
    val abi: String?,
    val soc: String?,
    val ramGb: Int?,
)

object AndroidDevice {
    /** Vulkan 1.1, the lowest version the current ports ask for. */
    private const val VULKAN_1_1 = 0x00401000

    fun profile(context: Context): DeviceProfile = DeviceProfile(
        supportedAbis = Build.SUPPORTED_ABIS.toList(),
        sdkInt = Build.VERSION.SDK_INT,
        hasVulkan = context.packageManager.hasSystemFeature(
            PackageManager.FEATURE_VULKAN_HARDWARE_VERSION,
            VULKAN_1_1,
        ),
    )

    /** Brand and model, for example "AYN Thor", without repeating the brand when the model has it. */
    fun modelName(): String {
        val brand = Build.MANUFACTURER.trim().replaceFirstChar { it.uppercase() }
        val model = Build.MODEL.trim()
        return if (model.startsWith(brand, ignoreCase = true)) model else "$brand $model"
    }

    /** Device data to send with a bug report (only if the player agrees). */
    fun bugInfo(context: Context, installedAbi: String? = null): BugDevice {
        val soc = (if (Build.VERSION.SDK_INT >= 31) Build.SOC_MODEL else Build.HARDWARE).trim()
        val memory = ActivityManager.MemoryInfo()
            .also { (context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).getMemoryInfo(it) }
        val ramGb = (memory.totalMem / (1024.0 * 1024 * 1024)).roundToInt().coerceAtLeast(1)
        return BugDevice(
            device = modelName(),
            android = Build.VERSION.SDK_INT,
            abi = installedAbi ?: Build.SUPPORTED_ABIS.firstOrNull(),
            soc = soc.takeIf { it.isNotEmpty() && !it.equals("unknown", ignoreCase = true) },
            ramGb = ramGb,
        )
    }

    /** Marketing version for an API level, for messages such as "Android 7.0 or newer". */
    fun versionName(sdk: Int): String = when (sdk) {
        21 -> "5.0"
        22 -> "5.1"
        23 -> "6.0"
        24 -> "7.0"
        25 -> "7.1"
        26 -> "8.0"
        27 -> "8.1"
        28 -> "9"
        29 -> "10"
        30 -> "11"
        31 -> "12"
        32 -> "12L"
        33 -> "13"
        34 -> "14"
        35 -> "15"
        36 -> "16"
        else -> "API $sdk"
    }
}
