package com.mosstudio.fishatlas.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.mosstudio.fishatlas.data.FishCatalog

@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
fun FishAtlasApp() {
    var selectedId by rememberSaveable { mutableStateOf<String?>(null) }
    val selected = selectedId?.let { FishCatalog.byId(it) }
    BackHandler(enabled = selected != null) { selectedId = null }
    AtlasSystemBars()
    SharedTransitionLayout(Modifier.fillMaxSize()) {
        AnimatedContent(
            targetState = selectedId,
            modifier = Modifier.fillMaxSize(),
            transitionSpec = {
                val enterMillis = FishMotion.enter
                val exitMillis = FishMotion.exit
                if (targetState != null) {
                    (
                        fadeIn(tween(enterMillis, easing = FishMotion.emphasized)) +
                            scaleIn(
                                initialScale = 0.94f,
                                animationSpec = tween(enterMillis, easing = FishMotion.emphasized),
                            ) +
                            slideInHorizontally(tween(enterMillis, easing = FishMotion.emphasized)) { it / 6 }
                        ).togetherWith(
                        fadeOut(tween(exitMillis, easing = FishMotion.easing)) +
                            scaleOut(
                                targetScale = 0.96f,
                                animationSpec = tween(exitMillis, easing = FishMotion.easing),
                            ) +
                            slideOutHorizontally(tween(exitMillis, easing = FishMotion.easing)) { -it / 8 },
                    )
                } else {
                    (
                        fadeIn(tween(enterMillis, easing = FishMotion.emphasized)) +
                            slideInHorizontally(tween(enterMillis, easing = FishMotion.emphasized)) { -it / 8 }
                        ).togetherWith(
                        fadeOut(tween(exitMillis, easing = FishMotion.easing)) +
                            scaleOut(
                                targetScale = 1.04f,
                                animationSpec = tween(exitMillis, easing = FishMotion.easing),
                            ) +
                            slideOutHorizontally(tween(exitMillis, easing = FishMotion.easing)) { it / 6 },
                    )
                }
            },
            label = "atlas-nav",
        ) { id ->
            val fish = id?.let { FishCatalog.byId(it) }
            if (fish == null) {
                FishListScreen(
                    onOpen = { selectedId = it.id },
                    sharedTransitionScope = this@SharedTransitionLayout,
                    animatedVisibilityScope = this@AnimatedContent,
                )
            } else {
                FishDetailScreen(
                    fish = fish,
                    onBack = { selectedId = null },
                    sharedTransitionScope = this@SharedTransitionLayout,
                    animatedVisibilityScope = this@AnimatedContent,
                )
            }
        }
    }
}
