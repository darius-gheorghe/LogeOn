package com.sapphyx.logeon.test.navigation

import app.cash.turbine.test
import com.sapphyx.logeon.navigation.LogeOnDestinations
import com.sapphyx.logeon.navigation.NavigationCommands
import com.sapphyx.logeon.navigation.NavigationManager
import com.sapphyx.logeon.navigation.ParameterizedDestination
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class NavigationManagerTest {

    @Test
    fun `navigate emits NavigateCommand for standard destination`() = runTest {
        val manager = NavigationManager()
        manager.navigateCommands.test {
            manager.navigate(LogeOnDestinations.UserSearch)
            assertEquals(
                NavigationCommands.NavigateCommand(LogeOnDestinations.UserSearch),
                awaitItem()
            )
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `navigate emits NavigateRouteCommand for ParameterizedDestination UserProfile`() = runTest {
        val manager = NavigationManager()
        val destination = ParameterizedDestination.UserProfile(uid = "uid-42")
        assertEquals("user-profile/{uid}", ParameterizedDestination.UserProfile.PATTERN)
        assertEquals("user-profile/uid-42", destination.buildRoute())

        manager.navigateCommands.test {
            manager.navigate(destination)
            assertEquals(
                NavigationCommands.NavigateRouteCommand("user-profile/uid-42"),
                awaitItem()
            )
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `navigateBack emits PopBackCommand`() = runTest {
        val manager = NavigationManager()
        manager.navigateCommands.test {
            manager.navigateBack()
            assertEquals(NavigationCommands.PopBackCommand, awaitItem())
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `navigateTab emits NavigateTabCommand with destination`() = runTest {
        val manager = NavigationManager()
        manager.navigateCommands.test {
            manager.navigateTab(LogeOnDestinations.Profile)
            assertEquals(
                NavigationCommands.NavigateTabCommand(LogeOnDestinations.Profile),
                awaitItem()
            )
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `navigate emits NavigateRouteCommand for ParameterizedDestination FollowList`() = runTest {
        val manager = NavigationManager()
        assertEquals("follow-list/{uid}/{initialTab}", ParameterizedDestination.FollowList.PATTERN)

        val defaultTabDestination = ParameterizedDestination.FollowList(uid = "uid-42")
        assertEquals("follow-list/uid-42/0", defaultTabDestination.buildRoute())

        val followingTabDestination = ParameterizedDestination.FollowList(
            uid = "uid-42",
            initialTab = ParameterizedDestination.FollowList.TAB_FOLLOWING
        )
        assertEquals("follow-list/uid-42/1", followingTabDestination.buildRoute())

        manager.navigateCommands.test {
            manager.navigate(defaultTabDestination)
            assertEquals(
                NavigationCommands.NavigateRouteCommand("follow-list/uid-42/0"),
                awaitItem()
            )

            manager.navigate(followingTabDestination)
            assertEquals(
                NavigationCommands.NavigateRouteCommand("follow-list/uid-42/1"),
                awaitItem()
            )
            cancelAndIgnoreRemainingEvents()
        }
    }
}