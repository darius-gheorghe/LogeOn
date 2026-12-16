package com.sapphyx.logeon.test.navigation

import app.cash.turbine.test
import com.sapphyx.logeon.navigation.LogeOnDestinations
import com.sapphyx.logeon.navigation.NavigationCommands
import com.sapphyx.logeon.navigation.NavigationManager
import com.sapphyx.logeon.navigation.ParameterizedDestination
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class NavigationManagerTest {

    @Test
    fun `navigate emits NavigateCommand for standard destination`() =
        runTest(UnconfinedTestDispatcher()) {
            val manager = NavigationManager()
            var emitted: NavigationCommands? = null
            val job = launch { emitted = manager.navigateCommands.first() }

            manager.navigate(LogeOnDestinations.UserSearch)
            job.join()

            assertEquals(
                NavigationCommands.NavigateCommand(LogeOnDestinations.UserSearch),
                emitted
            )
        }

    @Test
    fun `navigate emits NavigateRouteCommand for ParameterizedDestination UserProfile`() =
        runTest(UnconfinedTestDispatcher()) {
            val manager = NavigationManager()
            var emitted: NavigationCommands? = null
            val job = launch { emitted = manager.navigateCommands.first() }

            val destination = ParameterizedDestination.UserProfile(uid = "uid-42")
            assertEquals("user-profile/uid-42", destination.buildRoute())

            manager.navigate(destination)
            job.join()

            assertEquals(
                NavigationCommands.NavigateRouteCommand("user-profile/uid-42"),
                emitted
            )
        }

    @Test
    fun `navigateBack emits PopBackCommand`() = runTest(UnconfinedTestDispatcher()) {
        val manager = NavigationManager()
        var emitted: NavigationCommands? = null
        val job = launch { emitted = manager.navigateCommands.first() }

        manager.navigateBack()
        job.join()

        assertEquals(NavigationCommands.PopBackCommand, emitted)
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
    fun `navigate emits NavigateRouteCommand for ParameterizedDestination FollowList`() =
        runTest(UnconfinedTestDispatcher()) {
            val manager = NavigationManager()

            val defaultTabDestination = ParameterizedDestination.FollowList(uid = "uid-42")
            assertEquals("follow-list/uid-42/0", defaultTabDestination.buildRoute())

            val followersTabDestination = ParameterizedDestination.FollowList(
                uid = "uid-42",
                initialTab = ParameterizedDestination.FollowList.TAB_FOLLOWERS
            )
            assertEquals("follow-list/uid-42/1", followersTabDestination.buildRoute())

            manager.navigateCommands.test {
                manager.navigate(defaultTabDestination)
                assertEquals(
                    NavigationCommands.NavigateRouteCommand("follow-list/uid-42/0"),
                    awaitItem()
                )

                manager.navigate(followersTabDestination)
                assertEquals(
                    NavigationCommands.NavigateRouteCommand("follow-list/uid-42/1"),
                    awaitItem()
                )
                cancelAndIgnoreRemainingEvents()
            }
        }
}