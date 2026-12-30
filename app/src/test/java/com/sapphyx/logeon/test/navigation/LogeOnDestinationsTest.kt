package com.sapphyx.logeon.test.navigation

import com.sapphyx.logeon.navigation.LogeOnDestinations
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LogeOnDestinationsTest {

    @Test
    fun `every destination has a unique non-blank route`() {
        val routes = LogeOnDestinations.entries.map { it.route }
        assertTrue(routes.all { it.isNotBlank() })
        assertEquals(routes.size, routes.toSet().size)
    }

    @Test
    fun `destination routes match expected route constants`() {
        val expectedRoutes = mapOf(
            LogeOnDestinations.Login to "login",
            LogeOnDestinations.SignUp to "signup",
            LogeOnDestinations.VerifyEmail to "verify-email",
            LogeOnDestinations.ForgotPassword to "reset-password",
            LogeOnDestinations.Onboarding to "onboarding",
            LogeOnDestinations.Home to "home",
            LogeOnDestinations.Pulse to "pulse",
            LogeOnDestinations.Add to "add",
            LogeOnDestinations.Profile to "profile",
            LogeOnDestinations.Settings to "settings",
            LogeOnDestinations.UserSearch to "user-search"
        )

        assertEquals(expectedRoutes.keys, LogeOnDestinations.entries.toSet())
        expectedRoutes.forEach { (destination, expectedRoute) ->
            assertEquals(expectedRoute, destination.route)
        }
    }

    @Test
    fun `hasBottomNavigation is enabled only for primary bottom bar tabs`() {
        val expectedBottomNavDestinations = setOf(
            LogeOnDestinations.Home,
            LogeOnDestinations.Pulse,
            LogeOnDestinations.Add,
            LogeOnDestinations.Profile
        )

        val actualBottomNavDestinations = LogeOnDestinations.entries
            .filter { it.hasBottomNavigation }
            .toSet()

        assertEquals(expectedBottomNavDestinations, actualBottomNavDestinations)

        assertFalse(LogeOnDestinations.Login.hasBottomNavigation)
        assertFalse(LogeOnDestinations.SignUp.hasBottomNavigation)
        assertFalse(LogeOnDestinations.VerifyEmail.hasBottomNavigation)
        assertFalse(LogeOnDestinations.ForgotPassword.hasBottomNavigation)
        assertFalse(LogeOnDestinations.Onboarding.hasBottomNavigation)
        assertFalse(LogeOnDestinations.Settings.hasBottomNavigation)
        assertFalse(LogeOnDestinations.UserSearch.hasBottomNavigation)
    }

    @Test
    fun `every destination provides a non-null composable content lambda`() {
        LogeOnDestinations.entries.forEach { destination ->
            assertNotNull("Content lambda was null for ${destination.name}", destination.content)
        }
    }
}