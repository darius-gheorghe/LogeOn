package com.sapphyx.logeon.test.navigation

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.PlayArrow
import com.sapphyx.logeon.R
import com.sapphyx.logeon.navigation.LogeOnDestinations
import com.sapphyx.logeon.navigation.bottomNavigation.BottomNavItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BottomNavItemTest {

    private val allItems = listOf(
        BottomNavItem.Home,
        BottomNavItem.Pulse,
        BottomNavItem.Add,
        BottomNavItem.Profile
    )

    @Test
    fun `bottom nav items match corresponding LogeOnDestinations routes`() {
        assertEquals(LogeOnDestinations.Home.route, BottomNavItem.Home.route)
        assertEquals(LogeOnDestinations.Pulse.route, BottomNavItem.Pulse.route)
        assertEquals(LogeOnDestinations.Add.route, BottomNavItem.Add.route)
        assertEquals(LogeOnDestinations.Profile.route, BottomNavItem.Profile.route)
    }

    @Test
    fun `every bottom nav item maps to a destination with hasBottomNavigation enabled`() {
        val bottomNavRoutes = LogeOnDestinations.entries
            .filter { it.hasBottomNavigation }
            .map { it.route }
            .toSet()

        assertEquals(bottomNavRoutes, allItems.map { it.route }.toSet())
    }

    @Test
    fun `bottom nav items expose expected string resources and icons`() {
        assertEquals(R.string.home, BottomNavItem.Home.title)
        assertEquals(Icons.Default.Home, BottomNavItem.Home.icon)

        assertEquals(R.string.pulse, BottomNavItem.Pulse.title)
        assertEquals(Icons.Default.PlayArrow, BottomNavItem.Pulse.icon)

        assertEquals(R.string.add, BottomNavItem.Add.title)
        assertEquals(Icons.Default.Add, BottomNavItem.Add.icon)

        assertEquals(R.string.profile, BottomNavItem.Profile.title)
        assertEquals(Icons.Default.AccountCircle, BottomNavItem.Profile.icon)
    }

    @Test
    fun `bottom nav items have unique routes and titles`() {
        assertEquals(allItems.size, allItems.map { it.route }.toSet().size)
        assertEquals(allItems.size, allItems.map { it.title }.toSet().size)
        assertTrue(allItems.all { it.route.isNotBlank() })
    }
}