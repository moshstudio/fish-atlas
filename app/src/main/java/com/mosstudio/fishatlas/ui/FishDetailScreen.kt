package com.mosstudio.fishatlas.ui

import androidx.compose.animation.AnimatedContentScope
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.scaleIn
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.animation.fadeOut
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.mosstudio.fishatlas.R
import com.mosstudio.fishatlas.data.FishSpecies
import com.mosstudio.fishatlas.data.Water
import com.mosstudio.fishatlas.render.FishGlView
import com.mosstudio.fishatlas.render.Focus
import kotlinx.coroutines.delay

@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
fun FishDetailScreen(
    fish: FishSpecies,
    onBack: () -> Unit,
    sharedTransitionScope: SharedTransitionScope,
    animatedVisibilityScope: AnimatedContentScope,
) {
    val chinese = LocalConfiguration.current.locales[0].language.startsWith("zh")
    BoxWithConstraints(Modifier.fillMaxSize()) {
        if (maxWidth > 720.dp) {
            Row(Modifier.fillMaxSize()) {
                FishViewer(
                    fish = fish,
                    onBack = onBack,
                    modifier = Modifier.weight(1.25f),
                )
                FishInfo(
                    fish = fish,
                    chinese = chinese,
                    fromSide = true,
                    sharedTransitionScope = sharedTransitionScope,
                    animatedVisibilityScope = animatedVisibilityScope,
                    modifier = Modifier.weight(0.82f),
                )
            }
        } else {
            Column(Modifier.fillMaxSize()) {
                FishViewer(
                    fish = fish,
                    onBack = onBack,
                    modifier = Modifier.weight(1.28f),
                )
                FishInfo(
                    fish = fish,
                    chinese = chinese,
                    fromSide = false,
                    sharedTransitionScope = sharedTransitionScope,
                    animatedVisibilityScope = animatedVisibilityScope,
                    modifier = Modifier.weight(0.78f),
                )
            }
        }
    }
}

@Composable
private fun FishViewer(fish: FishSpecies, onBack: () -> Unit, modifier: Modifier) {
    var view by remember { mutableStateOf<FishGlView?>(null) }
    var focus by remember(fish.id) { mutableStateOf(Focus.Whole) }
    var controlsIn by remember(fish.id) { mutableStateOf(false) }
    var showHint by remember(fish.id) { mutableStateOf(true) }
    LaunchedEffect(fish.id) {
        controlsIn = true
        showHint = true
        delay(4200)
        showHint = false
    }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(view, lifecycleOwner) {
        val glView = view
        if (glView == null) {
            onDispose { }
        } else {
            val observer = LifecycleEventObserver { _, event ->
                when (event) {
                    Lifecycle.Event.ON_RESUME -> glView.onResume()
                    Lifecycle.Event.ON_PAUSE -> glView.onPause()
                    else -> Unit
                }
            }
            lifecycleOwner.lifecycle.addObserver(observer)
            glView.onResume()
            onDispose {
                lifecycleOwner.lifecycle.removeObserver(observer)
                glView.onPause()
            }
        }
    }
    Box(modifier) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { context ->
                FishGlView(context).apply {
                    show(fish)
                    view = this
                }
            },
            update = {
                // show() itself no-ops when the species id is unchanged
                it.show(fish)
                it.onFocusChanged = { mode -> focus = mode }
            },
        )
        AnimatedVisibility(
            visible = controlsIn,
            enter = fadeIn(tween(FishMotion.enter, delayMillis = 80, easing = FishMotion.emphasized)) +
                slideInHorizontally(tween(FishMotion.enter, delayMillis = 80, easing = FishMotion.emphasized)) { -it / 2 },
            modifier = Modifier
                .align(Alignment.TopStart)
                .statusBarsPadding()
                .padding(8.dp),
        ) {
            BackButton(onBack)
        }
        AnimatedVisibility(
            visible = controlsIn,
            enter = fadeIn(tween(FishMotion.enter, delayMillis = 140, easing = FishMotion.emphasized)) +
                slideInVertically(tween(FishMotion.enter, delayMillis = 140, easing = FishMotion.emphasized)) { it / 3 },
            modifier = Modifier
                .align(Alignment.BottomStart)
                .padding(horizontal = 12.dp, vertical = 10.dp),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                AnimatedVisibility(
                    visible = showHint,
                    enter = fadeIn(tween(FishMotion.enter, easing = FishMotion.easing)),
                    exit = fadeOut(tween(FishMotion.exit, easing = FishMotion.easing)),
                ) {
                    Text(
                        stringResource(R.string.gesture_hint),
                        color = Color.White.copy(alpha = 0.86f),
                        style = MaterialTheme.typography.labelMedium,
                    )
                }
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    FocusButton(stringResource(R.string.focus_whole), focus == Focus.Whole) {
                        focus = Focus.Whole
                        view?.focus(Focus.Whole)
                    }
                    FocusButton(stringResource(R.string.focus_head), focus == Focus.Head) {
                        focus = Focus.Head
                        view?.focus(Focus.Head)
                    }
                    FocusButton(stringResource(R.string.focus_scales), focus == Focus.Scales) {
                        focus = Focus.Scales
                        view?.focus(Focus.Scales)
                    }
                    FocusButton(stringResource(R.string.focus_tail), focus == Focus.Tail) {
                        focus = Focus.Tail
                        view?.focus(Focus.Tail)
                    }
                }
            }
        }
    }
}

@Composable
private fun BackButton(onBack: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.9f else 1f,
        animationSpec = tween(FishMotion.press, easing = FishMotion.easing),
        label = "backPress",
    )
    Surface(
        modifier = Modifier.graphicsLayer {
            scaleX = scale
            scaleY = scale
        },
        shape = CircleShape,
        color = Color.Black.copy(alpha = 0.32f),
    ) {
        IconButton(onClick = onBack, interactionSource = interaction) {
            Text("‹", style = MaterialTheme.typography.headlineMedium, color = Color.White)
        }
    }
}

@Composable
private fun FocusButton(label: String, selected: Boolean, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = when {
            pressed -> 0.94f
            selected -> 1.05f
            else -> 1f
        },
        animationSpec = tween(FishMotion.chip, easing = FishMotion.easing),
        label = "focusScale",
    )
    val tint by animateFloatAsState(
        targetValue = if (selected) 1f else 0f,
        animationSpec = tween(FishMotion.chip, easing = FishMotion.easing),
        label = "focusTint",
    )
    val idle = Color.White.copy(alpha = 0.9f)
    val active = MaterialTheme.colorScheme.onPrimary
    val container = Color.White.copy(alpha = 0.14f).mix(MaterialTheme.colorScheme.primary, tint)
    val labelColor = idle.mix(active, tint)
    FilterChip(
        selected = selected,
        onClick = onClick,
        label = { Text(label) },
        interactionSource = interaction,
        modifier = Modifier.graphicsLayer {
            scaleX = scale
            scaleY = scale
        },
        colors = FilterChipDefaults.filterChipColors(
            containerColor = container,
            selectedContainerColor = container,
            labelColor = labelColor,
            selectedLabelColor = labelColor,
        ),
    )
}

private fun Color.mix(other: Color, fraction: Float): Color {
    val t = fraction.coerceIn(0f, 1f)
    return Color(
        red = red + (other.red - red) * t,
        green = green + (other.green - green) * t,
        blue = blue + (other.blue - blue) * t,
        alpha = alpha + (other.alpha - alpha) * t,
    )
}

@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
private fun FishInfo(
    fish: FishSpecies,
    chinese: Boolean,
    fromSide: Boolean,
    sharedTransitionScope: SharedTransitionScope,
    animatedVisibilityScope: AnimatedContentScope,
    modifier: Modifier,
) {
    var entered by remember(fish.id) { mutableStateOf(false) }
    LaunchedEffect(fish.id) { entered = true }
    val progress by animateFloatAsState(
        targetValue = if (entered) 1f else 0f,
        animationSpec = tween(FishMotion.enter, easing = FishMotion.emphasized),
        label = "infoPanel",
    )
    val shape = if (fromSide) {
        RoundedCornerShape(topStart = 28.dp, bottomStart = 28.dp)
    } else {
        RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
    }
    Surface(
        modifier = modifier.graphicsLayer {
            val travel = 72.dp.toPx()
            if (fromSide) translationX = (1f - progress) * travel else translationY = (1f - progress) * travel
            alpha = 0.4f + 0.6f * progress
        },
        color = Color(0xE60C3034),
        shape = shape,
        shadowElevation = 16.dp,
    ) {
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .then(if (fromSide) Modifier.statusBarsPadding() else Modifier)
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 18.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                fish.nameZh,
                style = MaterialTheme.typography.headlineSmall,
                modifier = with(sharedTransitionScope) {
                    Modifier.sharedBounds(
                        rememberSharedContentState(key = "fish-name-${fish.id}"),
                        animatedVisibilityScope = animatedVisibilityScope,
                        enter = fadeIn(tween(FishMotion.enter)),
                        exit = androidx.compose.animation.fadeOut(tween(FishMotion.exit)),
                        resizeMode = SharedTransitionScope.ResizeMode.ScaleToBounds(),
                        boundsTransform = { _, _ ->
                            tween(FishMotion.enter, easing = FishMotion.emphasized)
                        },
                    )
                },
            )
            Text(fish.nameEn, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
            Text(
                fish.scientific,
                style = ScientificStyle,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.75f),
            )
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier
                    .horizontalScroll(rememberScrollState())
                    .padding(top = 4.dp),
            ) {
                val traits = if (chinese) fish.traitsZh else fish.traitsEn
                traits.forEachIndexed { index, trait ->
                    Reveal(
                        key = "${fish.id}-trait-$index",
                        delayMillis = 40L * index,
                        enter = fadeIn(tween(FishMotion.chip, easing = FishMotion.easing)) +
                            scaleIn(initialScale = 0.86f, animationSpec = tween(FishMotion.chip, easing = FishMotion.easing)),
                    ) {
                        TraitTag(trait)
                    }
                }
            }
            RevealFact(fish.id, 0, stringResource(R.string.label_family), if (chinese) fish.familyZh else "${fish.familyEn} · ${fish.familyZh}")
            RevealFact(fish.id, 1, stringResource(R.string.label_water), waterLabel(fish.water))
            RevealFact(fish.id, 2, stringResource(R.string.label_length), if (chinese) fish.lengthZh else fish.lengthEn)
            RevealFact(fish.id, 3, stringResource(R.string.label_diet), if (chinese) fish.dietZh else fish.dietEn)
            RevealFact(fish.id, 4, stringResource(R.string.label_range), if (chinese) fish.rangeZh else fish.rangeEn)
            Reveal(
                key = "${fish.id}-summary",
                delayMillis = 90L + 5 * 55L,
                enter = fadeIn(tween(FishMotion.enter, easing = FishMotion.easing)) +
                    slideInVertically(tween(FishMotion.enter, easing = FishMotion.easing)) { it / 3 },
            ) {
                Text(
                    if (chinese) fish.summaryZh else fish.summaryEn,
                    style = MaterialTheme.typography.bodyLarge,
                    modifier = Modifier.padding(top = 6.dp),
                )
            }
        }
    }
}

@Composable
private fun Reveal(
    key: String,
    delayMillis: Long,
    enter: androidx.compose.animation.EnterTransition,
    content: @Composable () -> Unit,
) {
    var visible by remember(key) { mutableStateOf(false) }
    LaunchedEffect(key) {
        delay(delayMillis)
        visible = true
    }
    AnimatedVisibility(visible = visible, enter = enter) {
        content()
    }
}

@Composable
private fun RevealFact(token: String, index: Int, label: String, value: String) {
    Reveal(
        key = "$token-fact-$index",
        delayMillis = 90L + index * 55L,
        enter = fadeIn(tween(FishMotion.enter, easing = FishMotion.easing)) +
            slideInVertically(tween(FishMotion.enter, easing = FishMotion.easing)) { it / 2 },
    ) {
        Fact(label, value)
    }
}

@Composable
private fun TraitTag(label: String) {
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.72f),
    ) {
        Text(
            label,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun Fact(label: String, value: String) {
    Column(Modifier.fillMaxWidth().padding(top = 6.dp)) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
        Text(value, style = MaterialTheme.typography.bodyLarge)
    }
}

@Composable
private fun waterLabel(water: Water): String = when (water) {
    Water.Fresh -> stringResource(R.string.water_fresh)
    Water.Salt -> stringResource(R.string.water_salt)
    Water.Brackish -> stringResource(R.string.water_brackish)
    Water.Migratory -> stringResource(R.string.water_migratory)
}
