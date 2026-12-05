package com.sapphyx.logeon.test.viewModelImpl.userProfile

import androidx.media3.datasource.cache.CacheDataSource
import com.sapphyx.logeon.data.model.ShortVideo
import com.sapphyx.logeon.data.model.UserProfile
import com.sapphyx.logeon.navigation.NavigationManager
import com.sapphyx.logeon.viewModelImpl.profile.ProfileShortItem
import com.sapphyx.logeon.viewModelImpl.userProfile.UserProfileScreenInteractor
import com.sapphyx.logeon.viewModelImpl.userProfile.UserProfileScreenResult
import com.sapphyx.logeon.viewModelImpl.userProfile.UserProfileScreenState
import com.sapphyx.logeon.viewModelImpl.userProfile.UserProfileScreenViewModel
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
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.Calendar
import java.util.TimeZone

@OptIn(ExperimentalCoroutinesApi::class)
class UserProfileScreenViewModelTest {

    private val testDispatcher = StandardTestDispatcher()
    private lateinit var interactor: UserProfileScreenInteractor
    private lateinit var navigationManager: NavigationManager
    private lateinit var viewModel: UserProfileScreenViewModel

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        interactor = mockk(relaxed = true)
        navigationManager = mockk(relaxed = true)
        every { interactor.initResults() } returns emptyFlow()

        viewModel = UserProfileScreenViewModel(
            interactor = interactor,
            navigationManager = navigationManager
        )
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `handleResult updates cache factory, profile loading, loaded with age, and error states`() =
        runTest {
            val factory: CacheDataSource.Factory = mockk()
            val dobMillis = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply {
                clear()
                set(2000, Calendar.JANUARY, 1)
            }.timeInMillis
            val profile = UserProfile(
                uid = "uid-2",
                username = "alex",
                dateOfBirthMillis = dobMillis
            )

            val withFactory = viewModel.handleResult(
                UserProfileScreenState(),
                UserProfileScreenResult.CacheFactoryReady(factory)
            )
            assertSame(factory, withFactory.cacheDataSourceFactory)

            val profileLoading = viewModel.handleResult(
                withFactory.copy(loadError = "old"),
                UserProfileScreenResult.ProfileLoading
            )
            assertTrue(profileLoading.isLoading)
            assertNull(profileLoading.loadError)

            val profileLoaded = viewModel.handleResult(
                profileLoading,
                UserProfileScreenResult.ProfileLoaded(profile)
            )
            assertFalse(profileLoaded.isLoading)
            assertNull(profileLoaded.loadError)
            assertEquals(profile, profileLoaded.profile)
            assertEquals(profile.calculateAge(), profileLoaded.age)

            val profileError = viewModel.handleResult(
                profileLoaded,
                UserProfileScreenResult.ProfileError("Not found")
            )
            assertFalse(profileError.isLoading)
            assertEquals("Not found", profileError.loadError)
        }

    @Test
    fun `handleResult updates shorts states, short player dialog, and back navigation`() =
        runTest {
            val short1 = ShortVideo(shortId = "s1", authorUid = "uid-2")
            val item = ProfileShortItem(shortVideo = short1, formattedDuration = "0:15")

            val shortsLoading = viewModel.handleResult(
                UserProfileScreenState(isLoading = false, shortsLoadError = "old"),
                UserProfileScreenResult.ShortsLoading
            )
            assertTrue(shortsLoading.isShortsLoading)
            assertNull(shortsLoading.shortsLoadError)

            val shortsLoaded = viewModel.handleResult(
                shortsLoading,
                UserProfileScreenResult.ShortsLoaded(listOf(item))
            )
            assertFalse(shortsLoaded.isShortsLoading)
            assertNull(shortsLoaded.shortsLoadError)
            assertEquals(listOf(item), shortsLoaded.userShorts)

            val shortsError = viewModel.handleResult(
                shortsLoaded,
                UserProfileScreenResult.ShortsError("Failed to load shorts")
            )
            assertFalse(shortsError.isShortsLoading)
            assertEquals("Failed to load shorts", shortsError.shortsLoadError)

            val playerOpened = viewModel.handleResult(
                shortsError,
                UserProfileScreenResult.ShortPlayerOpened(short1)
            )
            assertEquals(short1, playerOpened.activeShort)

            val playerClosed = viewModel.handleResult(
                playerOpened,
                UserProfileScreenResult.ShortPlayerClosed
            )
            assertNull(playerClosed.activeShort)

            val afterBack = viewModel.handleResult(
                playerClosed,
                UserProfileScreenResult.NavigateBack
            )
            assertEquals(playerClosed, afterBack)
            verify(exactly = 1) { navigationManager.navigateBack() }
        }
}