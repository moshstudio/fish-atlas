package com.mosstudio.fishatlas.data

enum class Water { Fresh, Salt, Brackish, Migratory }

enum class Pattern { Solid, Bands, Spots, Koi, Clown, Mottled, Silver }

enum class Tail { Forked, Lunate, Rounded, Emarginate, Double, Whip }

enum class Profile { Deep, Slim, Round, Eel, Flat, Ribbon, Tuna, BigHead }

data class Rgb(val r: Float, val g: Float, val b: Float)

data class Shape(
    val length: Float,
    val height: Float,
    val width: Float,
    val headBulk: Float = 1f,
    val dorsalFrom: Float,
    val dorsalTo: Float,
    val dorsalHeight: Float,
    val analFrom: Float,
    val analTo: Float,
    val analHeight: Float,
    val pectoral: Float,
    val pelvic: Float,
    val tail: Tail,
    val tailLength: Float,
    val tailSpan: Float,
    val profile: Profile,
    val adipose: Boolean = false,
    val barbels: Int = 0,
    val barbelLength: Float = 0.08f,
    val finlets: Boolean = false,
    val flat: Boolean = false,
    val eyeScale: Float = 1f,
    val eyesOnTop: Boolean = false,
    val pointedTail: Boolean = false,
    val depthRatio: Float = 0f,
    val widthRatio: Float = 0f,
    val headRatio: Float = 0.26f,
    val flatEyeSide: Float = 1f,
    val mouthType: Int = 0,
    val mouthRadius: Float = 0.28f,
    val lipThickness: Float = 0.02f,
    val dorsalRays: Int = 14,
    val analRays: Int = 9,
    val caudalRays: Int = 16,
    val pectoralRays: Int = 14,
    val pelvicRays: Int = 8,
    val finThickness: Float = 0.0015f,
)

data class FishSpecies(
    val id: String,
    val nameZh: String,
    val nameEn: String,
    val scientific: String,
    val familyZh: String,
    val familyEn: String,
    val water: Water,
    val lengthZh: String,
    val lengthEn: String,
    val dietZh: String,
    val dietEn: String,
    val rangeZh: String,
    val rangeEn: String,
    val summaryZh: String,
    val summaryEn: String,
    val traitsZh: List<String>,
    val traitsEn: List<String>,
    val dorsal: Rgb,
    val flank: Rgb,
    val belly: Rgb,
    val fin: Rgb,
    val accent: Rgb,
    val pattern: Pattern,
    val scaleCount: Float,
    val metal: Float,
    val shape: Shape,
    val scaleStyle: Int = 1,
    val scaleSize: Float = 0.035f,
)
