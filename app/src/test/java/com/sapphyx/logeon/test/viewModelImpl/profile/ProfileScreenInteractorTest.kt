package com.sapphyx.logeon.test.viewModelImpl.profile

import android.net.Uri
import androidx.media3.datasource.cache.CacheDataSource
import app.cash.turbine.test
import com.google.firebase.auth.FirebaseUser
import com.sapphyx.logeon.data.model.ShortComment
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
import io.mockk.coJustRun
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.take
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

    @Test
    fun `initResults emits LoadError when currentUser is null`() = runTest {
        every { authRepository.currentUser } returns null

        interactor.initResults().test {
            assertEquals(ProfileScreenResult.LoadError("User session expired."), awaitItem())
            awaitComplete()
        }
    }

    @Test
    fun `initResults emits VideoCacheReady and maps UserProfileState and UserShortsState`() =
        runTest {
            val mockUser: FirebaseUser = mockk { every { uid } returns "uid-1" }
            val profile = UserProfile(
                uid = "uid-1",
                username = "alex",
                displayName = "Alex",
                bio = "Bio",
                country = "Romania",
                dateOfBirthMillis = utcMillis(2000, Calendar.JUNE, 15)
            )
            val short1 = ShortVideo(shortId = "s1", authorUid = "uid-1", durationMs = 15_000L)

            every { authRepository.currentUser } returns mockUser
            every { userRepository.observeUserProfile("uid-1") } returns flowOf(
                UserProfileState.Loading,
                UserProfileState.Success(profile)
            )
            every { videoRepository.observeUserShorts("uid-1") } returns flowOf(
                UserShortsState.Loading,
                UserShortsState.Success(listOf(short1)),
                UserShortsState.Success(emptyList())
            )
            every { videoRepository.formatDurationSeconds(15_000L) } returns "0:15"
            coEvery {
                videoRepository.getLikedShortIds("uid-1", listOf("s1"))
            } returns setOf("s1")

            // 1 cache + 2 profile + 3 shorts + 1 initial CommentsUpdated(emptyList()) = 7
            val results = interactor.initResults().take(7).toList()

            assertTrue(results.contains(ProfileScreenResult.VideoCacheReady(cacheDataSourceFactory)))
            assertTrue(results.contains(ProfileScreenResult.Loading))
            assertTrue(
                results.contains(
                    ProfileScreenResult.ProfileLoaded(
                        profile = profile,
                        age = profile.calculateAge()
                    )
                )
            )
            assertTrue(results.contains(ProfileScreenResult.ShortsLoading))
            assertTrue(
                results.contains(
                    ProfileScreenResult.ShortsLoaded(
                        shortItems = listOf(
                            ProfileShortItem(
                                shortVideo = short1,
                                formattedDuration = "0:15"
                            )
                        ),
                        likedShortIds = setOf("s1")
                    )
                )
            )
            assertTrue(
                results.contains(
                    ProfileScreenResult.ShortsLoaded(
                        shortItems = emptyList(),
                        likedShortIds = emptySet()
                    )
                )
            )
            assertTrue(results.contains(ProfileScreenResult.CommentsUpdated(emptyList())))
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

        // 1 cache + 2 profile + 1 shorts + 1 initial CommentsUpdated = 5
        val results = interactor.initResults().take(5).toList()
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

        coJustRun {
            videoRepository.syncAuthorProfileOnShorts(
                authorUid = "uid-1",
                username = "alex_new",
                displayName = "Alex",
                photoUrl = null
            )
        }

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

        coVerify(exactly = 1) {
            videoRepository.syncAuthorProfileOnShorts(
                authorUid = "uid-1",
                username = "alex_new",
                displayName = "Alex",
                photoUrl = null
            )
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

            coJustRun {
                videoRepository.syncAuthorProfileOnShorts(
                    authorUid = "uid-1",
                    username = "alex",
                    displayName = "Alex",
                    photoUrl = uploadedUrl
                )
            }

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
            coVerify(exactly = 1) {
                videoRepository.syncAuthorProfileOnShorts(
                    authorUid = "uid-1",
                    username = "alex",
                    displayName = "Alex",
                    photoUrl = uploadedUrl
                )
            }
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

        coJustRun {
            videoRepository.syncAuthorProfileOnShorts(
                authorUid = "uid-1",
                username = "alex",
                displayName = "Alex",
                photoUrl = null
            )
        }

        interactor.actionToResult(
            ProfileScreenAction.SaveProfileClick(
                oldUsername = "alex",
                newUsername = "alex",
                displayName = "Alex",
                bio = "Hello",
                country = "Romania",
                currentPhotoUrl = "https://googleapis.com",
                selectedPhotoUri = null,
                removePhoto = true
            )
        ).test {
            assertEquals(ProfileScreenResult.Saving, awaitItem())
            assertEquals(ProfileScreenResult.SaveSuccess, awaitItem())
            awaitComplete()
        }
        coVerify(exactly = 1) { userRepository.deleteProfilePhoto("uid-1") }
        coVerify(exactly = 1) {
            videoRepository.syncAuthorProfileOnShorts(
                authorUid = "uid-1",
                username = "alex",
                displayName = "Alex",
                photoUrl = null
            )
        }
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
    fun `simple UI actions, Shorts player actions, and comment sheet actions map to expected results`() =
        runTest {
            val mockUser: FirebaseUser = mockk { every { uid } returns "uid-1" }
            every { authRepository.currentUser } returns mockUser
            every { userRepository.observeUserProfile("uid-1") } returns flowOf()
            every { videoRepository.observeUserShorts("uid-1") } returns flowOf()
            val photoUri = Uri.parse("content://media/external/images/media/42")
            val shortVideo = ShortVideo(shortId = "s1", authorUid = "uid-1")
            val comment = ShortComment(commentId = "c1", shortId = "s1", text = "Awesome!")
            every { videoRepository.observeShortComments("s1") } returns flowOf(listOf(comment))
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
            interactor.actionToResult(ProfileScreenAction.OpenCommentsClick(shortVideo)).test {
                assertEquals(ProfileScreenResult.CommentsSheetOpened(shortVideo), awaitItem())
                awaitComplete()
            }
            // CacheFactoryReady + CommentsUpdated(listOf(comment)) = 2 emissions
            val activeCommentsResults = interactor.initResults().take(2).toList()
            assertTrue(
                activeCommentsResults.contains(
                    ProfileScreenResult.CommentsUpdated(listOf(comment))
                )
            )
            // Error in observeShortComments falls back to emptyList()
            every { videoRepository.observeShortComments("s1") } returns flow {
                throw RuntimeException("Stream failed")
            }
            val errorCommentsResults = interactor.initResults().take(2).toList()
            assertTrue(
                errorCommentsResults.contains(
                    ProfileScreenResult.CommentsUpdated(emptyList())
                )
            )
            interactor.actionToResult(ProfileScreenAction.CommentInputChanged("typed")).test {
                assertEquals(ProfileScreenResult.CommentInputUpdated("typed"), awaitItem())
                awaitComplete()
            }
            interactor.actionToResult(ProfileScreenAction.DismissCommentsClick).test {
                assertEquals(ProfileScreenResult.CommentsSheetDismissed, awaitItem())
                awaitComplete()
            }
            interactor.actionToResult(ProfileScreenAction.CloseShortPlayerClick).test {
                assertEquals(ProfileScreenResult.CloseShortPlayer, awaitItem())
                awaitComplete()
            }
        }

    @Test
    fun `ToggleLikeClick emits optimistic LikeUpdated, rolls back on failure, and ignores when signed out`() =
        runTest {
            val mockUser: FirebaseUser = mockk { every { uid } returns "uid-1" }
            every { authRepository.currentUser } returns mockUser
            val short1 = ShortVideo(shortId = "s1", authorUid = "uid-1")
            coEvery { videoRepository.toggleShortLike("uid-1", short1, false) } returns true
            interactor.actionToResult(ProfileScreenAction.ToggleLikeClick(short1, false)).test {
                assertEquals(
                    ProfileScreenResult.LikeUpdated(
                        shortId = "s1",
                        isLiked = true,
                        deltaCount = 1L
                    ),
                    awaitItem()
                )
                awaitComplete()
            }
            coEvery {
                videoRepository.toggleShortLike("uid-1", short1, true)
            } throws RuntimeException("Network error")
            interactor.actionToResult(ProfileScreenAction.ToggleLikeClick(short1, true)).test {
                assertEquals(
                    ProfileScreenResult.LikeUpdated(
                        shortId = "s1",
                        isLiked = false,
                        deltaCount = -1L
                    ),
                    awaitItem()
                )
                assertEquals(
                    ProfileScreenResult.LikeUpdated(
                        shortId = "s1",
                        isLiked = true,
                        deltaCount = 1L
                    ),
                    awaitItem()
                )
                awaitComplete()
            }
            every { authRepository.currentUser } returns null
            interactor.actionToResult(ProfileScreenAction.ToggleLikeClick(short1, false)).test {
                awaitComplete()
            }
        }

    @Test
    fun `SubmitCommentClick resolves profile, posts comment, and handles blank or error states`() =
        runTest {
            val mockUser: FirebaseUser = mockk(relaxed = true) { every { uid } returns "uid-1" }
            every { authRepository.currentUser } returns mockUser
            val short1 = ShortVideo(shortId = "s1", authorUid = "uid-1")
            val cachedProfile = UserProfile(uid = "uid-1", username = "alex")
            // Blank text -> no-op
            interactor.actionToResult(ProfileScreenAction.SubmitCommentClick(short1, "   ")).test {
                awaitComplete()
            }
            // Cached profile fast-path
            every { userRepository.getCachedUserProfile("uid-1") } returns cachedProfile
            coEvery {
                videoRepository.addComment(
                    short1,
                    cachedProfile,
                    "My comment"
                )
            } returns ShortComment()
            interactor.actionToResult(
                ProfileScreenAction.SubmitCommentClick(short1, "  My comment  ")
            ).test {
                assertEquals(ProfileScreenResult.CommentSubmitting, awaitItem())
                assertEquals(ProfileScreenResult.CommentSubmitted("s1"), awaitItem())
                awaitComplete()
            }
            // Repository failure with custom & null message
            coEvery {
                videoRepository.addComment(short1, cachedProfile, "Fail 1")
            } throws RuntimeException("Custom error")
            interactor.actionToResult(ProfileScreenAction.SubmitCommentClick(short1, "Fail 1"))
                .test {
                    assertEquals(ProfileScreenResult.CommentSubmitting, awaitItem())
                    assertEquals(
                        ProfileScreenResult.CommentSubmitError("Custom error"),
                        awaitItem()
                    )
                    awaitComplete()
                }
            coEvery {
                videoRepository.addComment(short1, cachedProfile, "Fail 2")
            } throws RuntimeException()
            interactor.actionToResult(ProfileScreenAction.SubmitCommentClick(short1, "Fail 2"))
                .test {
                    assertEquals(ProfileScreenResult.CommentSubmitting, awaitItem())
                    assertEquals(
                        ProfileScreenResult.CommentSubmitError("Unable to post comment."),
                        awaitItem()
                    )
                    awaitComplete()
                }
            // Cache miss -> observeUserProfile Success path
            every { userRepository.getCachedUserProfile("uid-1") } returns null
            val observedProfile = UserProfile(uid = "uid-1", username = "observed_alex")
            every { userRepository.observeUserProfile("uid-1") } returns flowOf(
                UserProfileState.Loading,
                UserProfileState.Success(observedProfile)
            )
            coEvery {
                videoRepository.addComment(
                    short1,
                    observedProfile,
                    "Observed"
                )
            } returns ShortComment()
            interactor.actionToResult(ProfileScreenAction.SubmitCommentClick(short1, "Observed"))
                .test {
                    assertEquals(ProfileScreenResult.CommentSubmitting, awaitItem())
                    assertEquals(ProfileScreenResult.CommentSubmitted("s1"), awaitItem())
                    awaitComplete()
                }
            // Cache miss + NotFound -> FirebaseUser fallback (displayName present & null)
            every { userRepository.observeUserProfile("uid-1") } returns flowOf(UserProfileState.NotFound)
            every { mockUser.displayName } returns "Alex Smith!"
            every { mockUser.photoUrl } returns null
            coEvery {
                videoRepository.addComment(
                    short1,
                    any(),
                    "Fallback 1"
                )
            } returns ShortComment()
            interactor.actionToResult(ProfileScreenAction.SubmitCommentClick(short1, "Fallback 1"))
                .test {
                    assertEquals(ProfileScreenResult.CommentSubmitting, awaitItem())
                    assertEquals(ProfileScreenResult.CommentSubmitted("s1"), awaitItem())
                    awaitComplete()
                }
            coVerify {
                videoRepository.addComment(
                    short1,
                    match { it.uid == "uid-1" && it.username == "alex_smith_" },
                    "Fallback 1"
                )
            }
            every { mockUser.displayName } returns null
            coEvery {
                videoRepository.addComment(
                    short1,
                    any(),
                    "Fallback 2"
                )
            } returns ShortComment()
            interactor.actionToResult(ProfileScreenAction.SubmitCommentClick(short1, "Fallback 2"))
                .test {
                    assertEquals(ProfileScreenResult.CommentSubmitting, awaitItem())
                    assertEquals(ProfileScreenResult.CommentSubmitted("s1"), awaitItem())
                    awaitComplete()
                }
            coVerify {
                videoRepository.addComment(
                    short1,
                    match { it.uid == "uid-1" && it.username == "user" },
                    "Fallback 2"
                )
            }
            // Signed out -> no-op
            every { authRepository.currentUser } returns null
            interactor.actionToResult(ProfileScreenAction.SubmitCommentClick(short1, "Hi")).test {
                awaitComplete()
            }
        }

    @Test
    fun `RecordWatchProgress forwards watch duration when signed in and ignores when signed out`() =
        runTest {
            val mockUser: FirebaseUser = mockk { every { uid } returns "uid-1" }
            every { authRepository.currentUser } returns mockUser
            val short1 = ShortVideo(shortId = "s1", authorUid = "uid-1")
            coEvery { videoRepository.recordWatchProgress("uid-1", short1, 6_000L) } returns Unit
            interactor.actionToResult(ProfileScreenAction.RecordWatchProgress(short1, 6_000L))
                .test {
                    awaitComplete()
                }
            coVerify(exactly = 1) { videoRepository.recordWatchProgress("uid-1", short1, 6_000L) }
            every { authRepository.currentUser } returns null
            interactor.actionToResult(ProfileScreenAction.RecordWatchProgress(short1, 2_000L))
                .test {
                    awaitComplete()
                }
            coVerify(exactly = 0) { videoRepository.recordWatchProgress("uid-1", short1, 2_000L) }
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
        // 1 cache + 1 profile + 1 initial CommentsUpdated = 3
        val results = interactor.initResults().take(3).toList()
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
        // 1 cache + 1 profile + 1 initial CommentsUpdated = 3
        val results = interactor.initResults().take(3).toList()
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

    @Test
    fun `LoadMoreComments emits CommentsLoadingMore and CommentsPageLoaded with accurate hasMore flag`() =
        runTest {
            val fullPage = List(VideoRepository.COMMENTS_PAGE_SIZE.toInt()) { index ->
                ShortComment(
                    commentId = "c$index",
                    shortId = "s1",
                    authorUid = "uid-1",
                    text = "Comment $index",
                    createdAt = 1_000L + index
                )
            }
            val partialPage = listOf(
                ShortComment(
                    commentId = "c_last",
                    shortId = "s1",
                    authorUid = "uid-2",
                    text = "Final comment",
                    createdAt = 2_000L
                )
            )

            coEvery {
                videoRepository.loadMoreComments(shortId = "s1", afterCreatedAt = 999L)
            } returns fullPage
            coEvery {
                videoRepository.loadMoreComments(shortId = "s1", afterCreatedAt = 1_019L)
            } returns partialPage

            // 1. Full page -> hasMore = true
            interactor.actionToResult(
                ProfileScreenAction.LoadMoreComments(shortId = "s1", afterCreatedAt = 999L)
            ).test {
                assertEquals(ProfileScreenResult.CommentsLoadingMore, awaitItem())
                assertEquals(
                    ProfileScreenResult.CommentsPageLoaded(
                        newComments = fullPage,
                        hasMore = true
                    ),
                    awaitItem()
                )
                awaitComplete()
            }

            // 2. Partial page -> hasMore = false
            interactor.actionToResult(
                ProfileScreenAction.LoadMoreComments(shortId = "s1", afterCreatedAt = 1_019L)
            ).test {
                assertEquals(ProfileScreenResult.CommentsLoadingMore, awaitItem())
                assertEquals(
                    ProfileScreenResult.CommentsPageLoaded(
                        newComments = partialPage,
                        hasMore = false
                    ),
                    awaitItem()
                )
                awaitComplete()
            }
        }

    @Test
    fun `ShortViewed ignores own shorts without calling recordShortView`() = runTest {
        val mockUser: FirebaseUser = mockk { every { uid } returns "uid-1" }
        val ownShort = ShortVideo(shortId = "s1", authorUid = "uid-1")
        every { authRepository.currentUser } returns mockUser

        interactor.actionToResult(
            ProfileScreenAction.ShortViewed(shortVideo = ownShort, watchedMs = 2_500L)
        ).test {
            awaitComplete()
        }

        coVerify(exactly = 0) { videoRepository.recordShortView(any(), any(), any()) }
    }

    @Test
    fun `ShortViewed emits ShortViewRecorded only when recordShortView returns true`() = runTest {
        val mockUser: FirebaseUser = mockk { every { uid } returns "uid-1" }
        val otherShort = ShortVideo(shortId = "s2", authorUid = "uid-2")
        every { authRepository.currentUser } returns mockUser
        coEvery { videoRepository.recordShortView("uid-1", otherShort, 2_500L) } returns true

        interactor.actionToResult(
            ProfileScreenAction.ShortViewed(shortVideo = otherShort, watchedMs = 2_500L)
        ).test {
            assertEquals(ProfileScreenResult.ShortViewRecorded("s2"), awaitItem())
            awaitComplete()
        }

        // Duplicate session view -> recordShortView returns false -> no emission
        coEvery { videoRepository.recordShortView("uid-1", otherShort, 3_000L) } returns false
        interactor.actionToResult(
            ProfileScreenAction.ShortViewed(shortVideo = otherShort, watchedMs = 3_000L)
        ).test {
            awaitComplete()
        }
    }

    @Test
    fun `FollowingClick and FollowersClick emit navigation results with currentUser uid`() =
        runTest {
            val mockUser: FirebaseUser = mockk { every { uid } returns "uid-1" }
            every { authRepository.currentUser } returns mockUser

            interactor.actionToResult(ProfileScreenAction.FollowingClick).test {
                assertEquals(
                    ProfileScreenResult.NavigateToFollowingList(uid = "uid-1"),
                    awaitItem()
                )
                awaitComplete()
            }

            interactor.actionToResult(ProfileScreenAction.FollowersClick).test {
                assertEquals(
                    ProfileScreenResult.NavigateToFollowerList(uid = "uid-1"),
                    awaitItem()
                )
                awaitComplete()
            }
        }

    private fun utcMillis(year: Int, month: Int, day: Int): Long =
        Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply {
            clear()
            set(year, month, day)
        }.timeInMillis
}