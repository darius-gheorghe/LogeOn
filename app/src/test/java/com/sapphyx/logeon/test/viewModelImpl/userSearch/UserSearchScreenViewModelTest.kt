package com.sapphyx.logeon.test.viewModelImpl.userSearch

import com.sapphyx.logeon.data.model.UserProfile
import com.sapphyx.logeon.navigation.LogeOnDestinations
import com.sapphyx.logeon.navigation.NavigationManager
import com.sapphyx.logeon.navigation.ParameterizedDestination
import com.sapphyx.logeon.viewModelImpl.userSearch.UserSearchScreenInteractor
import com.sapphyx.logeon.viewModelImpl.userSearch.UserSearchScreenResult
import com.sapphyx.logeon.viewModelImpl.userSearch.UserSearchScreenState
import com.sapphyx.logeon.viewModelImpl.userSearch.UserSearchScreenViewModel
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class UserSearchScreenViewModelTest {

    private val testDispatcher = StandardTestDispatcher()
    private lateinit var interactor: UserSearchScreenInteractor
    private lateinit var navigationManager: NavigationManager
    private lateinit var viewModel: UserSearchScreenViewModel

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        interactor = mockk(relaxed = true)
        navigationManager = mockk(relaxed = true)
        every { interactor.initResults() } returns emptyFlow()

        viewModel = UserSearchScreenViewModel(
            interactor = interactor,
            navigationManager = navigationManager
        )
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `handleResult updates query, searching, loaded, error, and cleared states`() = runTest {
        val user = UserProfile(uid = "u2", username = "alex")

        val queryUpdated = viewModel.handleResult(
            UserSearchScreenState(errorMessage = "old"),
            UserSearchScreenResult.QueryUpdated("alex")
        )
        assertEquals("alex", queryUpdated.query)
        assertTrue(queryUpdated.isSearching)
        assertNull(queryUpdated.errorMessage)

        // Same normalized query ("alex" -> " @alex ") preserves existing isSearching and errorMessage
        val unchangedNormalized = viewModel.handleResult(
            UserSearchScreenState(
                query = "alex",
                isSearching = false,
                results = listOf(user),
                errorMessage = "Sticky error"
            ),
            UserSearchScreenResult.QueryUpdated(" @alex ")
        )
        assertEquals(" @alex ", unchangedNormalized.query)
        assertFalse(unchangedNormalized.isSearching)
        assertEquals(listOf(user), unchangedNormalized.results)
        assertEquals("Sticky error", unchangedNormalized.errorMessage)

        val prefixOnlyUpdated = viewModel.handleResult(
            queryUpdated,
            UserSearchScreenResult.QueryUpdated(" @ ")
        )
        assertEquals(" @ ", prefixOnlyUpdated.query)
        assertFalse(prefixOnlyUpdated.isSearching)
        assertTrue(prefixOnlyUpdated.results.isEmpty())
        assertNull(prefixOnlyUpdated.errorMessage)

        val searching = viewModel.handleResult(queryUpdated, UserSearchScreenResult.Searching)
        assertTrue(searching.isSearching)
        assertNull(searching.errorMessage)

        val loaded = viewModel.handleResult(
            searching,
            UserSearchScreenResult.SearchLoaded(listOf(user))
        )
        assertFalse(loaded.isSearching)
        assertEquals(listOf(user), loaded.results)
        assertNull(loaded.errorMessage)

        val errored = viewModel.handleResult(
            loaded,
            UserSearchScreenResult.SearchError("Search failed")
        )
        assertFalse(errored.isSearching)
        assertEquals("Search failed", errored.errorMessage)

        val cleared = viewModel.handleResult(errored, UserSearchScreenResult.SearchCleared)
        assertFalse(cleared.isSearching)
        assertTrue(cleared.results.isEmpty())
        assertNull(cleared.errorMessage)
    }

    @Test
    fun `handleResult navigates to Profile, UserProfile, and back`() = runTest {
        val initial = UserSearchScreenState(query = "alex")

        val afterCurrent = viewModel.handleResult(
            initial,
            UserSearchScreenResult.NavigateToUser(targetUid = "uid-1", isCurrentUser = true)
        )
        assertEquals(initial, afterCurrent)
        verify(exactly = 1) { navigationManager.navigateTab(LogeOnDestinations.Profile) }

        val afterOther = viewModel.handleResult(
            initial,
            UserSearchScreenResult.NavigateToUser(targetUid = "uid-2", isCurrentUser = false)
        )
        assertEquals(initial, afterOther)
        verify(exactly = 1) {
            navigationManager.navigate(ParameterizedDestination.UserProfile("uid-2"))
        }

        val afterBack = viewModel.handleResult(initial, UserSearchScreenResult.NavigateBack)
        assertEquals(initial, afterBack)
        verify(exactly = 1) { navigationManager.navigateBack() }
    }
}