package com.mosstudio.fishatlas.render

import com.mosstudio.fishatlas.data.FishSpecies
import com.mosstudio.fishatlas.data.Profile
import com.mosstudio.fishatlas.data.Shape
import com.mosstudio.fishatlas.data.Tail
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

data class FishMesh(
    val vertices: FloatArray,
    val bodyIndices: IntArray,
    val finIndices: IntArray,
)

private const val STRIDE = 9

fun buildFishMesh(species: FishSpecies): FishMesh {
    val shape = species.shape
    val builder = MeshBuilder()
    val slices = 72
    val radial = 28
    val grid = Array(slices + 1) { IntArray(radial) }

    fun xOf(t: Float) = (t - 0.5f) * shape.length

    fun taper(t: Float): Float {
        if (!shape.pointedTail) return 1f
        return smoothstep(0f, 0.45f, t).coerceAtLeast(0.015f)
    }

    fun envelopeExtents(t: Float): Pair<Float, Float> {
        if (shape.flat) {
            val ox = (t - 0.5f) * 2f
            val disk = sqrt((1f - ox * ox).coerceAtLeast(0f))
            // Side camera sits on +Z (yaw = 90°) and sees the XY plane.
            // Outline of the disk is that plane; thickness stays the small
            // height term, now along Z so the broad face points at ±Z.
            val outline = shape.width * disk
            val thickness = shape.height * (0.42f + 0.58f * disk)
            return outline to thickness
        }
        val heightKeys = when (shape.profile) {
            Profile.Round -> ROUND_H
            Profile.Eel, Profile.Ribbon -> EEL_H
            Profile.Tuna -> TUNA_H
            else -> BODY_H
        }
        var heightEnv = sample(ENV_T, heightKeys, t) * taper(t)
        var widthEnv = sample(ENV_T, BODY_W, t) * taper(t)
        val head = smoothstep(0.58f, 0.88f, t)
        val bulk = 1f + (shape.headBulk - 1f) * head
        if (shape.headBulk > 1.2f) {
            val crown = smoothstep(0.62f, 0.8f, t) * (1f - smoothstep(0.9f, 1f, t))
            heightEnv = max(heightEnv, 0.95f * shape.headBulk * crown)
            widthEnv = max(widthEnv, 0.9f * shape.headBulk * crown)
        }
        return shape.height * heightEnv * bulk to shape.width * widthEnv * bulk
    }

    var maxHalfHeight = 0f
    var maxHalfWidth = 0f
    for (i in 0..256) {
        val (h, w) = envelopeExtents(i / 256f)
        if (h > maxHalfHeight) maxHalfHeight = h
        if (w > maxHalfWidth) maxHalfWidth = w
    }

    var heightScale = 1f
    var widthScale = 1f
    if (shape.depthRatio > 0f && maxHalfHeight > 1e-8f) {
        heightScale = shape.depthRatio * shape.length / (2f * maxHalfHeight)
        maxHalfHeight *= heightScale
    }
    if (shape.widthRatio > 0f && maxHalfWidth > 1e-8f) {
        widthScale = shape.widthRatio * maxHalfHeight / maxHalfWidth
        maxHalfWidth *= widthScale
    }

    val peduncleRatio = when (shape.tail) {
        Tail.Forked, Tail.Lunate -> 0.20f
        Tail.Emarginate -> 0.30f
        Tail.Rounded -> 0.34f
        Tail.Double -> 0.30f
        Tail.Whip -> 0.10f
    }

    fun halfExtents(t: Float): Pair<Float, Float> {
        var (halfH, halfW) = envelopeExtents(t)
        halfH *= heightScale
        halfW *= widthScale
        if (!shape.flat) {
            val pedTarget = peduncleRatio * maxHalfHeight
            // u ∈ [0, 0.06] held at peduncle; smoothstep into body over (0.06, 0.09].
            val blend = smoothstep(0.06f, 0.09f, t)
            halfH = lerp(pedTarget, halfH, blend)
            val shoulderU = 1f - shape.headRatio
            val sigma = (0.045f * shape.headRatio + 0.012f).coerceAtLeast(0.01f)
            val dip = 1f - 0.04f * exp(-0.5f * ((t - shoulderU) / sigma).pow(2))
            halfH *= dip
        }
        return halfH to halfW
    }

    val mouthFrame = mouthFrame(shape, ::xOf, ::halfExtents)

    for (i in 0..slices) {
        val t = sampleU(i / slices.toFloat(), shape.headRatio)
        val (halfH, halfW) = halfExtents(t)
        val x = xOf(t)
        for (j in 0 until radial) {
            val angle = j.toFloat() / radial * (PI.toFloat() * 2f)
            val v = j.toFloat() / radial
            if (i == slices) {
                val rim = mouthRimPoint(mouthFrame, angle)
                grid[i][j] = builder.add(rim[0], rim[1], rim[2], 1f, v, 0f)
            } else {
                val (y, z) = crossSection(angle, halfH, halfW, shape.widthRatio)
                grid[i][j] = builder.add(x, y, z, t, v, 0f)
            }
        }
    }

    val seam = IntArray(slices + 1)
    for (i in 0..slices) {
        val t = sampleU(i / slices.toFloat(), shape.headRatio)
        if (i == slices) {
            val rim = mouthRimPoint(mouthFrame, 0f)
            seam[i] = builder.add(rim[0], rim[1], rim[2], 1f, 1f, 0f)
        } else {
            val (_, halfW) = halfExtents(t)
            seam[i] = builder.add(xOf(t), 0f, halfW, t, 1f, 0f)
        }
    }

    for (i in 0 until slices) {
        for (j in 0 until radial - 1) {
            val a = grid[i][j]
            val towardHead = grid[i + 1][j]
            val nextAngle = grid[i][j + 1]
            val both = grid[i + 1][j + 1]
            builder.tri(fins = false, a, towardHead, nextAngle)
            builder.tri(fins = false, nextAngle, towardHead, both)
        }
        val last = radial - 1
        builder.tri(fins = false, grid[i][last], grid[i + 1][last], seam[i])
        builder.tri(fins = false, seam[i], grid[i + 1][last], seam[i + 1])
    }

    val tailCap = builder.add(xOf(0f) - shape.length * 0.02f, 0f, 0f, 0f, 0.5f, 0f)
    for (j in 0 until radial - 1) {
        builder.tri(fins = false, tailCap, grid[0][j], grid[0][j + 1])
    }
    builder.tri(fins = false, tailCap, grid[0][radial - 1], seam[0])

    addMouthInterior(builder, shape, mouthFrame, grid[slices], seam[slices], radial)

    val softMedian = shape.profile == Profile.Tuna || shape.profile == Profile.Deep
    if (shape.flat) {
        addFringe(builder, shape, ::xOf, ::halfExtents)
    } else {
        addMedianFin(
            builder, shape, ::xOf, ::halfExtents,
            shape.dorsalFrom, shape.dorsalTo, shape.dorsalHeight,
            ventral = false, rays = shape.dorsalRays, softOnly = softMedian,
        )
        addMedianFin(
            builder, shape, ::xOf, ::halfExtents,
            shape.analFrom, shape.analTo, shape.analHeight * 0.65f,
            ventral = true, rays = shape.analRays, softOnly = softMedian,
        )
        if (shape.adipose) {
            addMedianFin(
                builder, shape, ::xOf, ::halfExtents,
                0.16f, 0.30f, shape.height * 0.45f,
                ventral = false, rays = 3, softOnly = true,
            )
        }
        if (shape.finlets) {
            for (i in 0 until 7) {
                val t = 0.30f - i * 0.03f
                addFinlet(builder, shape, ::xOf, ::halfExtents, t, 1f, shape.height * 0.28f)
                addFinlet(builder, shape, ::xOf, ::halfExtents, t, -1f, shape.height * 0.22f)
            }
        }
    }

    addTail(builder, shape, ::xOf, ::halfExtents)
    if (shape.pectoral > 0.01f) {
        addPairedFin(builder, shape, ::xOf, ::halfExtents, side = 1f, pectoral = true)
        addPairedFin(builder, shape, ::xOf, ::halfExtents, side = -1f, pectoral = true)
    }
    if (shape.pelvic > 0.01f && !shape.flat) {
        addPairedFin(builder, shape, ::xOf, ::halfExtents, side = 1f, pectoral = false)
        addPairedFin(builder, shape, ::xOf, ::halfExtents, side = -1f, pectoral = false)
    }
    if (shape.barbels > 0) {
        addBarbels(builder, shape, ::xOf, ::halfExtents)
    }

    val preNormals = builder.snapshotNormals()
    val operculumVerts = applyOperculum(builder, shape)
    builder.recomputeNormals()
    lastOperculumNormalDeltaDeg = builder.maxNormalDeltaDegrees(preNormals, operculumVerts)
    val snappedEyes = applyEyeSocketsAndNostrils(builder, shape, ::xOf, ::halfExtents)
    builder.recomputeNormals()
    addEyes(builder, shape, snappedEyes)

    return builder.finish()
}

/** Last operculum-band normal delta in degrees after recompute (acceptance probe). */
internal var lastOperculumNormalDeltaDeg: Float = 0f
/** Per-eye sclera→body distance / R_eye (acceptance probe). */
internal var lastEyeEmbedDistOverR: FloatArray = floatArrayOf()
/** Per-eye R_eye / length (acceptance probe). */
internal var lastEyeRadiusOverLength: FloatArray = floatArrayOf()

private fun addMedianFin(
    builder: MeshBuilder,
    shape: Shape,
    xOf: (Float) -> Float,
    extents: (Float) -> Pair<Float, Float>,
    from: Float,
    to: Float,
    height: Float,
    ventral: Boolean,
    rays: Int,
    softOnly: Boolean,
) {
    if (height <= 0.004f || from == to || rays < 1) return
    val sign = if (ventral) -1f else 1f
    val stripW = shape.finThickness * 20f * shape.length
    val thick = shape.finThickness * shape.length
    val faceN = floatArrayOf(0f, 0f, 1f)
    val spineEnd = if (softOnly) -1f else 0.32f

    fun root(s: Float): FloatArray {
        val u = from + (to - from) * s
        val (halfH, halfW) = extents(u)
        val angle = sign * (PI.toFloat() * 0.5f)
        val (y, z) = crossSection(angle, halfH, halfW, shape.widthRatio)
        return snapToBody(builder, xOf(u), y, z)
    }

    fun dirAt(s: Float): FloatArray {
        val tilt = if (ventral) {
            // Anal: lean forward (toward head / +X), 8–14°.
            (8f + 6f * s) * PI.toFloat() / 180f
        } else {
            (10f + 10f * s) * PI.toFloat() / 180f
        }
        val dx = if (ventral) sin(tilt) * 0.55f - 0.08f else -sin(tilt)
        val dy = sign * cos(tilt * 0.35f)
        val dz = (s - 0.5f) * 0.22f
        return floatArrayOf(dx, dy, dz)
    }

    fun lenAt(s: Float): Float {
        val overall = sin(s * PI.toFloat()).coerceAtLeast(0f)
        val a = sin((s * 3f).coerceIn(0f, 1f) * PI.toFloat()).coerceAtLeast(0f)
        val b = sin(((s - 0.33f) * 3f).coerceIn(0f, 1f) * PI.toFloat()).coerceAtLeast(0f)
        val c = sin(((s - 0.66f) * 3f).coerceIn(0f, 1f) * PI.toFloat()).coerceAtLeast(0f)
        val triple = max(a, max(b, c))
        return height * (0.62f * overall + 0.38f * overall * (0.55f + 0.45f * triple))
    }

    fun normalAt(s: Float): FloatArray {
        val u = from + (to - from) * s
        val (halfH, halfW) = extents(u)
        val angle = sign * (PI.toFloat() * 0.5f)
        val (y, z) = crossSection(angle, halfH, halfW, shape.widthRatio)
        val len = sqrt(y * y + z * z).coerceAtLeast(1e-5f)
        return floatArrayOf(0f, y / len, z / len)
    }

    fun bodyU(s: Float) = from + (to - from) * s

    fun widthScale(s: Float): Float {
        if (s <= spineEnd) return 1.6f
        return 1f
    }

    fun tipTaper(s: Float): Float {
        if (s <= spineEnd) return 0.22f
        return 0.55f
    }

    buildFin(
        builder, rays, ::root, ::dirAt, ::lenAt, ::normalAt, faceN, ::bodyU,
        partKind = 1f, width = stripW, thickness = thick,
        widthScaleAt = ::widthScale, tipTaperAt = ::tipTaper,
    )
}

private fun addFinlet(
    builder: MeshBuilder,
    shape: Shape,
    xOf: (Float) -> Float,
    extents: (Float) -> Pair<Float, Float>,
    t: Float,
    direction: Float,
    height: Float,
) {
    val stripW = shape.finThickness * 20f * shape.length
    val thick = shape.finThickness * shape.length
    val sign = if (direction >= 0f) 1f else -1f
    fun root(@Suppress("UNUSED_PARAMETER") s: Float): FloatArray {
        val (halfH, halfW) = extents(t)
        val angle = sign * (PI.toFloat() * 0.5f)
        val (y, z) = crossSection(angle, halfH, halfW, shape.widthRatio)
        return snapToBody(builder, xOf(t), y, z)
    }
    fun dirAt(@Suppress("UNUSED_PARAMETER") s: Float) = floatArrayOf(-0.25f, sign, 0f)
    fun lenAt(@Suppress("UNUSED_PARAMETER") s: Float) = height
    fun normalAt(@Suppress("UNUSED_PARAMETER") s: Float) = floatArrayOf(0f, sign, 0f)
    fun bodyU(@Suppress("UNUSED_PARAMETER") s: Float) = t
    buildFin(
        builder, 1, ::root, ::dirAt, ::lenAt, ::normalAt, floatArrayOf(0f, 0f, 1f), ::bodyU,
        partKind = 1f, width = stripW, thickness = thick,
    )
}

private fun addFringe(
    builder: MeshBuilder,
    shape: Shape,
    xOf: (Float) -> Float,
    extents: (Float) -> Pair<Float, Float>,
) {
    val steps = 24
    for (edge in floatArrayOf(1f, -1f)) {
        var previousBase = -1
        var previousTip = -1
        for (step in 0..steps) {
            val u = step / steps.toFloat()
            val t = lerp(0.05f, 0.95f, u)
            val x = xOf(t)
            val y = edge * extents(t).first
            val z = extents(t).second * 0.2f
            val reach = (0.04f + 0.035f * sin(u * PI.toFloat())) * (shape.width / 0.48f).coerceIn(0.7f, 1.4f)
            val base = builder.add(x, y, z, t, 0f, 1f, 0f, 0f, 1f, lockNormal = true)
            val tip = builder.add(x, y + edge * reach, z, t, 1f, 1f, 0f, 0f, 1f, lockNormal = true)
            if (previousBase >= 0) {
                builder.tri(fins = true, previousBase, base, previousTip)
                builder.tri(fins = true, previousTip, base, tip)
            }
            previousBase = base
            previousTip = tip
        }
    }
}

private fun addTail(
    builder: MeshBuilder,
    shape: Shape,
    xOf: (Float) -> Float,
    extents: (Float) -> Pair<Float, Float>,
) {
    if (shape.tail == Tail.Whip || shape.tailLength <= 0.01f) {
        addCaudalLobe(
            builder, shape, xOf, extents,
            yFrom = -extents(0.02f).first * 0.5f,
            yTo = extents(0.02f).first * 0.85f,
            rays = max(3, shape.caudalRays / 3),
            notch = 0.85f,
            lobeSign = 0f,
            lengthScale = (shape.length * 0.18f) / shape.tailLength.coerceAtLeast(1e-4f),
            openZ = 0.02f * shape.tailSpan,
        )
        return
    }
    when (shape.tail) {
        Tail.Rounded -> addFan(builder, shape, xOf, extents, zBias = 0f, scale = 1f)
        Tail.Double -> {
            val offset = extents(0.2f).second * 0.55f + 0.03f
            addFan(builder, shape, xOf, extents, zBias = offset, scale = 1f)
            addFan(builder, shape, xOf, extents, zBias = -offset, scale = 1f)
        }
        Tail.Lunate -> addFork(builder, shape, xOf, extents, notch = 0.22f)
        Tail.Emarginate -> addFork(builder, shape, xOf, extents, notch = 0.78f)
        Tail.Forked -> addFork(builder, shape, xOf, extents, notch = 0.5f)
        Tail.Whip -> Unit
    }
}

private fun addFork(
    builder: MeshBuilder,
    shape: Shape,
    xOf: (Float) -> Float,
    extents: (Float) -> Pair<Float, Float>,
    notch: Float,
) {
    val peduncle = extents(0.05f).first * 0.45f
    val openZ = 0.06f * shape.tailSpan
    val upperRays = max(2, shape.caudalRays / 2)
    val lowerRays = max(2, shape.caudalRays - upperRays)
    addCaudalLobe(
        builder, shape, xOf, extents,
        yFrom = peduncle * 0.12f, yTo = peduncle,
        rays = upperRays, notch = notch, lobeSign = 1f, lengthScale = 1f, openZ = openZ,
    )
    addCaudalLobe(
        builder, shape, xOf, extents,
        yFrom = -peduncle, yTo = -peduncle * 0.12f,
        rays = lowerRays, notch = notch, lobeSign = -1f, lengthScale = 1f, openZ = openZ,
    )
}

private fun addCaudalLobe(
    builder: MeshBuilder,
    shape: Shape,
    xOf: (Float) -> Float,
    extents: (Float) -> Pair<Float, Float>,
    yFrom: Float,
    yTo: Float,
    rays: Int,
    notch: Float,
    lobeSign: Float,
    lengthScale: Float,
    openZ: Float,
) {
    val stripW = shape.finThickness * 20f * shape.length
    val thick = shape.finThickness * shape.length
    val rootU = 0.035f
    val extend = shape.length * 0.02f
    val faceN = floatArrayOf(0f, 0f, if (lobeSign >= 0f) 1f else -1f)

    fun root(s: Float): FloatArray {
        val y = lerp(yFrom, yTo, s)
        val (halfH, halfW) = extents(rootU)
        val angle = if (abs(y) < 1e-5f) {
            if (lobeSign >= 0f) PI.toFloat() * 0.5f else -PI.toFloat() * 0.5f
        } else {
            val target = (y / halfH.coerceAtLeast(1e-5f)).coerceIn(-1f, 1f)
            asinSafe(target)
        }
        val (sy, sz) = crossSection(angle, halfH, halfW, shape.widthRatio)
        // Snap to body, then ease a hair past the peduncle for trailing blend.
        val snapped = snapToBody(builder, xOf(rootU), sy, sz)
        snapped[0] -= extend * 0.35f
        return snapped
    }

    fun dirAt(s: Float): FloatArray {
        val towardCleft = when {
            lobeSign > 0f -> 1f - s
            lobeSign < 0f -> s
            else -> abs(s - 0.5f) * 2f
        }
        val outer = 1f - towardCleft
        val spanY = shape.tailSpan * lengthScale
        val tipY = if (lobeSign == 0f) {
            spanY * (s - 0.5f) * 2f
        } else {
            lobeSign * spanY * lerp(0.08f, 1f, outer)
        }
        val tipLen = shape.tailLength * lengthScale * lerp(1f, notch, towardCleft) + extend
        return floatArrayOf(-tipLen, tipY, 0f)
    }

    fun lenAt(s: Float): Float {
        val towardCleft = when {
            lobeSign > 0f -> 1f - s
            lobeSign < 0f -> s
            else -> abs(s - 0.5f) * 2f
        }
        return shape.tailLength * lengthScale * lerp(1f, notch, towardCleft) + extend
    }

    fun normalAt(@Suppress("UNUSED_PARAMETER") s: Float) =
        floatArrayOf(0f, if (lobeSign >= 0f) 1f else -1f, 0f)

    fun bodyU(@Suppress("UNUSED_PARAMETER") s: Float) = rootU

    fun spreadTip(s: Float, points: Array<FloatArray>) {
        val towardCleft = when {
            lobeSign > 0f -> 1f - s
            lobeSign < 0f -> s
            else -> abs(s - 0.5f) * 2f
        }
        val outer = 1f - towardCleft
        val zAdd = (if (lobeSign == 0f) (s - 0.5f) * 2f else lobeSign) * openZ * (0.35f + 0.65f * outer)
        for (k in points.indices) {
            val t = k / (points.size - 1).toFloat()
            points[k][2] += zAdd * t
        }
    }

    buildFin(
        builder, rays, ::root, ::dirAt, ::lenAt, ::normalAt, faceN, ::bodyU,
        partKind = 1f, width = stripW, thickness = thick,
        adjustRidge = ::spreadTip,
    )
}

private fun asinSafe(x: Float): Float {
    val v = x.coerceIn(-1f, 1f)
    return kotlin.math.asin(v.toDouble()).toFloat()
}

private fun addFan(
    builder: MeshBuilder,
    shape: Shape,
    xOf: (Float) -> Float,
    extents: (Float) -> Pair<Float, Float>,
    zBias: Float,
    scale: Float,
) {
    val rays = max(5, shape.caudalRays)
    val stripW = shape.finThickness * 20f * shape.length
    val thick = shape.finThickness * shape.length
    val rootU = 0.05f
    val (halfH, _) = extents(rootU)
    val ped = halfH * 0.35f

    fun root(s: Float): FloatArray {
        val y = lerp(ped, -ped, s)
        val (h, w) = extents(rootU)
        val angle = asinSafe((y / h.coerceAtLeast(1e-5f)).coerceIn(-1f, 1f))
        val (sy, sz) = crossSection(angle, h, w, shape.widthRatio)
        val snapped = snapToBody(builder, xOf(rootU), sy, sz)
        snapped[2] = snapped[2] * 0.1f + zBias
        return snapped
    }

    fun dirAt(s: Float): FloatArray {
        val angle = lerp(PI.toFloat() / 2f, -PI.toFloat() / 2f, s)
        return floatArrayOf(
            -cos(angle) * shape.tailLength * scale,
            sin(angle) * shape.tailSpan * scale,
            (s - 0.5f) * 0.04f * shape.tailSpan,
        )
    }

    fun lenAt(@Suppress("UNUSED_PARAMETER") s: Float) = shape.tailLength * scale
    fun normalAt(@Suppress("UNUSED_PARAMETER") s: Float) = floatArrayOf(0f, 1f, 0f)
    fun bodyU(@Suppress("UNUSED_PARAMETER") s: Float) = rootU

    buildFin(
        builder, rays, ::root, ::dirAt, ::lenAt, ::normalAt, floatArrayOf(0f, 0f, 1f), ::bodyU,
        partKind = 1f, width = stripW, thickness = thick,
    )
}

private fun addPairedFin(
    builder: MeshBuilder,
    shape: Shape,
    xOf: (Float) -> Float,
    extents: (Float) -> Pair<Float, Float>,
    side: Float,
    pectoral: Boolean,
) {
    val t = if (pectoral) 0.76f else 0.5f
    val length = if (pectoral) shape.pectoral else shape.pelvic
    if (length <= 0.01f) return
    val rays = if (pectoral) shape.pectoralRays else shape.pelvicRays
    val stripW = shape.finThickness * 20f * shape.length
    val thick = shape.finThickness * shape.length
    val partKind = if (pectoral) 2f else 1f
    val attack = 22f * PI.toFloat() / 180f
    val faceN = floatArrayOf(0f, if (pectoral) 0.35f else 1f, side * 0.15f)

    fun rootAngle(s: Float): Float {
        return if (pectoral) {
            val mid = if (side > 0f) -0.18f else PI.toFloat() + 0.18f
            mid + side * (s - 0.5f) * 0.4f
        } else {
            // Belly attachment near z ≈ ±0.28 * halfW.
            -PI.toFloat() * 0.5f + side * 0.42f + (s - 0.5f) * 0.18f * side
        }
    }

    fun root(s: Float): FloatArray {
        val (halfH, halfW) = extents(t)
        val (y, z) = crossSection(rootAngle(s), halfH, halfW, shape.widthRatio)
        return snapToBody(builder, xOf(t), y, z)
    }

    fun dirAt(s: Float): FloatArray {
        val twist = 12f * PI.toFloat() / 180f * (s - 0.5f) * 2f
        return if (pectoral) {
            val dx = -cos(attack)
            val dy = -sin(attack)
            val dz = side * sin(0.55f + twist)
            val dx2 = dx * cos(twist) - dy * sin(twist) * 0.25f
            val dy2 = dy * cos(twist) + dx * sin(twist) * 0.25f
            floatArrayOf(dx2, dy2, dz)
        } else {
            // Nearly horizontal rearward.
            floatArrayOf(-0.95f, -0.12f, side * (0.15f + 0.35f * s))
        }
    }

    fun lenAt(@Suppress("UNUSED_PARAMETER") s: Float) = length
    fun normalAt(s: Float): FloatArray {
        val (halfH, halfW) = extents(t)
        val (y, z) = crossSection(rootAngle(s), halfH, halfW, shape.widthRatio)
        val len = sqrt(y * y + z * z).coerceAtLeast(1e-5f)
        return floatArrayOf(0f, y / len, z / len)
    }
    fun bodyU(@Suppress("UNUSED_PARAMETER") s: Float) = t

    buildFin(
        builder, rays, ::root, ::dirAt, ::lenAt, ::normalAt, faceN, ::bodyU,
        partKind = partKind, width = stripW, thickness = thick,
    )
}

/** Nearest part-0 body vertex — keeps fin roots flush with the skin. */
private fun snapToBody(builder: MeshBuilder, x: Float, y: Float, z: Float): FloatArray {
    var best = 0
    var bestD = Float.POSITIVE_INFINITY
    for (i in 0 until builder.size) {
        if (builder.part(i) > 0.5f) continue
        val dx = builder.x(i) - x
        val dy = builder.y(i) - y
        val dz = builder.z(i) - z
        val d = dx * dx + dy * dy + dz * dz
        if (d < bestD) {
            bestD = d
            best = i
        }
    }
    return floatArrayOf(builder.x(best), builder.y(best), builder.z(best))
}

/**
 * Shared ray+membrane fin builder.
 * Ridge sampled with 5 points (k = 0..4); strips are double-sided; membrane bowls inward.
 */
private fun buildFin(
    builder: MeshBuilder,
    rays: Int,
    root: (Float) -> FloatArray,
    dirAt: (Float) -> FloatArray,
    lenAt: (Float) -> Float,
    normalAt: (Float) -> FloatArray,
    faceNormal: FloatArray,
    bodyUAt: (Float) -> Float,
    partKind: Float,
    width: Float,
    thickness: Float,
    widthScaleAt: (Float) -> Float = { 1f },
    tipTaperAt: (Float) -> Float = { 0.55f },
    adjustRidge: ((Float, Array<FloatArray>) -> Unit)? = null,
) {
    if (rays < 1) return
    val spans = 4
    val ridges = Array(rays) { Array(spans + 1) { FloatArray(3) } }
    val rayLens = FloatArray(rays)
    val rayS = FloatArray(rays)
    val fnLen = sqrt(
        faceNormal[0] * faceNormal[0] + faceNormal[1] * faceNormal[1] + faceNormal[2] * faceNormal[2],
    ).coerceAtLeast(1e-6f)
    val fn = floatArrayOf(faceNormal[0] / fnLen, faceNormal[1] / fnLen, faceNormal[2] / fnLen)
    val partScale = if (partKind >= 1.5f) 0.499f else 1f

    for (i in 0 until rays) {
        val s0 = if (rays == 1) 0.5f else i / (rays - 1).toFloat()
        rayS[i] = s0
        val base = root(s0)
        val dirRaw = dirAt(s0)
        var dx = dirRaw[0]
        var dy = dirRaw[1]
        var dz = dirRaw[2]
        val dLen = sqrt(dx * dx + dy * dy + dz * dz).coerceAtLeast(1e-6f)
        dx /= dLen
        dy /= dLen
        dz /= dLen
        val baseLen = lenAt(s0)
        val len = baseLen * (0.86f + 0.14f * sin(PI.toFloat() * s0))
        rayLens[i] = len
        val nrm = normalAt(s0)
        var nx = nrm[0]
        var ny = nrm[1]
        var nz = nrm[2]
        val nLen = sqrt(nx * nx + ny * ny + nz * nz).coerceAtLeast(1e-6f)
        nx /= nLen
        ny /= nLen
        nz /= nLen
        val p0x = base[0]
        val p0y = base[1]
        val p0z = base[2]
        val p2x = p0x + dx * len
        val p2y = p0y + dy * len
        val p2z = p0z + dz * len
        val p1x = p0x + dx * 0.55f * len + nx * 0.12f * len
        val p1y = p0y + dy * 0.55f * len + ny * 0.12f * len
        val p1z = p0z + dz * 0.55f * len + nz * 0.12f * len
        for (k in 0..spans) {
            val tt = k / spans.toFloat()
            val omt = 1f - tt
            ridges[i][k][0] = omt * omt * p0x + 2f * omt * tt * p1x + tt * tt * p2x
            ridges[i][k][1] = omt * omt * p0y + 2f * omt * tt * p1y + tt * tt * p2y
            ridges[i][k][2] = omt * omt * p0z + 2f * omt * tt * p1z + tt * tt * p2z
        }
        adjustRidge?.invoke(s0, ridges[i])
    }

    fun emitPoint(
        x: Float, y: Float, z: Float,
        bodyU: Float, spanT: Float, part: Float,
    ): Int = builder.add(x, y, z, bodyU, spanT, part)

    // Ray strips (double-sided).
    for (i in 0 until rays) {
        val s0 = rayS[i]
        val wScale = widthScaleAt(s0)
        val tipEnd = tipTaperAt(s0)
        val halfW0 = width * 0.5f * wScale
        val halfT = thickness * 0.5f
        val part = partKind + (i + 0.5f) / rays * partScale
        val bodyU = bodyUAt(s0)
        val ring = Array(spans + 1) { IntArray(4) }
        for (k in 0..spans) {
            val spanT = k / spans.toFloat()
            val taper = lerp(1f, tipEnd, spanT * spanT)
            val hw = halfW0 * taper
            val p = ridges[i][k]
            val prev = ridges[i][if (k > 0) k - 1 else k]
            val next = ridges[i][if (k < spans) k + 1 else k]
            var tx = next[0] - prev[0]
            var ty = next[1] - prev[1]
            var tz = next[2] - prev[2]
            val tLen = sqrt(tx * tx + ty * ty + tz * tz).coerceAtLeast(1e-6f)
            tx /= tLen
            ty /= tLen
            tz /= tLen
            var sx = fn[1] * tz - fn[2] * ty
            var sy = fn[2] * tx - fn[0] * tz
            var sz = fn[0] * ty - fn[1] * tx
            val sLen = sqrt(sx * sx + sy * sy + sz * sz).coerceAtLeast(1e-6f)
            sx /= sLen
            sy /= sLen
            sz /= sLen
            ring[k][0] = emitPoint(p[0] + sx * hw + fn[0] * halfT, p[1] + sy * hw + fn[1] * halfT, p[2] + sz * hw + fn[2] * halfT, bodyU, spanT, part)
            ring[k][1] = emitPoint(p[0] - sx * hw + fn[0] * halfT, p[1] - sy * hw + fn[1] * halfT, p[2] - sz * hw + fn[2] * halfT, bodyU, spanT, part)
            ring[k][2] = emitPoint(p[0] + sx * hw - fn[0] * halfT, p[1] + sy * hw - fn[1] * halfT, p[2] + sz * hw - fn[2] * halfT, bodyU, spanT, part)
            ring[k][3] = emitPoint(p[0] - sx * hw - fn[0] * halfT, p[1] - sy * hw - fn[1] * halfT, p[2] - sz * hw - fn[2] * halfT, bodyU, spanT, part)
        }
        for (k in 0 until spans) {
            builder.tri(fins = true, ring[k][0], ring[k + 1][0], ring[k][1])
            builder.tri(fins = true, ring[k][1], ring[k + 1][0], ring[k + 1][1])
            builder.tri(fins = true, ring[k][2], ring[k][3], ring[k + 1][2])
            builder.tri(fins = true, ring[k][3], ring[k + 1][3], ring[k + 1][2])
        }
    }

    // Membrane between adjacent rays, bowed inward along face normal.
    if (rays >= 2) {
        for (i in 0 until rays - 1) {
            val avgLen = 0.5f * (rayLens[i] + rayLens[i + 1])
            val bowl = 0.06f * avgLen
            val bodyU = 0.5f * (bodyUAt(rayS[i]) + bodyUAt(rayS[i + 1]))
            val mid = Array(spans + 1) { FloatArray(3) }
            val midIdxFront = IntArray(spans + 1)
            val midIdxBack = IntArray(spans + 1)
            val leftFront = IntArray(spans + 1)
            val rightFront = IntArray(spans + 1)
            val leftBack = IntArray(spans + 1)
            val rightBack = IntArray(spans + 1)
            val partL = partKind + (i + 0.5f) / rays * partScale
            val partR = partKind + (i + 1.5f) / rays * partScale
            val partM = 0.5f * (partL + partR)
            val halfT = thickness * 0.35f
            for (k in 0..spans) {
                val spanT = k / spans.toFloat()
                val a = ridges[i][k]
                val b = ridges[i + 1][k]
                mid[k][0] = 0.5f * (a[0] + b[0]) - fn[0] * bowl
                mid[k][1] = 0.5f * (a[1] + b[1]) - fn[1] * bowl
                mid[k][2] = 0.5f * (a[2] + b[2]) - fn[2] * bowl
                leftFront[k] = emitPoint(a[0] + fn[0] * halfT, a[1] + fn[1] * halfT, a[2] + fn[2] * halfT, bodyU, spanT, partL)
                rightFront[k] = emitPoint(b[0] + fn[0] * halfT, b[1] + fn[1] * halfT, b[2] + fn[2] * halfT, bodyU, spanT, partR)
                midIdxFront[k] = emitPoint(mid[k][0] + fn[0] * halfT, mid[k][1] + fn[1] * halfT, mid[k][2] + fn[2] * halfT, bodyU, spanT, partM)
                leftBack[k] = emitPoint(a[0] - fn[0] * halfT, a[1] - fn[1] * halfT, a[2] - fn[2] * halfT, bodyU, spanT, partL)
                rightBack[k] = emitPoint(b[0] - fn[0] * halfT, b[1] - fn[1] * halfT, b[2] - fn[2] * halfT, bodyU, spanT, partR)
                midIdxBack[k] = emitPoint(mid[k][0] - fn[0] * halfT, mid[k][1] - fn[1] * halfT, mid[k][2] - fn[2] * halfT, bodyU, spanT, partM)
            }
            for (k in 0 until spans) {
                builder.tri(fins = true, leftFront[k], midIdxFront[k], leftFront[k + 1])
                builder.tri(fins = true, leftFront[k + 1], midIdxFront[k], midIdxFront[k + 1])
                builder.tri(fins = true, midIdxFront[k], rightFront[k], midIdxFront[k + 1])
                builder.tri(fins = true, midIdxFront[k + 1], rightFront[k], rightFront[k + 1])
                builder.tri(fins = true, leftBack[k], leftBack[k + 1], midIdxBack[k])
                builder.tri(fins = true, leftBack[k + 1], midIdxBack[k + 1], midIdxBack[k])
                builder.tri(fins = true, midIdxBack[k], midIdxBack[k + 1], rightBack[k])
                builder.tri(fins = true, midIdxBack[k + 1], rightBack[k + 1], rightBack[k])
            }
        }
    }
}

private fun addBarbels(
    builder: MeshBuilder,
    shape: Shape,
    xOf: (Float) -> Float,
    extents: (Float) -> Pair<Float, Float>,
) {
    val t = 0.9f
    val x = xOf(t)
    val (halfH, halfW) = extents(t)
    val y = -halfH * 0.2f
    val z = halfW * 0.22f
    val reach = shape.barbelLength
    addTube(builder, x, y, z, x - reach * 0.15f, y - reach, z * 1.6f, 0.012f)
    addTube(builder, x, y, -z, x - reach * 0.15f, y - reach, -z * 1.6f, 0.012f)
    if (shape.barbels >= 4) {
        val short = reach * 0.55f
        addTube(builder, x + 0.01f, y + halfH * 0.05f, z * 0.45f, x, y - short, z * 1.1f, 0.008f)
        addTube(builder, x + 0.01f, y + halfH * 0.05f, -z * 0.45f, x, y - short, -z * 1.1f, 0.008f)
    }
}

private fun addTube(
    builder: MeshBuilder,
    x0: Float,
    y0: Float,
    z0: Float,
    x1: Float,
    y1: Float,
    z1: Float,
    radius: Float,
) {
    val segments = 6
    val sides = 6
    var tx = x1 - x0
    var ty = y1 - y0
    var tz = z1 - z0
    val length = sqrt(tx * tx + ty * ty + tz * tz).coerceAtLeast(1e-4f)
    tx /= length
    ty /= length
    tz /= length
    val hx = if (abs(ty) < 0.85f) 0f else 1f
    val hy = if (abs(ty) < 0.85f) 1f else 0f
    var bx = ty * 0f - tz * hy
    var by = tz * hx - tx * 0f
    var bz = tx * hy - ty * hx
    val bl = sqrt(bx * bx + by * by + bz * bz).coerceAtLeast(1e-4f)
    bx /= bl
    by /= bl
    bz /= bl
    val nx = by * tz - bz * ty
    val ny = bz * tx - bx * tz
    val nz = bx * ty - by * tx
    val rings = Array(segments + 1) { IntArray(sides) }
    for (i in 0..segments) {
        val u = i / segments.toFloat()
        val cx = lerp(x0, x1, u)
        val cy = lerp(y0, y1, u) - 0.015f * u * u
        val cz = lerp(z0, z1, u)
        val rad = radius * (1f - 0.7f * u)
        for (j in 0 until sides) {
            val angle = j.toFloat() / sides * (PI.toFloat() * 2f)
            rings[i][j] = builder.add(
                cx + (nx * sin(angle) + bx * cos(angle)) * rad,
                cy + (ny * sin(angle) + by * cos(angle)) * rad,
                cz + (nz * sin(angle) + bz * cos(angle)) * rad,
                0.9f,
                0.5f,
                5f,
            )
        }
    }
    for (i in 0 until segments) {
        for (j in 0 until sides) {
            val j2 = (j + 1) % sides
            builder.tri(fins = false, rings[i][j], rings[i + 1][j], rings[i][j2])
            builder.tri(fins = false, rings[i][j2], rings[i + 1][j], rings[i + 1][j2])
        }
    }
}

private data class MouthFrame(
    val cx: Float,
    val cy: Float,
    val cz: Float,
    val nx: Float,
    val ny: Float,
    val nz: Float,
    val tx: Float,
    val ty: Float,
    val tz: Float,
    val bx: Float,
    val by: Float,
    val bz: Float,
    val radius: Float,
    val halfH: Float,
)

private fun mouthFrame(
    shape: Shape,
    xOf: (Float) -> Float,
    extents: (Float) -> Pair<Float, Float>,
): MouthFrame {
    val (halfH, _) = extents(1f)
    val radius = shape.mouthRadius * halfH
    val tilt = when (shape.mouthType) {
        1, 3 -> 22f * PI.toFloat() / 180f
        2 -> -18f * PI.toFloat() / 180f
        else -> 0f
    }
    val cy = when (shape.mouthType) {
        1, 3 -> halfH * 0.12f
        2 -> -halfH * 0.12f
        else -> 0f
    }
    val nx = cos(tilt)
    val ny = sin(tilt)
    val nz = 0f
    val tx = -sin(tilt)
    val ty = cos(tilt)
    val tz = 0f
    val bx = 0f
    val by = 0f
    val bz = 1f
    return MouthFrame(xOf(1f), cy, 0f, nx, ny, nz, tx, ty, tz, bx, by, bz, radius, halfH)
}

private fun mouthRimPoint(frame: MouthFrame, angle: Float): FloatArray {
    val sy = sin(angle)
    val cz = cos(angle)
    return floatArrayOf(
        frame.cx + frame.tx * sy * frame.radius + frame.bx * cz * frame.radius,
        frame.cy + frame.ty * sy * frame.radius + frame.by * cz * frame.radius,
        frame.cz + frame.tz * sy * frame.radius + frame.bz * cz * frame.radius,
    )
}

private fun addMouthInterior(
    builder: MeshBuilder,
    shape: Shape,
    frame: MouthFrame,
    rim: IntArray,
    @Suppress("UNUSED_PARAMETER") seam: Int,
    radial: Int,
) {
    val lipThick = shape.lipThickness * shape.length
    val curl = 1.5f * lipThick
    // Duplicate the body rim into part-7 verts so lip/cavity normals never pollute part-0.
    fun lipOuter(angle: Float, v: Float): Int {
        val rimPt = mouthRimPoint(frame, angle)
        return builder.add(rimPt[0], rimPt[1], rimPt[2], 1f, v, 7f)
    }
    fun lipInner(angle: Float, v: Float): Int {
        val rimPt = mouthRimPoint(frame, angle)
        val ax = rimPt[0] - frame.cx
        val ay = rimPt[1] - frame.cy
        val az = rimPt[2] - frame.cz
        val al = sqrt(ax * ax + ay * ay + az * az).coerceAtLeast(1e-5f)
        return builder.add(
            rimPt[0] - frame.nx * curl - ax / al * curl * 0.35f,
            rimPt[1] - frame.ny * curl - ay / al * curl * 0.35f,
            rimPt[2] - frame.nz * curl - az / al * curl * 0.35f,
            1f,
            v,
            7f,
        )
    }
    val outer = IntArray(radial) { j ->
        lipOuter(j.toFloat() / radial * (PI.toFloat() * 2f), j.toFloat() / radial)
    }
    val outerSeam = lipOuter(0f, 1f)
    val inner = IntArray(radial) { j ->
        lipInner(j.toFloat() / radial * (PI.toFloat() * 2f), j.toFloat() / radial)
    }
    val innerSeam = lipInner(0f, 1f)

    for (j in 0 until radial - 1) {
        builder.tri(fins = false, outer[j], outer[j + 1], inner[j])
        builder.tri(fins = false, inner[j], outer[j + 1], inner[j + 1])
    }
    builder.tri(fins = false, outer[radial - 1], outerSeam, inner[radial - 1])
    builder.tri(fins = false, inner[radial - 1], outerSeam, innerSeam)

    val depth = 0.6f * shape.mouthRadius * frame.halfH
    val funnelRings = 3
    val rings = Array(funnelRings) { IntArray(radial) }
    var prev = inner
    var prevSeam = innerSeam
    for (ring in 0 until funnelRings) {
        val u = (ring + 1).toFloat() / (funnelRings + 1).toFloat()
        val rad = frame.radius * (1f - u)
        val cx = frame.cx - frame.nx * depth * u
        val cy = frame.cy - frame.ny * depth * u
        val cz = frame.cz - frame.nz * depth * u
        for (j in 0 until radial) {
            val angle = j.toFloat() / radial * (PI.toFloat() * 2f)
            val sy = sin(angle)
            val czA = cos(angle)
            rings[ring][j] = builder.add(
                cx + frame.tx * sy * rad + frame.bx * czA * rad,
                cy + frame.ty * sy * rad + frame.by * czA * rad,
                cz + frame.tz * sy * rad + frame.bz * czA * rad,
                1f,
                j.toFloat() / radial,
                6f,
            )
        }
        val ringSeam = builder.add(
            cx + frame.bx * rad,
            cy + frame.by * rad,
            cz + frame.bz * rad,
            1f,
            1f,
            6f,
        )
        for (j in 0 until radial - 1) {
            builder.tri(fins = false, prev[j], rings[ring][j], prev[j + 1])
            builder.tri(fins = false, prev[j + 1], rings[ring][j], rings[ring][j + 1])
        }
        builder.tri(fins = false, prev[radial - 1], rings[ring][radial - 1], prevSeam)
        builder.tri(fins = false, prevSeam, rings[ring][radial - 1], ringSeam)
        prev = rings[ring]
        prevSeam = ringSeam
    }
    val tip = builder.add(
        frame.cx - frame.nx * depth,
        frame.cy - frame.ny * depth,
        frame.cz - frame.nz * depth,
        1f,
        0.5f,
        6f,
    )
    for (j in 0 until radial - 1) {
        builder.tri(fins = false, prev[j], tip, prev[j + 1])
    }
    builder.tri(fins = false, prev[radial - 1], tip, prevSeam)

    if (shape.mouthType == 3) {
        val reach = frame.radius * 0.55f
        val baseL = rim[(radial * 0.15f).toInt().coerceIn(0, radial - 1)]
        val baseR = rim[(radial * 0.35f).toInt().coerceIn(0, radial - 1)]
        val tipJaw = builder.add(
            frame.cx + frame.nx * reach + frame.tx * frame.radius * 0.55f,
            frame.cy + frame.ny * reach + frame.ty * frame.radius * 0.55f,
            frame.cz + frame.nz * reach,
            1f,
            0.25f,
            0f,
        )
        builder.tri(fins = false, baseL, tipJaw, baseR)
    }
}

private fun applyOperculum(builder: MeshBuilder, shape: Shape): IntArray {
    val uG = 1f - shape.headRatio
    val sigma = 0.22f * 0.64f
    val operculumVerts = ArrayList<Int>()
    for (i in 0 until builder.size) {
        if (builder.part(i) > 0.5f) continue
        val u = builder.u(i)
        val v = builder.v(i)
        val onLeft = v in 0.18f..0.82f
        val onRight = v <= 0.18f || v >= 0.82f
        if (!onLeft && !onRight) continue
        val nrm = builder.normal(i)
        val du = u - uG
        val gauss = exp(-0.5f * (du / sigma).pow(2))
        val vEdge = when {
            v in 0.18f..0.82f -> min(smoothstep(0.18f, 0.28f, v), 1f - smoothstep(0.72f, 0.82f, v))
            v <= 0.18f -> 1f - smoothstep(0.08f, 0.18f, v)
            else -> smoothstep(0.82f, 0.92f, v)
        }
        var ridge = 0.014f * shape.length * gauss * vEdge
        if (shape.flat) ridge *= 0.35f
        // Keep the ridge shallow vs local radius so recomputed normals stay within 25°.
        val localR = abs(builder.y(i)) + abs(builder.z(i))
        ridge = min(ridge, 0.05f * localR.coerceAtLeast(1e-4f))
        if (localR < 0.025f * shape.length) ridge *= 0.25f
        val trailSide = ((uG - u) / 0.07f).coerceIn(0f, 1f)
        ridge -= 0.35f * ridge * trailSide
        if (abs(ridge) > 1e-8f) {
            builder.displace(i, nrm[0] * ridge, nrm[1] * ridge, nrm[2] * ridge)
            operculumVerts += i
        }
    }
    return operculumVerts.toIntArray()
}

private fun snapEyesToSurface(
    builder: MeshBuilder,
    rough: List<FloatArray>,
    eyesOnTop: Boolean,
): List<FloatArray> {
    fun snapOne(c: FloatArray): FloatArray {
        var best = 0
        var bestD = Float.POSITIVE_INFINITY
        for (i in 0 until builder.size) {
            if (builder.part(i) > 0.5f) continue
            val dx = builder.x(i) - c[0]
            val dy = builder.y(i) - c[1]
            val dz = builder.z(i) - c[2]
            val d = dx * dx + dy * dy + dz * dz
            if (d < bestD) {
                bestD = d
                best = i
            }
        }
        return floatArrayOf(builder.x(best), builder.y(best), builder.z(best), c[3])
    }
    if (eyesOnTop || rough.size < 2) return rough.map { snapOne(it) }
    // Snap the +Z eye, mirror to −Z so centers are exact opposites.
    val positive = rough.maxBy { it[2] }
    val snapped = snapOne(positive)
    return listOf(
        snapped,
        floatArrayOf(snapped[0], snapped[1], -snapped[2], snapped[3]),
    )
}

private fun applyEyeSocketsAndNostrils(
    builder: MeshBuilder,
    shape: Shape,
    xOf: (Float) -> Float,
    extents: (Float) -> Pair<Float, Float>,
): List<FloatArray> {
    val eyeCenters = snapEyesToSurface(builder, eyeCenters(shape, xOf, extents), shape.eyesOnTop)
    val nostrilU = 1f - 0.18f * shape.headRatio
    val nostrilR = 0.006f * shape.length
    val nostrilDepth = 0.6f * nostrilR
    val (nHalfH, nHalfW) = extents(nostrilU)
    val nostrilY = nHalfH * 0.72f
    val nostrilZ = nHalfW * 0.35f
    val nx0 = xOf(nostrilU)

    for (i in 0 until builder.size) {
        if (builder.part(i) > 0.5f) continue
        val nrm = builder.normal(i)
        val pnx = nrm[0]
        val pny = nrm[1]
        val pnz = nrm[2]

        for (center in eyeCenters) {
            val ex = center[0]
            val ey = center[1]
            val ez = center[2]
            val rEye = center[3]
            val rSocket = 1.35f * rEye
            val dx = builder.x(i) - ex
            val dy = builder.y(i) - ey
            val dz = builder.z(i) - ez
            val dist = sqrt(dx * dx + dy * dy + dz * dz)
            if (dist < rSocket) {
                // Quadratic falloff keeps a wider floor near full depth.
                val tn = (1f - dist / rSocket).coerceIn(0f, 1f)
                val t = tn * tn
                val flank = abs(ez).coerceAtLeast(abs(ey) * 0.25f)
                val maxPush = min(0.5f * rEye, flank * 0.45f)
                val push = maxPush * t
                builder.displace(i, -pnx * push, -pny * push, -pnz * push)
            }
        }

        for (side in floatArrayOf(1f, -1f)) {
            val dx = builder.x(i) - nx0
            val dy = builder.y(i) - nostrilY
            val dz = builder.z(i) - side * nostrilZ
            val dist = sqrt(dx * dx + dy * dy + dz * dz)
            if (dist < nostrilR) {
                val t = 1f - smoothstep(0f, nostrilR, dist)
                val push = nostrilDepth * t
                builder.displace(i, -pnx * push, -pny * push, -pnz * push)
            }
        }
    }
    return eyeCenters
}

private fun eyeCenters(
    shape: Shape,
    xOf: (Float) -> Float,
    extents: (Float) -> Pair<Float, Float>,
): List<FloatArray> {
    val uEye = 1f - 0.55f * shape.headRatio
    val (halfH, halfW) = extents(uEye)
    val depthRef = (0.5f * shape.length).coerceAtLeast(1e-4f)
    val preferred = shape.eyeScale * 0.055f * shape.length *
        (0.85f + 0.30f * (halfH / depthRef).coerceIn(0f, 1.5f))
    // Clamp so sockets cannot invert thin bodies (e.g. hairtail width << length).
    val rEye = minOf(preferred, halfH * 0.55f, max(halfW * 2.4f, halfH * 0.12f))
    val x = xOf(uEye)
    val y = 0.35f * halfH
    return if (shape.eyesOnTop) {
        val side = if (shape.flatEyeSide >= 0f) 1f else -1f
        val z0 = side * halfW * 0.55f
        val z1 = side * halfW * 0.22f
        listOf(
            floatArrayOf(x, y + halfH * 0.15f, z0, rEye),
            floatArrayOf(x - shape.length * 0.04f, y + halfH * 0.10f, z1, rEye),
        )
    } else {
        val z = halfW * 0.88f
        listOf(
            floatArrayOf(x, y, z, rEye),
            floatArrayOf(x, y, -z, rEye),
        )
    }
}

private fun addEyes(
    builder: MeshBuilder,
    shape: Shape,
    centers: List<FloatArray>,
) {
    val embed = FloatArray(centers.size)
    val ratios = FloatArray(centers.size)

    fun outwardFor(ex: Float, ey: Float, ez: Float): FloatArray {
        if (shape.eyesOnTop) {
            val oz = if (ez >= 0f) 0.9f else -0.9f
            val ol = sqrt(0.05f * 0.05f + 0.35f * 0.35f + oz * oz)
            return floatArrayOf(0.05f / ol, 0.35f / ol, oz / ol)
        }
        var best = floatArrayOf(1f, 0f, 0f)
        var bestD = Float.POSITIVE_INFINITY
        for (i in 0 until builder.size) {
            if (builder.part(i) > 0.5f) continue
            val dx = builder.x(i) - ex
            val dy = builder.y(i) - ey
            val dz = builder.z(i) - ez
            val d = dx * dx + dy * dy + dz * dz
            if (d < bestD) {
                bestD = d
                best = builder.normal(i)
            }
        }
        return best
    }

    fun floorNear(ex: Float, ey: Float, ez: Float): Int {
        var floor = 0
        var floorD = Float.POSITIVE_INFINITY
        for (i in 0 until builder.size) {
            if (builder.part(i) > 0.5f) continue
            val dx = builder.x(i) - ex
            val dy = builder.y(i) - ey
            val dz = builder.z(i) - ez
            val d = dx * dx + dy * dy + dz * dz
            if (d < floorD) {
                floorD = d
                floor = i
            }
        }
        return floor
    }

    fun placeAt(
        fx: Float, fy: Float, fz: Float,
        rEye: Float,
        ox: Float, oy: Float, oz: Float,
        eyeIndex: Int,
    ) {
        ratios[eyeIndex] = rEye / shape.length
        val nest = 0.05f * rEye
        val scleraX = fx - ox * nest
        val scleraY = fy - oy * nest
        val scleraZ = fz - oz * nest
        var nearest = Float.POSITIVE_INFINITY
        for (i in 0 until builder.size) {
            if (builder.part(i) > 0.5f) continue
            val dx = builder.x(i) - scleraX
            val dy = builder.y(i) - scleraY
            val dz = builder.z(i) - scleraZ
            val d = sqrt(dx * dx + dy * dy + dz * dz)
            if (d < nearest) nearest = d
        }
        embed[eyeIndex] = nearest / rEye.coerceAtLeast(1e-6f)
        addSphere(builder, scleraX, scleraY, scleraZ, rEye, 3f)
        addSphere(
            builder, scleraX, scleraY, scleraZ, rEye * 1.04f, 3f,
            hemisphereDirX = ox, hemisphereDirY = oy, hemisphereDirZ = oz,
        )
        val front = (rEye - nest).coerceAtLeast(0.35f * rEye)
        addSphere(
            builder,
            fx + ox * front * 0.55f,
            fy + oy * front * 0.55f,
            fz + oz * front * 0.55f,
            rEye * 0.42f,
            4f,
        )
    }

    if (shape.eyesOnTop || centers.size < 2) {
        centers.forEachIndexed { eyeIndex, c ->
            val floor = floorNear(c[0], c[1], c[2])
            val n = outwardFor(c[0], c[1], c[2])
            placeAt(builder.x(floor), builder.y(floor), builder.z(floor), c[3], n[0], n[1], n[2], eyeIndex)
        }
    } else {
        val primary = centers.maxBy { it[2] }
        val idxPos = centers.indices.maxBy { centers[it][2] }
        val idxNeg = 1 - idxPos
        val floor = floorNear(primary[0], primary[1], primary[2])
        var ox = primary[0]
        var oy = primary[1]
        var oz = primary[2]
        val n = outwardFor(primary[0], primary[1], primary[2])
        ox = n[0]; oy = n[1]; oz = n[2]
        val nFloor = builder.normal(floor)
        if (ox * nFloor[0] + oy * nFloor[1] + oz * nFloor[2] < 0.2f) {
            ox = nFloor[0]; oy = nFloor[1]; oz = nFloor[2]
        }
        val fx = builder.x(floor)
        val fy = builder.y(floor)
        val fz = builder.z(floor)
        placeAt(fx, fy, fz, primary[3], ox, oy, oz, idxPos)
        placeAt(fx, fy, -fz, primary[3], ox, oy, -oz, idxNeg)
    }
    lastEyeEmbedDistOverR = embed
    lastEyeRadiusOverLength = ratios
}

private fun addSphere(
    builder: MeshBuilder,
    cx: Float,
    cy: Float,
    cz: Float,
    radius: Float,
    part: Float,
    hemisphereDirX: Float = 0f,
    hemisphereDirY: Float = 0f,
    hemisphereDirZ: Float = 0f,
) {
    val hemi = abs(hemisphereDirX) + abs(hemisphereDirY) + abs(hemisphereDirZ) > 1e-6f
    val stacks = 8
    val slices = 12
    val grid = Array(stacks + 1) { IntArray(slices) }
    // Build a local frame if hemisphere is requested so +Y aligns with the outward axis.
    var ax = 0f
    var ay = 1f
    var az = 0f
    var bx = 1f
    var by = 0f
    var bz = 0f
    var cxA = 0f
    var cyA = 0f
    var czA = 1f
    if (hemi) {
        ax = hemisphereDirX
        ay = hemisphereDirY
        az = hemisphereDirZ
        val al = sqrt(ax * ax + ay * ay + az * az).coerceAtLeast(1e-5f)
        ax /= al
        ay /= al
        az /= al
        val hx = if (abs(ay) < 0.9f) 0f else 1f
        val hy = if (abs(ay) < 0.9f) 1f else 0f
        bx = ay * 0f - az * hy
        by = az * hx - ax * 0f
        bz = ax * hy - ay * hx
        val bl = sqrt(bx * bx + by * by + bz * bz).coerceAtLeast(1e-5f)
        bx /= bl
        by /= bl
        bz /= bl
        cxA = by * az - bz * ay
        cyA = bz * ax - bx * az
        czA = bx * ay - by * ax
    }
    for (i in 0..stacks) {
        val phi = if (hemi) {
            i.toFloat() / stacks * (PI.toFloat() * 0.5f)
        } else {
            i.toFloat() / stacks * PI.toFloat()
        }
        val ring = sin(phi)
        val along = cos(phi)
        for (j in 0 until slices) {
            val theta = j.toFloat() / slices * (PI.toFloat() * 2f)
            val lx = cos(theta) * ring
            val ly = along
            val lz = sin(theta) * ring
            val px: Float
            val py: Float
            val pz: Float
            if (hemi) {
                px = cx + (bx * lx + ax * ly + cxA * lz) * radius
                py = cy + (by * lx + ay * ly + cyA * lz) * radius
                pz = cz + (bz * lx + az * ly + czA * lz) * radius
            } else {
                px = cx + lx * radius
                py = cy + ly * radius
                pz = cz + lz * radius
            }
            grid[i][j] = builder.add(px, py, pz, 0.9f, 0.5f, part)
        }
    }
    for (i in 0 until stacks) {
        for (j in 0 until slices) {
            val j2 = (j + 1) % slices
            builder.tri(fins = false, grid[i][j], grid[i][j2], grid[i + 1][j])
            builder.tri(fins = false, grid[i][j2], grid[i + 1][j2], grid[i + 1][j])
        }
    }
}

private class MeshBuilder {
    private class Vertex(
        var x: Float,
        var y: Float,
        var z: Float,
        val u: Float,
        val v: Float,
        val part: Float,
        var nx: Float,
        var ny: Float,
        var nz: Float,
        val lockNormal: Boolean,
    )

    private val vertices = ArrayList<Vertex>()
    private val body = ArrayList<Int>()
    private val fins = ArrayList<Int>()

    val size: Int get() = vertices.size

    fun add(
        x: Float,
        y: Float,
        z: Float,
        u: Float,
        v: Float,
        part: Float,
        nx: Float = 0f,
        ny: Float = 0f,
        nz: Float = 0f,
        lockNormal: Boolean = false,
    ): Int {
        vertices += Vertex(x, y, z, u, v, part, nx, ny, nz, lockNormal)
        return vertices.lastIndex
    }

    fun x(i: Int) = vertices[i].x
    fun y(i: Int) = vertices[i].y
    fun z(i: Int) = vertices[i].z
    fun u(i: Int) = vertices[i].u
    fun v(i: Int) = vertices[i].v
    fun part(i: Int) = vertices[i].part

    fun setPosition(i: Int, x: Float, y: Float, z: Float) {
        vertices[i].x = x
        vertices[i].y = y
        vertices[i].z = z
    }

    fun displace(i: Int, dx: Float, dy: Float, dz: Float) {
        vertices[i].x += dx
        vertices[i].y += dy
        vertices[i].z += dz
    }

    fun normal(i: Int): FloatArray {
        val vertex = vertices[i]
        val len = sqrt(vertex.nx * vertex.nx + vertex.ny * vertex.ny + vertex.nz * vertex.nz)
        return if (len < 1e-6f) {
            floatArrayOf(1f, 0f, 0f)
        } else {
            floatArrayOf(vertex.nx / len, vertex.ny / len, vertex.nz / len)
        }
    }

    fun snapshotNormals(): Array<FloatArray> =
        Array(vertices.size) { i -> normal(i).copyOf() }

    fun maxNormalDeltaDegrees(before: Array<FloatArray>, indices: IntArray): Float {
        var maxDeg = 0f
        for (i in indices) {
            if (i !in before.indices) continue
            val a = before[i]
            val b = normal(i)
            val dot = (a[0] * b[0] + a[1] * b[1] + a[2] * b[2]).coerceIn(-1f, 1f)
            val deg = kotlin.math.acos(dot) * 180f / PI.toFloat()
            if (deg > maxDeg) maxDeg = deg
        }
        return maxDeg
    }

    fun tri(fins: Boolean, a: Int, b: Int, c: Int) {
        val list = if (fins) this.fins else body
        list += a
        list += b
        list += c
        accumulateTri(a, b, c)
    }

    private fun accumulateTri(a: Int, b: Int, c: Int) {
        val abx = vertices[b].x - vertices[a].x
        val aby = vertices[b].y - vertices[a].y
        val abz = vertices[b].z - vertices[a].z
        val acx = vertices[c].x - vertices[a].x
        val acy = vertices[c].y - vertices[a].y
        val acz = vertices[c].z - vertices[a].z
        val nx = aby * acz - abz * acy
        val ny = abz * acx - abx * acz
        val nz = abx * acy - aby * acx
        for (index in intArrayOf(a, b, c)) {
            val vertex = vertices[index]
            if (!vertex.lockNormal) {
                vertex.nx += nx
                vertex.ny += ny
                vertex.nz += nz
            }
        }
    }

    fun recomputeNormals() {
        for (vertex in vertices) {
            if (!vertex.lockNormal) {
                vertex.nx = 0f
                vertex.ny = 0f
                vertex.nz = 0f
            }
        }
        var i = 0
        while (i + 2 < body.size) {
            accumulateTri(body[i], body[i + 1], body[i + 2])
            i += 3
        }
        i = 0
        while (i + 2 < fins.size) {
            accumulateTri(fins[i], fins[i + 1], fins[i + 2])
            i += 3
        }
    }

    fun finish(): FishMesh {
        var minX = Float.POSITIVE_INFINITY
        var minY = Float.POSITIVE_INFINITY
        var minZ = Float.POSITIVE_INFINITY
        var maxX = Float.NEGATIVE_INFINITY
        var maxY = Float.NEGATIVE_INFINITY
        var maxZ = Float.NEGATIVE_INFINITY
        for (vertex in vertices) {
            minX = minOf(minX, vertex.x)
            minY = minOf(minY, vertex.y)
            minZ = minOf(minZ, vertex.z)
            maxX = maxOf(maxX, vertex.x)
            maxY = maxOf(maxY, vertex.y)
            maxZ = maxOf(maxZ, vertex.z)
        }
        val centerX = (minX + maxX) * 0.5f
        val centerY = (minY + maxY) * 0.5f
        val centerZ = (minZ + maxZ) * 0.5f
        val span = max(maxX - minX, max(maxY - minY, maxZ - minZ)).coerceAtLeast(0.001f)
        val scale = 1.72f / span
        val packed = FloatArray(vertices.size * STRIDE)
        vertices.forEachIndexed { index, vertex ->
            val normalLength = sqrt(vertex.nx * vertex.nx + vertex.ny * vertex.ny + vertex.nz * vertex.nz)
            val nx: Float
            val ny: Float
            val nz: Float
            if (normalLength < 1e-6f) {
                nx = 0f
                ny = 1f
                nz = 0f
            } else {
                nx = vertex.nx / normalLength
                ny = vertex.ny / normalLength
                nz = vertex.nz / normalLength
            }
            val offset = index * STRIDE
            packed[offset] = (vertex.x - centerX) * scale
            packed[offset + 1] = (vertex.y - centerY) * scale
            packed[offset + 2] = (vertex.z - centerZ) * scale
            packed[offset + 3] = nx
            packed[offset + 4] = ny
            packed[offset + 5] = nz
            packed[offset + 6] = vertex.u
            packed[offset + 7] = vertex.v
            packed[offset + 8] = vertex.part
        }
        return FishMesh(packed, body.toIntArray(), fins.toIntArray())
    }
}

// t: 尾柄最细 / 臀鳍起点 / 最高点(~0.58) / 背鳍起点 / 头后肩部 / 吻端收窄
private val ENV_T = floatArrayOf(
    0.00f, 0.04f, 0.10f, 0.18f, 0.28f, 0.38f, 0.48f,
    0.58f, 0.66f, 0.74f, 0.82f, 0.90f, 0.96f, 1.00f,
)
private val BODY_H = floatArrayOf(
    0.18f, 0.22f, 0.34f, 0.48f, 0.66f, 0.82f, 0.94f,
    1.00f, 0.97f, 0.88f, 0.72f, 0.52f, 0.34f, 0.20f,
)
private val BODY_W = floatArrayOf(
    0.20f, 0.26f, 0.40f, 0.58f, 0.76f, 0.90f, 0.98f,
    1.00f, 0.96f, 0.88f, 0.74f, 0.56f, 0.38f, 0.24f,
)
private val ROUND_H = floatArrayOf(
    0.24f, 0.32f, 0.48f, 0.66f, 0.82f, 0.94f, 1.00f,
    0.99f, 0.94f, 0.84f, 0.68f, 0.50f, 0.34f, 0.22f,
)
private val EEL_H = floatArrayOf(
    0.22f, 0.38f, 0.55f, 0.70f, 0.82f, 0.91f, 0.97f,
    1.00f, 0.98f, 0.94f, 0.88f, 0.78f, 0.64f, 0.46f,
)
private val TUNA_H = floatArrayOf(
    0.10f, 0.16f, 0.30f, 0.48f, 0.68f, 0.86f, 0.96f,
    1.00f, 0.92f, 0.76f, 0.56f, 0.38f, 0.22f, 0.12f,
)

/**
 * Monotone cubic Hermite (Fritsch–Carlson limited Catmull-Rom):
 * central-difference tangents, endpoints one-sided; zero tangent on sign change / flat.
 */
private fun sample(keys: FloatArray, values: FloatArray, t: Float): Float {
    val n = keys.size
    if (t <= keys.first()) return values.first().coerceAtLeast(0.02f)
    if (t >= keys.last()) return values.last().coerceAtLeast(0.02f)

    val delta = FloatArray(n - 1)
    for (k in 0 until n - 1) {
        val h = keys[k + 1] - keys[k]
        delta[k] = if (h == 0f) 0f else (values[k + 1] - values[k]) / h
    }
    val m = FloatArray(n)
    m[0] = if (delta[0] == 0f) 0f else delta[0]
    m[n - 1] = if (delta[n - 2] == 0f) 0f else delta[n - 2]
    for (k in 1 until n - 1) {
        m[k] = if (delta[k - 1] * delta[k] <= 0f) 0f else 0.5f * (delta[k - 1] + delta[k])
    }

    var i = 0
    while (i < n - 2 && t > keys[i + 1]) i++
    val h = keys[i + 1] - keys[i]
    val u = if (h == 0f) 0f else (t - keys[i]) / h
    val u2 = u * u
    val u3 = u2 * u
    val h00 = 2f * u3 - 3f * u2 + 1f
    val h10 = u3 - 2f * u2 + u
    val h01 = -2f * u3 + 3f * u2
    val h11 = u3 - u2
    val y = h00 * values[i] + h10 * h * m[i] + h01 * values[i + 1] + h11 * h * m[i + 1]
    return max(y, 0.02f)
}

/**
 * u → normalized arc length.
 * Peduncle ~25%; head region ~25% with 30% of that head budget on the snout's front 15%.
 */
private fun warp(u: Float, headRatio: Float): Float {
    val x = u.coerceIn(0f, 1f)
    val headStart = (1f - headRatio).coerceIn(0.55f, 0.90f)
    val snoutStart = 1f - 0.15f * headRatio
    return when {
        x <= 0.12f -> 0.25f * (x / 0.12f)
        x <= headStart -> {
            val span = (headStart - 0.12f).coerceAtLeast(1e-4f)
            0.25f + 0.50f * ((x - 0.12f) / span)
        }
        x <= snoutStart -> {
            val span = (snoutStart - headStart).coerceAtLeast(1e-4f)
            0.75f + 0.175f * ((x - headStart) / span)
        }
        else -> {
            val span = (1f - snoutStart).coerceAtLeast(1e-4f)
            0.925f + 0.075f * ((x - snoutStart) / span)
        }
    }
}

/** Equal steps in warp-space → non-uniform body-parameter u (inverse of [warp]). */
private fun sampleU(s: Float, headRatio: Float): Float {
    val target = s.coerceIn(0f, 1f)
    var lo = 0f
    var hi = 1f
    repeat(20) {
        val mid = 0.5f * (lo + hi)
        if (warp(mid, headRatio) < target) lo = mid else hi = mid
    }
    return 0.5f * (lo + hi)
}

/**
 * Superellipse section with a pinched back and a flattened belly.
 * θ = 0 is +Z (right flank), π/2 is +Y (back), π is −Z, 3π/2 is −Y (belly).
 * Returns (y, z). pow is only applied to absolute values.
 */
private fun crossSection(angle: Float, halfH: Float, halfW: Float, widthRatio: Float): Pair<Float, Float> {
    val s = sin(angle)
    val c = cos(angle)
    val flatness = (1f - widthRatio).coerceIn(0f, 1f)
    val n = 2f + 1.5f * flatness
    val e = 2f / n
    val sy = signOf(s) * abs(s).pow(e)
    val sz = signOf(c) * abs(c).pow(e)
    var pinch = 1f - 0.35f * max(s, 0f).pow(1.5f)
    pinch *= lerp(1f, 0.72f, smoothstep(0.90f, 1f, s))
    val belly = 1f + 0.10f * max(-s, 0f).pow(1.6f)
    val bellyFlat = lerp(1f, 0.86f, smoothstep(0f, 0.7f, -s))
    return (sy * halfH * bellyFlat) to (sz * halfW * pinch * belly)
}

private fun signOf(value: Float) = when {
    value > 0f -> 1f
    value < 0f -> -1f
    else -> 0f
}

private fun smoothstep(edge0: Float, edge1: Float, value: Float): Float {
    val t = ((value - edge0) / (edge1 - edge0)).coerceIn(0f, 1f)
    return t * t * (3f - 2f * t)
}

private fun lerp(a: Float, b: Float, t: Float) = a + (b - a) * t

private fun abs(value: Float) = kotlin.math.abs(value)
