package com.virlin.app.ui.navigation

import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.navigation.NavBackStackEntry

/**
 * Root-tab switches use no NavHost cross-fade. The dock bubble is the intentional motion;
 * fading both heavy screens (Now / Projects / …) at once stalled frames and made the dock
 * feel late. Non-root navigation keeps its existing transitions.
 */
private fun AnimatedContentTransitionScope<NavBackStackEntry>.isRootTabSwitch(): Boolean {
    val from = initialState.destination.route
    val to = targetState.destination.route
    return from != to && from in RootDestination.routes && to in RootDestination.routes
}

internal fun AnimatedContentTransitionScope<NavBackStackEntry>.rootTabEnter(): EnterTransition? =
    if (isRootTabSwitch()) EnterTransition.None else null

internal fun AnimatedContentTransitionScope<NavBackStackEntry>.rootTabExit(): ExitTransition? =
    if (isRootTabSwitch()) ExitTransition.None else null
