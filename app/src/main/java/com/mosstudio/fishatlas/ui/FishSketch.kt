package com.mosstudio.fishatlas.ui

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.translate
import com.mosstudio.fishatlas.data.FishSpecies
import com.mosstudio.fishatlas.data.Profile
import com.mosstudio.fishatlas.data.Tail
import kotlin.math.PI
import kotlin.math.sin

@Composable
fun FishSketch(
    fish: FishSpecies,
    modifier: Modifier = Modifier,
    animated: Boolean = false,
) {
    if (animated) {
        AnimatedFishSketch(fish, modifier)
    } else {
        Canvas(modifier) { drawFishSketch(fish, phase = 0f) }
    }
}

@Composable
private fun AnimatedFishSketch(fish: FishSpecies, modifier: Modifier) {
    val transition = rememberInfiniteTransition(label = "sketch-${fish.id}")
    val phase by transition.animateFloat(
        initialValue = 0f,
        targetValue = (PI * 2.0).toFloat(),
        animationSpec = infiniteRepeatable(tween(durationMillis = 1800, easing = LinearEasing)),
        label = "swim",
    )
    Canvas(modifier) { drawFishSketch(fish, phase) }
}

private fun DrawScope.drawFishSketch(fish: FishSpecies, phase: Float) {
    val dorsal = fish.dorsal.toColor()
    val flank = fish.flank.toColor()
    val belly = fish.belly.toColor()
    val fin = fish.fin.toColor()
    val width = size.width
    val height = size.height
    val sway = sin(phase) * width * 0.015f
    val finSwing = sin(phase * 1.65f) * height * 0.035f
    translate(left = sway, top = finSwing * 0.15f) {
        val centerY = height * 0.56f
        val bodyLength = when (fish.shape.profile) {
            Profile.Eel, Profile.Ribbon -> width * 0.84f
            Profile.Round -> width * 0.46f
            Profile.Flat -> width * 0.62f
            else -> width * 0.58f
        }
        val bodyHeight = when (fish.shape.profile) {
            Profile.Eel, Profile.Ribbon -> height * 0.14f
            Profile.Flat -> height * 0.28f
            Profile.Round, Profile.Deep, Profile.BigHead -> height * 0.36f
            else -> height * 0.24f
        }
        val left = (width - bodyLength) * 0.46f
        val snout = left + bodyLength
        val body = Path().apply {
            moveTo(snout, centerY)
            quadraticTo(left + bodyLength * 0.72f, centerY - bodyHeight, left + bodyLength * 0.38f, centerY - bodyHeight * 0.92f)
            quadraticTo(left + bodyLength * 0.08f, centerY - bodyHeight * 0.35f, left, centerY)
            quadraticTo(left + bodyLength * 0.1f, centerY + bodyHeight * 0.55f, left + bodyLength * 0.42f, centerY + bodyHeight)
            quadraticTo(left + bodyLength * 0.78f, centerY + bodyHeight * 0.9f, snout, centerY)
            close()
        }
        drawPath(
            body,
            brush = Brush.verticalGradient(
                listOf(dorsal, flank, belly),
                startY = centerY - bodyHeight,
                endY = centerY + bodyHeight,
            ),
        )
        val tail = Path()
        val tailReach = bodyHeight * if (fish.shape.tail == Tail.Whip) 0.35f else 0.95f
        when (fish.shape.tail) {
            Tail.Rounded, Tail.Double -> {
                tail.moveTo(left, centerY - bodyHeight * 0.25f)
                tail.quadraticTo(left - tailReach, centerY + finSwing, left, centerY + bodyHeight * 0.25f)
            }
            Tail.Whip -> {
                tail.moveTo(left, centerY - bodyHeight * 0.35f)
                tail.lineTo(left - width * 0.08f, centerY + finSwing)
                tail.lineTo(left, centerY + bodyHeight * 0.2f)
            }
            else -> {
                tail.moveTo(left, centerY - bodyHeight * 0.2f)
                tail.lineTo(left - tailReach, centerY - bodyHeight * 0.85f + finSwing)
                tail.lineTo(left - tailReach * 0.35f, centerY + finSwing * 0.35f)
                tail.lineTo(left - tailReach, centerY + bodyHeight * 0.85f + finSwing)
                tail.lineTo(left, centerY + bodyHeight * 0.2f)
            }
        }
        tail.close()
        drawPath(tail, fin)
        val eyeCenter = Offset(left + bodyLength * 0.8f, centerY - bodyHeight * 0.12f)
        val eyeRadius = bodyHeight * 0.16f
        drawCircle(Color(0.96f, 0.95f, 0.9f), eyeRadius, eyeCenter)
        drawCircle(Color(0.08f, 0.08f, 0.1f), eyeRadius * 0.48f, eyeCenter)
    }
}
