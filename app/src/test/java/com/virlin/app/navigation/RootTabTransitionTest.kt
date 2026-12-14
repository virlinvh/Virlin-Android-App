package com.virlin.app.navigation

import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.virlin.app.ui.navigation.RootDestination
import com.virlin.app.ui.navigation.rootTabEnter
import com.virlin.app.ui.navigation.rootTabExit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class RootTabTransitionTest {
    @get:Rule val compose = createComposeRule()

    @Test fun rootTabSwitchUsesNoCrossFade() {
        var enter: EnterTransition? = null
        var exit: ExitTransition? = null
        compose.setContent {
            val nav = rememberNavController()
            NavHost(
                navController = nav,
                startDestination = "now",
                enterTransition = {
                    rootTabEnter().also { enter = it } ?: androidx.compose.animation.fadeIn()
                },
                exitTransition = {
                    rootTabExit().also { exit = it } ?: androidx.compose.animation.fadeOut()
                },
            ) {
                RootDestination.entries.forEach { d ->
                    composable(d.route) { Box(Modifier.fillMaxSize().testTag(d.route)) }
                }
            }
            androidx.compose.runtime.LaunchedEffect(Unit) {
                nav.navigate("streams") {
                    popUpTo("now") { saveState = true }
                    launchSingleTop = true
                    restoreState = true
                }
            }
        }
        compose.waitForIdle()
        assertSame(EnterTransition.None, enter)
        assertSame(ExitTransition.None, exit)
        assertEquals(4, RootDestination.routes.size)
    }
}
