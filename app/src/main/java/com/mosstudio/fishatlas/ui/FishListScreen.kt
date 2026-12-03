package com.mosstudio.fishatlas.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.animation.AnimatedContentScope
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mosstudio.fishatlas.R
import com.mosstudio.fishatlas.data.FishCatalog
import com.mosstudio.fishatlas.data.FishSpecies
import com.mosstudio.fishatlas.data.Water
import kotlinx.coroutines.delay

@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
fun FishListScreen(
    onOpen: (FishSpecies) -> Unit,
    sharedTransitionScope: SharedTransitionScope,
    animatedVisibilityScope: AnimatedContentScope,
) {
    var query by rememberSaveable { mutableStateOf("") }
    var waterName by rememberSaveable { mutableStateOf<String?>(null) }
    val water = waterName?.let { runCatching { Water.valueOf(it) }.getOrNull() }
    val filtered = FishCatalog.all.filter { fish ->
        (water == null || fish.water == water) && fish.matches(query)
    }
    var appeared by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { appeared = true }

    Box(
        Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    listOf(
                        Color(0xFF0C3C42),
                        Color(0xFF083034),
                        Color(0xFF04181C),
                    ),
                ),
            ),
    ) {
        UnderwaterAmbience(Modifier.fillMaxSize())
        Column(
            Modifier
                .fillMaxSize()
                .statusBarsPadding(),
        ) {
            AnimatedVisibility(
                visible = appeared,
                enter = fadeIn(tween(FishMotion.enter, easing = FishMotion.emphasized)) +
                    slideInVertically(tween(FishMotion.enter, easing = FishMotion.emphasized)) { it / 4 },
            ) {
                Column(Modifier.padding(horizontal = 20.dp, vertical = 12.dp)) {
                    Text(
                        stringResource(R.string.app_name),
                        style = MaterialTheme.typography.headlineLarge,
                        color = MaterialTheme.colorScheme.onBackground,
                    )
                    Text(
                        stringResource(R.string.app_name_alt),
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }
            AnimatedVisibility(
                visible = appeared,
                enter = fadeIn(tween(FishMotion.enter, delayMillis = 70, easing = FishMotion.emphasized)) +
                    slideInVertically(tween(FishMotion.enter, delayMillis = 70, easing = FishMotion.emphasized)) { it / 3 },
            ) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp),
                    singleLine = true,
                    placeholder = { Text(stringResource(R.string.search_hint)) },
                    shape = RoundedCornerShape(16.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = MaterialTheme.colorScheme.primary,
                        unfocusedBorderColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.45f),
                        focusedContainerColor = Color.White.copy(alpha = 0.06f),
                        unfocusedContainerColor = Color.White.copy(alpha = 0.04f),
                        cursorColor = MaterialTheme.colorScheme.primary,
                        focusedTextColor = MaterialTheme.colorScheme.onSurface,
                        unfocusedTextColor = MaterialTheme.colorScheme.onSurface,
                    ),
                )
            }
            Row(
                Modifier
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                val filters = listOf(null, Water.Fresh, Water.Salt, Water.Brackish, Water.Migratory)
                filters.forEachIndexed { index, value ->
                    AnimatedVisibility(
                        visible = appeared,
                        enter = fadeIn(
                            tween(
                                FishMotion.enter,
                                delayMillis = 110 + index * FishMotion.stagger,
                                easing = FishMotion.emphasized,
                            ),
                        ) + slideInVertically(
                            tween(
                                FishMotion.enter,
                                delayMillis = 110 + index * FishMotion.stagger,
                                easing = FishMotion.emphasized,
                            ),
                        ) { it / 2 },
                    ) {
                        WaterFilter(value, water) {
                            waterName = value?.name
                        }
                    }
                }
            }
            LazyVerticalGrid(
                columns = GridCells.Adaptive(164.dp),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 28.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.fillMaxSize(),
            ) {
                if (filtered.isEmpty()) {
                    item(span = { GridItemSpan(maxLineSpan) }, key = "empty") {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 8.dp, vertical = 36.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                stringResource(R.string.empty),
                                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.72f),
                            )
                            TextButton(
                                onClick = {
                                    query = ""
                                    waterName = null
                                },
                            ) {
                                Text(stringResource(R.string.filter_all))
                            }
                        }
                    }
                } else {
                    itemsIndexed(filtered, key = { _, fish -> fish.id }) { index, fish ->
                        FishCard(
                            fish = fish,
                            index = index,
                            sharedTransitionScope = sharedTransitionScope,
                            animatedVisibilityScope = animatedVisibilityScope,
                            modifier = Modifier.animateItem(
                                fadeInSpec = tween(FishMotion.enter, easing = FishMotion.emphasized),
                                placementSpec = tween(FishMotion.enter, easing = FishMotion.emphasized),
                                fadeOutSpec = tween(FishMotion.exit, easing = FishMotion.easing),
                            ),
                            onClick = { onOpen(fish) },
                        )
                    }
                }
                item(span = { GridItemSpan(maxLineSpan) }, key = "disclaimer") {
                    Text(
                        stringResource(R.string.disclaimer),
                        modifier = Modifier.padding(horizontal = 4.dp, vertical = 8.dp),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.62f),
                    )
                }
            }
        }
    }
}

@Composable
private fun UnderwaterAmbience(modifier: Modifier = Modifier) {
    val transition = rememberInfiniteTransition(label = "water")
    val drift by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(durationMillis = 16000, easing = LinearEasing)),
        label = "drift",
    )
    val glow by transition.animateFloat(
        initialValue = 0.35f,
        targetValue = 0.8f,
        animationSpec = infiniteRepeatable(
            tween(durationMillis = 4200, easing = FastOutSlowInEasing),
            RepeatMode.Reverse,
        ),
        label = "glow",
    )
    Canvas(modifier) {
        val width = size.width
        val height = size.height
        repeat(3) { index ->
            val x = ((index * 0.27f + drift) % 1f) * width
            val y = height * (0.1f + (index * 0.17f) % 0.55f)
            drawCircle(
                color = Color(0xFF9EF0E4).copy(alpha = 0.05f * glow),
                radius = width * (0.16f + index * 0.035f),
                center = Offset(x, y),
            )
        }
        repeat(6) { index ->
            val speed = 0.55f + (index % 4) * 0.12f
            val travel = (drift * speed + index * 0.13f) % 1f
            val x = width * (0.06f + ((index * 97) % 88) / 100f)
            val y = height * (1.06f - travel * 1.16f)
            drawCircle(
                color = Color.White.copy(alpha = 0.09f + (index % 3) * 0.03f),
                radius = 2.2f + (index % 3) * 1.6f,
                center = Offset(x, y),
            )
        }
    }
}

@Composable
private fun WaterFilter(value: Water?, selected: Water?, onClick: () -> Unit) {
    val label = when (value) {
        null -> stringResource(R.string.filter_all)
        Water.Fresh -> stringResource(R.string.filter_fresh)
        Water.Salt -> stringResource(R.string.filter_salt)
        Water.Brackish -> stringResource(R.string.filter_brackish)
        Water.Migratory -> stringResource(R.string.filter_migratory)
    }
    val selectedNow = selected == value
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = when {
            pressed -> 0.94f
            selectedNow -> 1.05f
            else -> 1f
        },
        animationSpec = tween(FishMotion.chip, easing = FishMotion.easing),
        label = "chipScale",
    )
    val labelColor by animateFloatAsState(
        targetValue = if (selectedNow) 1f else 0f,
        animationSpec = tween(FishMotion.chip, easing = FishMotion.easing),
        label = "chipMix",
    )
    val resting = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.86f)
    val active = MaterialTheme.colorScheme.onPrimary
    FilterChip(
        selected = selectedNow,
        onClick = onClick,
        label = { Text(label) },
        interactionSource = interaction,
        modifier = Modifier.graphicsLayer {
            scaleX = scale
            scaleY = scale
        },
        colors = FilterChipDefaults.filterChipColors(
            containerColor = Color.White.copy(alpha = 0.08f),
            labelColor = lerpColor(resting, active, labelColor),
            selectedContainerColor = MaterialTheme.colorScheme.primary,
            selectedLabelColor = lerpColor(resting, active, labelColor),
            iconColor = lerpColor(resting, active, labelColor),
        ),
    )
}

private fun lerpColor(start: Color, stop: Color, fraction: Float): Color {
    val t = fraction.coerceIn(0f, 1f)
    return Color(
        red = start.red + (stop.red - start.red) * t,
        green = start.green + (stop.green - start.green) * t,
        blue = start.blue + (stop.blue - start.blue) * t,
        alpha = start.alpha + (stop.alpha - start.alpha) * t,
    )
}

@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
private fun FishCard(
    fish: FishSpecies,
    index: Int,
    sharedTransitionScope: SharedTransitionScope,
    animatedVisibilityScope: AnimatedContentScope,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val reveal = remember(fish.id) { Animatable(0f) }
    LaunchedEffect(fish.id) {
        delay((index.coerceAtMost(10) * FishMotion.stagger).toLong())
        reveal.animateTo(1f, tween(FishMotion.enter, easing = FishMotion.emphasized))
    }
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val pressScale by animateFloatAsState(
        targetValue = if (pressed) 0.96f else 1f,
        animationSpec = tween(FishMotion.press, easing = FishMotion.easing),
        label = "cardPress",
    )
    val elevation by animateDpAsState(
        targetValue = if (pressed) 10.dp else 2.dp,
        animationSpec = tween(FishMotion.press, easing = FishMotion.easing),
        label = "cardElevation",
    )
    Surface(
        onClick = onClick,
        modifier = modifier.graphicsLayer {
            val shown = reveal.value
            alpha = shown
            translationY = (1f - shown) * 24.dp.toPx()
            scaleX = pressScale
            scaleY = pressScale
        },
        shape = RoundedCornerShape(20.dp),
        color = Color(0xCC123E44),
        shadowElevation = elevation,
        interactionSource = interaction,
    ) {
        Column(Modifier.padding(10.dp)) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(148.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(waterWash(fish.water)),
            ) {
                val thumb = rememberFishThumb(fish.id)
                if (thumb != null) {
                    Image(
                        bitmap = thumb.asImageBitmap(),
                        contentDescription = fish.nameZh,
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(6.dp),
                        contentScale = ContentScale.Fit,
                    )
                } else {
                    FishSketch(
                        fish = fish,
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 6.dp, vertical = 8.dp),
                        animated = false,
                    )
                }
            }
            Spacer(Modifier.height(8.dp))
            Text(
                fish.nameZh,
                style = MaterialTheme.typography.titleLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = with(sharedTransitionScope) {
                    Modifier.sharedBounds(
                        rememberSharedContentState(key = "fish-name-${fish.id}"),
                        animatedVisibilityScope = animatedVisibilityScope,
                        enter = fadeIn(tween(FishMotion.enter)),
                        exit = fadeOutShared(),
                        resizeMode = SharedTransitionScope.ResizeMode.ScaleToBounds(),
                        boundsTransform = { _, _ ->
                            tween(FishMotion.enter, easing = FishMotion.emphasized)
                        },
                    )
                },
            )
            Text(
                "${fish.familyZh} · ${waterChipLabel(fish.water)}",
                style = MaterialTheme.typography.labelMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.62f),
            )
        }
    }
}

private val fishThumbs = HashMap<String, Bitmap?>()

@Composable
private fun rememberFishThumb(id: String): Bitmap? {
    val context = LocalContext.current
    return remember(id) {
        fishThumbs.getOrPut(id) {
            runCatching {
                context.assets.open("thumbs/$id.webp").use { BitmapFactory.decodeStream(it) }
            }.getOrNull()
        }
    }
}

private fun waterWash(water: Water): Color = when (water) {
    Water.Fresh -> Color(0xFF143E3A)
    Water.Salt -> Color(0xFF14344A)
    Water.Brackish -> Color(0xFF243C34)
    Water.Migratory -> Color(0xFF1C3844)
}

@Composable
private fun waterChipLabel(water: Water): String = when (water) {
    Water.Fresh -> stringResource(R.string.filter_fresh)
    Water.Salt -> stringResource(R.string.filter_salt)
    Water.Brackish -> stringResource(R.string.filter_brackish)
    Water.Migratory -> stringResource(R.string.filter_migratory)
}

@OptIn(ExperimentalSharedTransitionApi::class)
private fun fadeOutShared() = fadeOut(tween(FishMotion.exit))

private fun FishSpecies.matches(query: String): Boolean {
    val text = query.trim()
    if (text.isEmpty()) return true
    return nameZh.contains(text, ignoreCase = true) ||
        nameEn.contains(text, ignoreCase = true) ||
        scientific.contains(text, ignoreCase = true) ||
        familyZh.contains(text) ||
        familyEn.contains(text, ignoreCase = true)
}
