package com.sapphyx.logeon.test.viewModelImpl.profile

import android.net.Uri
import androidx.media3.datasource.cache.CacheDataSource
import app.cash.turbine.test
import com.google.firebase.auth.FirebaseUser
import com.sapphyx.logeon.data.model.ShortVideo
import com.sapphyx.logeon.data.model.UserProfile
import com.sapphyx.logeon.data.repository.AuthenticationRepository
import com.sapphyx.logeon.data.repository.UpdateProfileResponse
import com.sapphyx.logeon.data.repository.UserProfileState
import com.sapphyx.logeon.data.repository.UserRepository
import com.sapphyx.logeon.data.repository.UserShortsState
import com.sapphyx.logeon.data.repository.VideoRepository
import com.sapphyx.logeon.data.repository.util.user.UsernameValidationResult
import com.sapphyx.logeon.viewModelImpl.profile.ProfileScreenAction
import com.sapphyx.logeon.viewModelImpl.profile.ProfileScreenInteractor
import com.sapphyx.logeon.viewModelImpl.profile.ProfileScreenResult
import com.sapphyx.logeon.viewModelImpl.profile.ProfileShortItem
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.Calendar
import java.util.TimeZone
import kotlin.time.Duration.Companion.milliseconds

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class ProfileScreenInteractorTest {

    private lateinit var authRepository: AuthenticationRepository
    private lateinit var userRepository: UserRepository
    private lateinit var videoRepository: VideoRepository
    private lateinit var cacheDataSourceFactory: CacheDataSource.Factory
    private lateinit var interactor: ProfileScreenInteractor

    @Before
    fun setUp() {
        authRepository = mockk()
        userRepository = mockk()
        videoRepository = mockk()
        cacheDataSourceFactory = mockk(relaxed = true)
        every { videoRepository.cacheDataSourceFactory } returns cacheDataSourceFactory
        interactor = ProfileScreenInteractor(authRepository, userRepository, videoRepository)
    }

    private fun utcMillis(year: Int, monthZeroBased: Int, day: Int): Long =
        Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply {
            clear()
            set(year, monthZeroBased, day)
        }.timeInMillis

    @Test
    fun `initResults emits LoadError when currentUser is null`() = runTest {
        every { authRepository.currentUser } returns null

        interactor.initResults().test {
            assertEquals(ProfileScreenResult.LoadError("User session expired."), awaitItem())
            awaitComplete()
        }
    }

    @Test
    fun `initResults emits VideoCacheReady, maps UserProfileState and UserShortsState, and calculates exact age`() =
        runTest {
            val mockUser: FirebaseUser = mockk { every { uid } returns "uid-1" }
            val birthMillis = utcMillis(2000, Calendar.JUNE, 15)
            val profile = UserProfile(
                uid = "uid-1",
                username = "alex",
                displayName = "Alex",
                bio = "Bio",
                country = "Romania",
                dateOfBirthMillis = birthMillis
            )
            val short1 = ShortVideo(shortId = "s1", authorUid = "uid-1", durationMs = 15_000L)

            every { authRepository.currentUser } returns mockUser
            every { userRepository.observeUserProfile("uid-1") } returns flowOf(
                UserProfileState.Loading,
                UserProfileState.Success(profile)
            )
            every { videoRepository.observeUserShorts("uid-1") } returns flowOf(
                UserShortsState.Loading,
                UserShortsState.Success(listOf(short1))
            )
            every { videoRepository.formatDurationSeconds(15_000L) } returns "0:15"

            // One month before 26th birthday -> should still be 25
            interactor.currentTimeMillisProvider = { utcMillis(2026, Calendar.MAY, 15) }
            val resultsBeforeMonth = interactor.initResults().toList()
            assertTrue(
                resultsBeforeMonth.contains(
                    ProfileScreenResult.VideoCacheReady(cacheDataSourceFactory)
                )
            )
            assertTrue(resultsBeforeMonth.contains(ProfileScreenResult.Loading))
            assertTrue(
                resultsBeforeMonth.contains(
                    ProfileScreenResult.ProfileLoaded(profile = profile, age = 25)
                )
            )
            assertTrue(resultsBeforeMonth.contains(ProfileScreenResult.ShortsLoading))
            assertTrue(
                resultsBeforeMonth.contains(
                    ProfileScreenResult.ShortsLoaded(
                        listOf(ProfileShortItem(shortVideo = short1, formattedDuration = "0:15"))
                    )
                )
            )

            // One day before 26th birthday -> should still be 25
            interactor.currentTimeMillisProvider = { utcMillis(2026, Calendar.JUNE, 14) }
            val resultsBeforeDay = interactor.initResults().toList()
            assertTrue(
                resultsBeforeDay.contains(
                    ProfileScreenResult.ProfileLoaded(profile = profile, age = 25)
                )
            )

            // On 26th birthday -> should be 26
            interactor.currentTimeMillisProvider = { utcMillis(2026, Calendar.JUNE, 15) }
            val resultsOnBirthday = interactor.initResults().toList()
            assertTrue(
                resultsOnBirthday.contains(
                    ProfileScreenResult.ProfileLoaded(profile = profile, age = 26)
                )
            )
        }

    @Test
    fun `initResults maps NotFound, Profile Error, and Shorts Error states properly`() = runTest {
        val mockUser: FirebaseUser = mockk { every { uid } returns "uid-1" }
        every { authRepository.currentUser } returns mockUser
        every { userRepository.observeUserProfile("uid-1") } returns flowOf(
            UserProfileState.NotFound,
            UserProfileState.Error("Network error")
        )
        every { videoRepository.observeUserShorts("uid-1") } returns flowOf(
            UserShortsState.Error("Shorts failed")
        )

        val results = interactor.initResults().toList()
        assertTrue(results.contains(ProfileScreenResult.VideoCacheReady(cacheDataSourceFactory)))
        assertTrue(results.contains(ProfileScreenResult.LoadError("Profile not found.")))
        assertTrue(results.contains(ProfileScreenResult.LoadError("Network error")))
        assertTrue(results.contains(ProfileScreenResult.ShortsLoadError("Shorts failed")))
    }

    @Test
    fun `UsernameChanged marks unchanged username without calling checkUsernameAvailable`() =
        runTest {
            interactor.actionToResult(
                ProfileScreenAction.UsernameChanged(username = "Alex", currentUsername = "alex")
            ).test {
                assertEquals(ProfileScreenResult.EditUsernameUpdated("alex"), awaitItem())
                assertEquals(
                    ProfileScreenResult.EditUsernameChecked(
                        checkedUsername = "alex",
                        validationResult = UsernameValidationResult.CORRECT,
                        isUnchanged = true
                    ),
                    awaitItem()
                )
                awaitComplete()
            }

            coVerify(exactly = 0) { userRepository.checkUsernameAvailable(any()) }
        }

    @Test
    fun `UsernameChanged debounces and checks availability when username differs`() = runTest {
        coEvery { userRepository.checkUsernameAvailable("alex_new") } returns UsernameValidationResult.CORRECT

        interactor.actionToResult(
            ProfileScreenAction.UsernameChanged(username = "Alex_New", currentUsername = "alex")
        ).test {
            assertEquals(ProfileScreenResult.EditUsernameUpdated("alex_new"), awaitItem())
            expectNoEvents()
            advanceTimeBy(400L.milliseconds)
            assertEquals(
                ProfileScreenResult.EditUsernameChecked(
                    checkedUsername = "alex_new",
                    validationResult = UsernameValidationResult.CORRECT,
                    isUnchanged = false
                ),
                awaitItem()
            )
            awaitComplete()
        }

        coVerify(exactly = 1) { userRepository.checkUsernameAvailable("alex_new") }
    }

    @Test
    fun `SaveProfileClick maps repository UpdateProfileResponse states`() = runTest {
        val mockUser: FirebaseUser = mockk { every { uid } returns "uid-1" }
        every { authRepository.currentUser } returns mockUser
        every {
            userRepository.updateUserProfile(
                uid = "uid-1",
                oldUsername = "alex",
                newUsername = "alex_new",
                displayName = "Alex",
                bio = "Hello",
                country = "Romania",
                photoUrl = null
            )
        } returns flowOf(
            UpdateProfileResponse.Loading,
            UpdateProfileResponse.UsernameError(UsernameValidationResult.ALREADY_TAKEN),
            UpdateProfileResponse.CountryRequired,
            UpdateProfileResponse.Error("Save failed"),
            UpdateProfileResponse.Success
        )

        interactor.actionToResult(
            ProfileScreenAction.SaveProfileClick(
                oldUsername = "alex",
                newUsername = "alex_new",
                displayName = "Alex",
                bio = "Hello",
                country = "Romania"
            )
        ).test {
            assertEquals(ProfileScreenResult.Saving, awaitItem())
            assertEquals(ProfileScreenResult.Saving, awaitItem())
            assertEquals(
                ProfileScreenResult.SaveUsernameError(UsernameValidationResult.ALREADY_TAKEN),
                awaitItem()
            )
            assertEquals(ProfileScreenResult.SaveCountryError, awaitItem())
            assertEquals(ProfileScreenResult.SaveError("Save failed"), awaitItem())
            assertEquals(ProfileScreenResult.SaveSuccess, awaitItem())
            awaitComplete()
        }
    }

    @Test
    fun `SaveProfileClick uploads selectedPhotoUri and passes download URL to updateUserProfile`() =
        runTest {
            val mockUser: FirebaseUser = mockk { every { uid } returns "uid-1" }
            val photoUri = Uri.parse("content://media/external/images/media/1")
            val uploadedUrl = "https://googleapis.com"
            every { authRepository.currentUser } returns mockUser
            coEvery { userRepository.uploadProfilePhoto("uid-1", photoUri) } returns uploadedUrl
            every {
                userRepository.updateUserProfile(
                    uid = "uid-1",
                    oldUsername = "alex",
                    newUsername = "alex",
                    displayName = "Alex",
                    bio = "Hello",
                    country = "Romania",
                    photoUrl = uploadedUrl
                )
            } returns flowOf(UpdateProfileResponse.Success)
            interactor.actionToResult(
                ProfileScreenAction.SaveProfileClick(
                    oldUsername = "alex",
                    newUsername = "alex",
                    displayName = "Alex",
                    bio = "Hello",
                    country = "Romania",
                    currentPhotoUrl = null,
                    selectedPhotoUri = photoUri,
                    removePhoto = false
                )
            ).test {
                assertEquals(ProfileScreenResult.Saving, awaitItem())
                assertEquals(ProfileScreenResult.SaveSuccess, awaitItem())
                awaitComplete()
            }
            coVerify(exactly = 1) { userRepository.uploadProfilePhoto("uid-1", photoUri) }
        }

    @Test
    fun `SaveProfileClick deletes photo and clears photoUrl when removePhoto is true`() = runTest {
        val mockUser: FirebaseUser = mockk { every { uid } returns "uid-1" }
        every { authRepository.currentUser } returns mockUser
        coEvery { userRepository.deleteProfilePhoto("uid-1") } returns Unit
        every {
            userRepository.updateUserProfile(
                uid = "uid-1",
                oldUsername = "alex",
                newUsername = "alex",
                displayName = "Alex",
                bio = "Hello",
                country = "Romania",
                photoUrl = null
            )
        } returns flowOf(UpdateProfileResponse.Success)
        interactor.actionToResult(
            ProfileScreenAction.SaveProfileClick(
                oldUsername = "alex",
                newUsername = "alex",
                displayName = "Alex",
                bio = "Hello",
                country = "Romania",
                currentPhotoUrl = "googleapis.com",
                selectedPhotoUri = null,
                removePhoto = true
            )
        ).test {
            assertEquals(ProfileScreenResult.Saving, awaitItem())
            assertEquals(ProfileScreenResult.SaveSuccess, awaitItem())
            awaitComplete()
        }
        coVerify(exactly = 1) { userRepository.deleteProfilePhoto("uid-1") }
    }

    @Test
    fun `SaveProfileClick emits SaveError when uploadProfilePhoto throws`() = runTest {
        val mockUser: FirebaseUser = mockk { every { uid } returns "uid-1" }
        val photoUri = Uri.parse("content://media/external/images/media/1")
        every { authRepository.currentUser } returns mockUser
        coEvery {
            userRepository.uploadProfilePhoto(
                "uid-1",
                photoUri
            )
        } throws RuntimeException("Upload failed")
        interactor.actionToResult(
            ProfileScreenAction.SaveProfileClick(
                oldUsername = "alex",
                newUsername = "alex",
                displayName = "Alex",
                bio = "Hello",
                country = "Romania",
                selectedPhotoUri = photoUri
            )
        ).test {
            assertEquals(ProfileScreenResult.Saving, awaitItem())
            assertEquals(ProfileScreenResult.SaveError("Upload failed"), awaitItem())
            awaitComplete()
        }
        verify(exactly = 0) {
            userRepository.updateUserProfile(any(), any(), any(), any(), any(), any(), any())
        }
    }

    @Test
    fun `SaveProfileClick emits default SaveError when photo exception has null message`() =
        runTest {
            val mockUser: FirebaseUser = mockk { every { uid } returns "uid-1" }
            every { authRepository.currentUser } returns mockUser
            coEvery { userRepository.deleteProfilePhoto("uid-1") } throws RuntimeException()
            interactor.actionToResult(
                ProfileScreenAction.SaveProfileClick(
                    oldUsername = "alex",
                    newUsername = "alex",
                    displayName = "Alex",
                    bio = "Hello",
                    country = "Romania",
                    removePhoto = true
                )
            ).test {
                assertEquals(ProfileScreenResult.Saving, awaitItem())
                assertEquals(
                    ProfileScreenResult.SaveError("Failed to update profile photo"),
                    awaitItem()
                )
                awaitComplete()
            }
        }

    @Test
    fun `SettingsClick emits ProfileScreenResult NavigateToSettings`() = runTest {
        interactor.actionToResult(ProfileScreenAction.SettingsClick).test {
            assertEquals(ProfileScreenResult.NavigateToSettings, awaitItem())
            awaitComplete()
        }
    }

    @Test
    fun `UsernameChanged emits only EditUsernameUpdated and skips check when blank`() = runTest {
        interactor.actionToResult(
            ProfileScreenAction.UsernameChanged(username = "   ", currentUsername = "alex")
        ).test {
            assertEquals(ProfileScreenResult.EditUsernameUpdated("   "), awaitItem())
            awaitComplete()
        }
        coVerify(exactly = 0) { userRepository.checkUsernameAvailable(any()) }
    }

    @Test
    fun `SaveProfileClick emits SaveError when currentUser is null`() = runTest {
        every { authRepository.currentUser } returns null
        interactor.actionToResult(
            ProfileScreenAction.SaveProfileClick(
                oldUsername = "alex",
                newUsername = "alex_new",
                displayName = "Alex",
                bio = "Hello",
                country = "Romania"
            )
        ).test {
            assertEquals(ProfileScreenResult.SaveError("User session expired."), awaitItem())
            awaitComplete()
        }
        verify(exactly = 0) {
            userRepository.updateUserProfile(any(), any(), any(), any(), any(), any(), any())
        }
    }

    @Test
    fun `simple UI actions and Shorts player actions map to expected results`() = runTest {
        val photoUri = Uri.parse("content://media/external/images/media/42")
        val shortVideo = ShortVideo(shortId = "s1", authorUid = "uid-1")
        interactor.actionToResult(ProfileScreenAction.EditClick).test {
            assertEquals(ProfileScreenResult.EditModeStarted, awaitItem())
            awaitComplete()
        }
        interactor.actionToResult(ProfileScreenAction.CancelEditClick).test {
            assertEquals(ProfileScreenResult.EditModeCancelled, awaitItem())
            awaitComplete()
        }
        interactor.actionToResult(ProfileScreenAction.DisplayNameChanged("New Name")).test {
            assertEquals(ProfileScreenResult.EditDisplayNameUpdated("New Name"), awaitItem())
            awaitComplete()
        }
        interactor.actionToResult(ProfileScreenAction.BioChanged("New Bio")).test {
            assertEquals(ProfileScreenResult.EditBioUpdated("New Bio"), awaitItem())
            awaitComplete()
        }
        interactor.actionToResult(ProfileScreenAction.CountrySelected("Germany")).test {
            assertEquals(ProfileScreenResult.EditCountryUpdated("Germany"), awaitItem())
            awaitComplete()
        }
        interactor.actionToResult(ProfileScreenAction.PhotoSelected(photoUri)).test {
            assertEquals(ProfileScreenResult.EditPhotoUpdated(photoUri), awaitItem())
            awaitComplete()
        }
        interactor.actionToResult(ProfileScreenAction.PhotoSelected(null)).test {
            awaitComplete()
        }
        interactor.actionToResult(ProfileScreenAction.RemovePhotoClick).test {
            assertEquals(ProfileScreenResult.EditPhotoRemoved, awaitItem())
            awaitComplete()
        }
        interactor.actionToResult(ProfileScreenAction.ShortClicked(shortVideo)).test {
            assertEquals(ProfileScreenResult.OpenShortPlayer(shortVideo), awaitItem())
            awaitComplete()
        }
        interactor.actionToResult(ProfileScreenAction.CloseShortPlayerClick).test {
            assertEquals(ProfileScreenResult.CloseShortPlayer, awaitItem())
            awaitComplete()
        }
    }

    @Test
    fun `DeleteShortClick covers success, null user, custom error message, and null error message`() =
        runTest {
            val mockUser: FirebaseUser = mockk { every { uid } returns "uid-1" }
            every { authRepository.currentUser } returns mockUser
            coEvery { videoRepository.deleteShort(uid = "uid-1", shortId = "s1") } returns Unit
            interactor.actionToResult(ProfileScreenAction.DeleteShortClick("s1")).test {
                assertEquals(ProfileScreenResult.DeletingShort, awaitItem())
                assertEquals(ProfileScreenResult.DeleteShortSuccess, awaitItem())
                awaitComplete()
            }
            coVerify(exactly = 1) { videoRepository.deleteShort(uid = "uid-1", shortId = "s1") }
            // Null currentUser branch
            every { authRepository.currentUser } returns null
            interactor.actionToResult(ProfileScreenAction.DeleteShortClick("s1")).test {
                assertEquals(
                    ProfileScreenResult.DeleteShortError("User session expired."),
                    awaitItem()
                )
                awaitComplete()
            }
            // Custom exception message branch
            every { authRepository.currentUser } returns mockUser
            coEvery {
                videoRepository.deleteShort(uid = "uid-1", shortId = "s2")
            } throws RuntimeException("Permission denied")
            interactor.actionToResult(ProfileScreenAction.DeleteShortClick("s2")).test {
                assertEquals(ProfileScreenResult.DeletingShort, awaitItem())
                assertEquals(
                    ProfileScreenResult.DeleteShortError("Permission denied"),
                    awaitItem()
                )
                awaitComplete()
            }
            // Null exception message fallback branch
            coEvery {
                videoRepository.deleteShort(uid = "uid-1", shortId = "s3")
            } throws RuntimeException()
            interactor.actionToResult(ProfileScreenAction.DeleteShortClick("s3")).test {
                assertEquals(ProfileScreenResult.DeletingShort, awaitItem())
                assertEquals(
                    ProfileScreenResult.DeleteShortError("Failed to delete Short."),
                    awaitItem()
                )
                awaitComplete()
            }
        }

    @Test
    fun `initResults sets age to null when dateOfBirthMillis is zero or negative`() = runTest {
        val mockUser: FirebaseUser = mockk { every { uid } returns "uid-1" }
        val profile = UserProfile(
            uid = "uid-1",
            username = "alex",
            displayName = "Alex",
            bio = "Bio",
            country = "Romania",
            dateOfBirthMillis = 0L
        )
        every { authRepository.currentUser } returns mockUser
        every { userRepository.observeUserProfile("uid-1") } returns flowOf(
            UserProfileState.Success(profile)
        )
        every { videoRepository.observeUserShorts("uid-1") } returns flowOf()
        val results = interactor.initResults().toList()
        assertTrue(
            results.contains(
                ProfileScreenResult.ProfileLoaded(
                    profile = profile,
                    age = null
                )
            )
        )
    }

    @Test
    fun `initResults clamps age to 0 when dateOfBirthMillis is in the future`() = runTest {
        val mockUser: FirebaseUser = mockk { every { uid } returns "uid-1" }
        val futureBirthMillis = utcMillis(2030, Calendar.JANUARY, 1)
        val profile = UserProfile(
            uid = "uid-1",
            username = "alex",
            displayName = "Alex",
            bio = "Bio",
            country = "Romania",
            dateOfBirthMillis = futureBirthMillis
        )
        every { authRepository.currentUser } returns mockUser
        every { userRepository.observeUserProfile("uid-1") } returns flowOf(
            UserProfileState.Success(profile)
        )
        every { videoRepository.observeUserShorts("uid-1") } returns flowOf()
        interactor.currentTimeMillisProvider = { utcMillis(2026, Calendar.NOVEMBER, 28) }
        val results = interactor.initResults().toList()
        assertTrue(results.contains(ProfileScreenResult.ProfileLoaded(profile = profile, age = 0)))
    }

    @Test
    fun `UsernameChanged trims whitespace before checking availability`() = runTest {
        coEvery { userRepository.checkUsernameAvailable("alex_new") } returns UsernameValidationResult.CORRECT
        interactor.actionToResult(
            ProfileScreenAction.UsernameChanged(username = "  Alex_New  ", currentUsername = "alex")
        ).test {
            assertEquals(ProfileScreenResult.EditUsernameUpdated("  alex_new  "), awaitItem())
            advanceTimeBy(400L.milliseconds)
            assertEquals(
                ProfileScreenResult.EditUsernameChecked(
                    checkedUsername = "  alex_new  ",
                    validationResult = UsernameValidationResult.CORRECT,
                    isUnchanged = false
                ),
                awaitItem()
            )
            awaitComplete()
        }
        coVerify(exactly = 1) { userRepository.checkUsernameAvailable("alex_new") }
    }
}