package com.sapphyx.logeon.navigation

import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow

class NavigationManager {
    private val _commands = MutableSharedFlow<NavigationCommands>(extraBufferCapacity = 1)
    val navigateCommands = _commands.asSharedFlow()

    fun navigate(directions: LogeOnDestinations) {
        val navigationCommand = NavigationCommands.NavigateCommand(directions)
        _commands.tryEmit(navigationCommand)
    }

    fun navigate(destination: ParameterizedDestination) {
        _commands.tryEmit(NavigationCommands.NavigateRouteCommand(destination.buildRoute()))
    }

    fun navigateTab(directions: LogeOnDestinations) {
        _commands.tryEmit(NavigationCommands.NavigateTabCommand(directions))
    }

    fun navigateBack() {
        val popBackCommand = NavigationCommands.PopBackCommand
        _commands.tryEmit(popBackCommand)
    }
}

sealed interface NavigationCommands {
    data class NavigateCommand(val destination: LogeOnDestinations) : NavigationCommands
    data class NavigateTabCommand(val destination: LogeOnDestinations) : NavigationCommands
    data class NavigateRouteCommand(val route: String) : NavigationCommands
    data object PopBackCommand : NavigationCommands
}

sealed interface ParameterizedDestination {
    fun buildRoute(): String

    data class UserProfile(val uid: String) : ParameterizedDestination {
        override fun buildRoute(): String = createRoute(uid)

        companion object {
            const val ARG_UID = "uid"
            const val PATTERN = "user-profile/{$ARG_UID}"
            fun createRoute(uid: String): String = "user-profile/$uid"
        }
    }

    data class FollowList(
        val uid: String,
        val initialTab: Int = TAB_FOLLOWERS
    ) : ParameterizedDestination {
        override fun buildRoute(): String = createRoute(uid, initialTab)

        companion object {
            const val ARG_UID = "uid"
            const val ARG_INITIAL_TAB = "initialTab"
            const val TAB_FOLLOWERS = 0
            const val TAB_FOLLOWING = 1
            const val PATTERN = "follow-list/{$ARG_UID}/{$ARG_INITIAL_TAB}"
            fun createRoute(uid: String, initialTab: Int = TAB_FOLLOWERS): String =
                "follow-list/$uid/$initialTab"
        }
    }
}