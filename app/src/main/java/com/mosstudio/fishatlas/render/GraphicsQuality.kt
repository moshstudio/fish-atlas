package com.mosstudio.fishatlas.render

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import android.util.Log

/**
 * Picks a mesh LOD from device capacity, then may step down if frame time
 * stays above the budget. Session never steps back up automatically.
 *
 * Quality order (best → lightest): Max > Ultra > Extreme > High > Medium > Low
 */
enum class GraphicsTier {
    Low,
    Medium,
    High,
    Extreme,
    Ultra,
    Max,
}

object GraphicsQuality {
    private const val TAG = "GraphicsQuality"
    private const val MAX_RAM_GB = 7.5
    private const val ULTRA_RAM_GB = 6.0
    private const val EXTREME_RAM_GB = 5.0
    private const val HIGH_RAM_GB = 4.0
    private const val MED_RAM_GB = 2.8
    private const val SAMPLE_FRAMES = 75

    @Volatile
    private var tier: GraphicsTier = GraphicsTier.Medium

    @Volatile
    private var initialized = false

    private var gpuRefined = false
    private var sampleFrames = 0
    private var sampleMs = 0f
    private var cooldownFrames = 0

    fun init(context: Context) {
        if (initialized) return
        tier = detect(context.applicationContext)
        initialized = true
        Log.i(TAG, "tier=$tier emulator=${isEmulator()}")
    }

    fun current(): GraphicsTier = tier

    fun lowerThan(tier: GraphicsTier): List<GraphicsTier> =
        GraphicsTier.entries.take(tier.ordinal).asReversed()

    /** Optional bump after the GL context exists (GPU string is then trustworthy). */
    fun refineWithRenderer(glRenderer: String) {
        if (gpuRefined) return
        gpuRefined = true
        val gpu = glRenderer.lowercase()
        val next = when {
            gpu.contains("swiftshader") || gpu.contains("llvmpipe") || gpu.contains("softpipe") ->
                GraphicsTier.Low
            isFlagshipGpu(gpu) -> maxOf(tier, GraphicsTier.Ultra)
            isStrongGpu(gpu) -> maxOf(tier, GraphicsTier.Extreme)
            else -> tier
        }
        if (next != tier) {
            Log.i(TAG, "gpu refine $tier -> $next ($glRenderer)")
            tier = next
        } else {
            Log.i(TAG, "gpu=$glRenderer keep=$tier")
        }
    }

    /** Record one frame; returns true when the active LOD should be rebuilt lower. */
    fun onFrameMs(frameMs: Float): Boolean {
        if (cooldownFrames > 0) {
            cooldownFrames--
            return false
        }
        if (tier == GraphicsTier.Low) return false
        val budget = frameBudgetMs(tier)
        sampleFrames++
        sampleMs += frameMs
        if (sampleFrames < SAMPLE_FRAMES) return false
        val avg = sampleMs / sampleFrames
        sampleFrames = 0
        sampleMs = 0f
        if (avg <= budget) return false
        val next = lowerThan(tier).firstOrNull() ?: return false
        Log.i(TAG, "downgrade $tier -> $next (avgFrame=${"%.1f".format(avg)}ms)")
        tier = next
        cooldownFrames = 150
        return true
    }

    private fun frameBudgetMs(tier: GraphicsTier): Float = when (tier) {
        GraphicsTier.Max -> 18f
        GraphicsTier.Ultra -> 19f
        GraphicsTier.Extreme -> 20f
        GraphicsTier.High -> 22f
        GraphicsTier.Medium -> 28f
        GraphicsTier.Low -> 40f
    }

    private fun detect(context: Context): GraphicsTier {
        // Emulators are for reviewing look; start at the top unless GPU later forces down.
        if (isEmulator()) return GraphicsTier.Max
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        if (am.isLowRamDevice) return GraphicsTier.Low
        val info = ActivityManager.MemoryInfo()
        am.getMemoryInfo(info)
        val ramGb = info.totalMem / (1024.0 * 1024.0 * 1024.0)
        val memClass = am.largeMemoryClass
        val cores = Runtime.getRuntime().availableProcessors()
        return when {
            ramGb >= MAX_RAM_GB && memClass >= 384 && cores >= 8 -> GraphicsTier.Max
            ramGb >= ULTRA_RAM_GB && memClass >= 256 && cores >= 6 -> GraphicsTier.Ultra
            ramGb >= EXTREME_RAM_GB && memClass >= 256 -> GraphicsTier.Extreme
            ramGb >= HIGH_RAM_GB && memClass >= 192 -> GraphicsTier.High
            ramGb >= MED_RAM_GB && memClass >= 160 -> GraphicsTier.Medium
            else -> GraphicsTier.Low
        }
    }

    private fun isFlagshipGpu(gpu: String): Boolean {
        if (gpu.contains("adreno")) {
            val num = adrenoNumber(gpu)
            return num >= 730
        }
        if (gpu.contains("immortalis") || gpu.contains("xclipse")) return true
        if (gpu.contains("mali-g")) {
            val match = Regex("mali-g([0-9]{2,3})").find(gpu)
            val num = match?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 0
            return num >= 710
        }
        return gpu.contains("apple") || gpu.contains("nvidia")
    }

    private fun isStrongGpu(gpu: String): Boolean {
        if (gpu.contains("adreno")) return adrenoNumber(gpu) >= 610
        if (gpu.contains("mali")) {
            return gpu.contains("mali-g") || gpu.contains("immortalis")
        }
        return gpu.contains("apple") || gpu.contains("nvidia") || gpu.contains("xclipse")
    }

    private fun adrenoNumber(gpu: String): Int {
        val match = Regex("adreno[^0-9]*([0-9]{3,4})").find(gpu)
        return match?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 0
    }

    private fun isEmulator(): Boolean {
        val fingerprint = Build.FINGERPRINT
        return fingerprint.startsWith("generic") ||
            fingerprint.startsWith("unknown") ||
            Build.MODEL.contains("Emulator", ignoreCase = true) ||
            Build.MODEL.contains("Android SDK", ignoreCase = true) ||
            Build.MANUFACTURER.contains("Genymotion", ignoreCase = true) ||
            Build.HARDWARE.contains("ranchu") ||
            Build.HARDWARE.contains("goldfish") ||
            Build.PRODUCT.contains("sdk") ||
            Build.PRODUCT.contains("emulator") ||
            Build.BOARD.contains("nova")
    }
}
