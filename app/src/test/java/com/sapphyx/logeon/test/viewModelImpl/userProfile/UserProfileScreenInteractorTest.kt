package com.sapphyx.logeon.test.viewModelImpl.userProfile

import androidx.lifecycle.SavedStateHandle
import androidx.media3.datasource.cache.CacheDataSource
import app.cash.turbine.test
import com.sapphyx.logeon.data.model.ShortVideo
import com.sapphyx.logeon.data.model.UserProfile
import com.sapphyx.logeon.data.repository.UserProfileState
import com.sapphyx.logeon.data.repository.UserRepository
import com.sapphyx.logeon.data.repository.UserShortsState
import com.sapphyx.logeon.data.repository.VideoRepository
import com.sapphyx.logeon.navigation.ParameterizedDestination
import com.sapphyx.logeon.viewModelImpl.profile.ProfileShortItem
import com.sapphyx.logeon.viewModelImpl.userProfile.UserProfileScreenAction
import com.sapphyx.logeon.viewModelImpl.userProfile.UserProfileScreenInteractor
import com.sapphyx.logeon.viewModelImpl.userProfile.UserProfileScreenResult
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class UserProfileScreenInteractorTest {

    private lateinit var userRepository: UserRepository
    private lateinit var videoRepository: VideoRepository
    private lateinit var cacheDataSourceFactory: CacheDataSource.Factory

    @Before
    fun setUp() {
        userRepository = mockk(relaxed = true)
        videoRepository = mockk(relaxed = true)
        cacheDataSourceFactory = mockk(relaxed = true)
        every { videoRepository.cacheDataSourceFactory } returns cacheDataSourceFactory
    }

    @Test
    fun `initResults emits ProfileError immediately when targetUid is missing or blank`() =
        runTest {
            val interactor = UserProfileScreenInteractor(
                savedStateHandle = SavedStateHandle(),
                userRepository = userRepository,
                videoRepository = videoRepository
            )

            val results = interactor.initResults().toList()
            assertEquals(
                listOf(UserProfileScreenResult.ProfileError("User profile not found.")),
                results
            )
        }

    @Test
    fun `initResults emits CacheFactoryReady and maps profile and shorts states`() = runTest {
        val savedStateHandle = SavedStateHandle(
            mapOf(ParameterizedDestination.UserProfile.ARG_UID to "uid-2")
        )
        val profile = UserProfile(uid = "uid-2", username = "alex")
        val short1 = ShortVideo(shortId = "s1", authorUid = "uid-2", durationMs = 12_000L)

        every { userRepository.observeUserProfile("uid-2") } returns flowOf(
            UserProfileState.Loading,
            UserProfileState.Success(profile),
            UserProfileState.NotFound,
            UserProfileState.Error("Profile error")
        )
        every { videoRepository.observeUserShorts("uid-2") } returns flowOf(
            UserShortsState.Loading,
            UserShortsState.Success(listOf(short1)),
            UserShortsState.Error("Shorts error")
        )
        every { videoRepository.formatDurationSeconds(12_000L) } returns "0:12"

        val interactor = UserProfileScreenInteractor(
            savedStateHandle = savedStateHandle,
            userRepository = userRepository,
            videoRepository = videoRepository
        )

        val results = interactor.initResults().toList()
        assertTrue(results.contains(UserProfileScreenResult.CacheFactoryReady(cacheDataSourceFactory)))
        assertTrue(results.contains(UserProfileScreenResult.ProfileLoading))
        assertTrue(results.contains(UserProfileScreenResult.ProfileLoaded(profile)))
        assertTrue(results.contains(UserProfileScreenResult.ProfileError("User profile not found.")))
        assertTrue(results.contains(UserProfileScreenResult.ProfileError("Profile error")))
        assertTrue(results.contains(UserProfileScreenResult.ShortsLoading))
        assertTrue(
            results.contains(
                UserProfileScreenResult.ShortsLoaded(
                    listOf(ProfileShortItem(shortVideo = short1, formattedDuration = "0:12"))
                )
            )
        )
        assertTrue(results.contains(UserProfileScreenResult.ShortsError("Shorts error")))
    }

    @Test
    fun `actionToResult maps BackClick, ShortClicked, and CloseShortPlayerClick`() = runTest {
        val interactor = UserProfileScreenInteractor(
            savedStateHandle = SavedStateHandle(
                mapOf(ParameterizedDestination.UserProfile.ARG_UID to "uid-2")
            ),
            userRepository = userRepository,
            videoRepository = videoRepository
        )
        val short1 = ShortVideo(shortId = "s1")

        interactor.actionToResult(UserProfileScreenAction.BackClick).test {
            assertEquals(UserProfileScreenResult.NavigateBack, awaitItem())
            awaitComplete()
        }

        interactor.actionToResult(UserProfileScreenAction.ShortClicked(short1)).test {
            assertEquals(UserProfileScreenResult.ShortPlayerOpened(short1), awaitItem())
            awaitComplete()
        }

        interactor.actionToResult(UserProfileScreenAction.CloseShortPlayerClick).test {
            assertEquals(UserProfileScreenResult.ShortPlayerClosed, awaitItem())
            awaitComplete()
        }
    }
}