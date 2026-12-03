package com.mosstudio.fishatlas.render

/**
 * Real meshes shipped in assets. Species absent from this map keep the
 * procedural body. ffish.asia scans ship six LODs; Polyy models stay single-file.
 */
data class SpecimenAsset(
    val path: String,
    /** 1 keeps the mesh head toward +X. -1 flips species whose source file faces the other way. */
    val headSign: Float = 1f,
)

object SpecimenModels {
    private val ffish = setOf(
        "carp", "crucian", "flounder", "catfish", "eel", "bass",
        "mandarin", "croaker", "hairtail", "salmon", "tuna",
    )

    fun assetFor(speciesId: String, tier: GraphicsTier = GraphicsQuality.current()): SpecimenAsset? {
        val headSign = if (speciesId == "goldfish") -1f else 1f
        return when (speciesId) {
            in ffish -> SpecimenAsset(ffishPath(speciesId, tier), headSign)
            "koi", "clown", "goldfish" -> SpecimenAsset("models/$speciesId.glb", headSign)
            else -> null
        }
    }

    private fun ffishPath(speciesId: String, tier: GraphicsTier): String {
        val folder = when (tier) {
            GraphicsTier.Max -> "max"
            GraphicsTier.Ultra -> "ultra"
            GraphicsTier.Extreme -> "extreme"
            GraphicsTier.High -> "high"
            GraphicsTier.Medium -> "med"
            GraphicsTier.Low -> "low"
        }
        return "models/lod/$folder/$speciesId.glb"
    }
}
