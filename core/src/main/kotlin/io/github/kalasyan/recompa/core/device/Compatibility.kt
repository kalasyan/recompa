package io.github.kalasyan.recompa.core.device

import io.github.kalasyan.recompa.core.catalog.Port
import io.github.kalasyan.recompa.core.catalog.Requirements

/** What Recompa knows about the device it runs on. */
data class DeviceProfile(
    val supportedAbis: List<String>,
    val sdkInt: Int,
    val hasVulkan: Boolean,
)

sealed interface CompatibilityIssue {
    data class UnsupportedAbi(val required: List<String>) : CompatibilityIssue
    data class AndroidTooOld(val requiredSdk: Int) : CompatibilityIssue
    data object NoVulkan : CompatibilityIssue
}

object Compatibility {
    /** Empty when the device meets every requirement. */
    fun check(requirements: Requirements, device: DeviceProfile): List<CompatibilityIssue> =
        check(requirements, device, emptySet())

    /**
     * Like [check], accepting as well the [extraAbis] the port's releases have APKs for (the
     * architectures published as variants). An empty `requirements.abi` still runs anywhere.
     */
    fun check(
        requirements: Requirements,
        device: DeviceProfile,
        extraAbis: Set<String>,
    ): List<CompatibilityIssue> = buildList {
        // An empty list means the APK has no native code, so any ABI runs it.
        if (requirements.abi.isNotEmpty()) {
            val accepted = requirements.abi + extraAbis.filter { it !in requirements.abi }.sorted()
            if (accepted.none { it in device.supportedAbis }) {
                add(CompatibilityIssue.UnsupportedAbi(accepted))
            }
        }
        if (device.sdkInt < requirements.minSdk) {
            add(CompatibilityIssue.AndroidTooOld(requirements.minSdk))
        }
        if (requirements.vulkan && !device.hasVulkan) {
            add(CompatibilityIssue.NoVulkan)
        }
    }

    /** [check] for a whole port: its requirements plus the ABIs its releases publish for any fork. */
    fun check(port: Port, device: DeviceProfile): List<CompatibilityIssue> {
        val published = port.forks.mapNotNull { it.release }
            .flatMap { AbiChoice.supportedAbis(it).orEmpty() }
            .toSet()
        return check(port.requirements, device, published)
    }
}
