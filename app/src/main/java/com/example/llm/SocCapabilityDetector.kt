package com.example.llm

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import java.io.File
import java.util.Locale

data class SocCapabilityProfile(
    val socLabel: String,
    val archAbi: String,
    val supportsDotProd: Boolean,
    val supportsI8mm: Boolean,
    val supportsSve: Boolean,
    val supportsFp16: Boolean,
    val supportsSme: Boolean,
    val isEmulator: Boolean,
    val cpuProfile: CpuTopologyProfile,
) {
    /**
     * KleidiAI benefits any 64-bit ARMv8.2+ device supporting DotProd/I8MM/SVE/SME,
     * and runs on baseline ARMv8-A via fallback NEON microkernels cleanly.
     */
    val supportsArmFastMatmul: Boolean
        get() = archAbi.contains("arm64", ignoreCase = true) ||
            archAbi.contains("aarch64", ignoreCase = true)

    val supportsKleidiaiByDefault: Boolean
        get() = supportsArmFastMatmul && !isEmulator

    fun activeOptimizationsSummary(
        kleidiaiEnabled: Boolean,
        adaptive120HzEnabled: Boolean = true,
    ): String {
        val isaList = buildList {
            if (supportsI8mm) add("I8MM")
            if (supportsDotProd) add("DotProd")
            if (supportsSve) add("SVE")
            if (supportsSme) add("SME")
            if (supportsFp16) add("FP16")
            if (isEmpty() && supportsArmFastMatmul) add("NEON")
        }.joinToString("+").ifEmpty { archAbi }

        val parts = buildList {
            if (kleidiaiEnabled && supportsArmFastMatmul) {
                add("KleidiAI ($isaList)")
            } else {
                add("NEON ($isaList)")
            }
            add("Vulkan + OpenCL GPU")
            add("mmap")
            if (adaptive120HzEnabled) add("60/120Hz")
        }
        return parts.joinToString(" · ")
    }

    fun detailedInfoText(
        kleidiaiEnabled: Boolean,
        nativeKleidiaiVerified: Boolean,
        runtimeActiveKleidiai: Boolean?,
        lastDiagnosticError: String?,
        adaptive120HzEnabled: Boolean = true,
        androidVulkanVersion: String? = null,
        nativeVulkanCompiled: Boolean = false,
        vulkanDeviceName: String = "",
    ): String = buildString {
        appendLine("SoC: $socLabel ($archAbi)")
        appendLine(
            "CPU Topology: ${cpuProfile.bigCoreCount} performance cores / ${cpuProfile.totalCores} total" +
                (cpuProfile.maxBigFreqMhz?.let { " @ up to $it MHz" } ?: "")
        )
        appendLine("ARM ISA Flags:")
        appendLine("• DotProd (asimddp): ${if (supportsDotProd) "Supported" else "Not reported"}")
        appendLine("• Int8 MatMul (i8mm): ${if (supportsI8mm) "Supported" else "Not reported"}")
        appendLine("• SVE / SME: ${if (supportsSve) "SVE " else ""}${if (supportsSme) "SME" else if (!supportsSve) "Not reported" else ""}")
        appendLine("• FP16 Vector: ${if (supportsFp16) "Supported" else "Not reported"}")
        appendLine()
        appendLine("Active Optimizations:")
        appendLine(
            "• GGUF (llama.cpp CPU): " + when {
                runtimeActiveKleidiai == true && nativeKleidiaiVerified ->
                    "Custom NDK KleidiAI ACTIVE (runtime HWCAP dispatch + weight repacking)"
                runtimeActiveKleidiai == false && kleidiaiEnabled ->
                    "Fell back to NEON" + (lastDiagnosticError?.let { " ($it)" } ?: " (reload or check diagnostic)")
                kleidiaiEnabled && nativeKleidiaiVerified ->
                    "Custom NDK KleidiAI ready (applies on GGUF model load)"
                kleidiaiEnabled ->
                    "KleidiAI unavailable: ${lastDiagnosticError ?: "Non-ARM64 ABI or backend uninitialized"}"
                else ->
                    "Standard baseline NEON selected"
            }
        )
        val vulkanStatus = when {
            isEmulator ->
                "Emulator detected (Vulkan GPU offload skipped; using CPU)"
            nativeVulkanCompiled && vulkanDeviceName.isNotBlank() ->
                "ggml-vulkan READY ($vulkanDeviceName${androidVulkanVersion?.let { " · $it" } ?: ""})"
            nativeVulkanCompiled ->
                "ggml-vulkan READY${androidVulkanVersion?.let { " ($it)" } ?: ""}"
            androidVulkanVersion != null ->
                "Device supports $androidVulkanVersion (native .so uses KleidiAI CPU fallback until rebuilt with GLSLC)"
            else ->
                "Not reported on this device"
        }
        appendLine("• GGUF (llama.cpp GPU): $vulkanStatus")
        appendLine(
            "• LiteRT-LM (GPU-Only): " + if (isEmulator) {
                "Emulator detected (no OpenCL GPU delegate; use GGUF on llama.cpp)"
            } else {
                "OpenCL GPU + persistent shader disk cache"
            }
        )
        append("• Storage & Display: Zero-copy mmap always ON; Adaptive 120Hz/60Hz ${if (adaptive120HzEnabled) "ON" else "OFF"}")
    }
}

object SocCapabilityDetector {

    val detectedProfile: SocCapabilityProfile by lazy { detect() }

    fun detect(): SocCapabilityProfile {
        val cpuInfo = runCatching {
            val f = File("/proc/cpuinfo")
            if (f.exists()) f.readText() else ""
        }.getOrDefault("")
        val parsed = parseCpuInfoFeatures(cpuInfo)
        val abis = runCatching { Build.SUPPORTED_ABIS?.firstOrNull() }.getOrNull().orEmpty()
        val socModel = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                Build.SOC_MODEL?.takeIf { it.isNotBlank() && it != Build.UNKNOWN }
            } else {
                null
            }
        }.getOrNull()
        val fallbackHw = runCatching { Build.HARDWARE.orEmpty().ifBlank { Build.BOARD.orEmpty() } }.getOrDefault("")
        val socLabel = socModel ?: fallbackHw.ifBlank { "Android SoC" }

        val profile = SocCapabilityProfile(
            socLabel = socLabel,
            archAbi = abis.ifBlank { System.getProperty("os.arch").orEmpty() },
            supportsDotProd = parsed.supportsDotProd,
            supportsI8mm = parsed.supportsI8mm,
            supportsSve = parsed.supportsSve,
            supportsFp16 = parsed.supportsFp16,
            supportsSme = parsed.supportsSme,
            isEmulator = runCatching { LiteRtGpuEnvironment.isEmulator() }.getOrDefault(false),
            cpuProfile = CpuTopologyHelper.detectedProfile,
        )

        TechnicalLogManager.info(
            category = TechnicalLogCategory.NATIVE,
            tag = "SoC",
            message = "Detected ${profile.socLabel} (${profile.archAbi}), ${profile.cpuProfile.bigCoreCount}/${profile.cpuProfile.totalCores} big cores",
            details = "DotProd=${profile.supportsDotProd}, I8MM=${profile.supportsI8mm}, SVE=${profile.supportsSve}, SME=${profile.supportsSme}, FP16=${profile.supportsFp16}, Emulator=${profile.isEmulator}",
        )

        return profile
    }

    data class ParsedCpuFeatures(
        val supportsDotProd: Boolean,
        val supportsI8mm: Boolean,
        val supportsSve: Boolean,
        val supportsFp16: Boolean,
        val supportsSme: Boolean,
    )

    fun parseCpuInfoFeatures(cpuInfoText: String): ParsedCpuFeatures {
        val tokens = cpuInfoText
            .lineSequence()
            .filter { it.trimStart().startsWith("Features", ignoreCase = true) }
            .flatMap { line ->
                line.substringAfter(':', "").trim()
                    .lowercase(Locale.ROOT)
                    .split(Regex("\\s+"))
                    .asSequence()
            }
            .toSet()

        return ParsedCpuFeatures(
            supportsDotProd = "asimddp" in tokens || "dotprod" in tokens,
            supportsI8mm = "i8mm" in tokens,
            supportsSve = "sve" in tokens || "sve2" in tokens,
            supportsFp16 = "fphp" in tokens || "asimdhp" in tokens,
            supportsSme = "sme" in tokens || "sme2" in tokens,
        )
    }

    fun queryAndroidVulkanVersion(context: Context): String? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) return null
        return runCatching {
            val features = context.packageManager.systemAvailableFeatures
            val vulkanFeature = features.firstOrNull {
                it.name == PackageManager.FEATURE_VULKAN_HARDWARE_VERSION
            } ?: return@runCatching null
            val v = vulkanFeature.version
            val major = (v shr 22) and 0x3FF
            val minor = (v shr 12) and 0x3FF
            val patch = v and 0xFFF
            "Vulkan $major.$minor.$patch"
        }.getOrNull()
    }
}
