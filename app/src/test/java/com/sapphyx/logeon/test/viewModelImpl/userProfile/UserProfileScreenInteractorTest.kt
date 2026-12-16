package com.sapphyx.logeon.test.viewModelImpl.userProfile

import androidx.lifecycle.SavedStateHandle
import androidx.media3.datasource.cache.CacheDataSource
import app.cash.turbine.test
import com.google.firebase.auth.FirebaseUser
import com.sapphyx.logeon.data.model.ShortComment
import com.sapphyx.logeon.data.model.ShortVideo
import com.sapphyx.logeon.data.model.UserProfile
import com.sapphyx.logeon.data.repository.AuthenticationRepository
import com.sapphyx.logeon.data.repository.UserProfileState
import com.sapphyx.logeon.data.repository.UserRepository
import com.sapphyx.logeon.data.repository.UserShortsState
import com.sapphyx.logeon.data.repository.VideoRepository
import com.sapphyx.logeon.navigation.ParameterizedDestination
import com.sapphyx.logeon.viewModelImpl.profile.ProfileShortItem
import com.sapphyx.logeon.viewModelImpl.userProfile.UserProfileScreenAction
import com.sapphyx.logeon.viewModelImpl.userProfile.UserProfileScreenInteractor
import com.sapphyx.logeon.viewModelImpl.userProfile.UserProfileScreenResult
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import kotlin.collections.emptySet

class UserProfileScreenInteractorTest {

    private lateinit var authRepository: AuthenticationRepository
    private lateinit var userRepository: UserRepository
    private lateinit var videoRepository: VideoRepository
    private lateinit var cacheDataSourceFactory: CacheDataSource.Factory
    private lateinit var firebaseUser: FirebaseUser

    @Before
    fun setUp() {
        authRepository = mockk(relaxed = true)
        userRepository = mockk(relaxed = true)
        videoRepository = mockk(relaxed = true)
        cacheDataSourceFactory = mockk(relaxed = true)
        firebaseUser = mockk(relaxed = true)
        every { firebaseUser.uid } returns "viewer-1"
        every { authRepository.currentUser } returns firebaseUser
        every { videoRepository.cacheDataSourceFactory } returns cacheDataSourceFactory
        every { userRepository.observeIsFollowing(any(), any()) } returns flowOf(false)
        every { userRepository.followerUidsFlow } returns MutableStateFlow(emptySet())
        coEvery { userRepository.ensureFollowerIdsLoaded(any()) } returns emptySet()
    }

    private fun createInteractor(uid: String? = "uid-2"): UserProfileScreenInteractor {
        val handle = if (uid != null) {
            SavedStateHandle(mapOf(ParameterizedDestination.UserProfile.ARG_UID to uid))
        } else {
            SavedStateHandle()
        }
        return UserProfileScreenInteractor(
            savedStateHandle = handle,
            authRepository = authRepository,
            userRepository = userRepository,
            videoRepository = videoRepository
        )
    }

    @Test
    fun `initResults emits ProfileError immediately when targetUid is missing or blank`() =
        runTest {
            val missingResults = createInteractor(uid = null).initResults().toList()
            assertEquals(
                listOf(UserProfileScreenResult.ProfileError("User profile not found.")),
                missingResults
            )

            val blankResults = createInteractor(uid = "  ").initResults().toList()
            assertEquals(
                listOf(UserProfileScreenResult.ProfileError("User profile not found.")),
                blankResults
            )
        }

    @Test
    fun `initResults emits CacheFactoryReady, profile, shorts with likedIds, and comments`() =
        runTest {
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
                UserShortsState.Success(emptyList()),
                UserShortsState.Error("Shorts error")
            )
            every { videoRepository.formatDurationSeconds(12_000L) } returns "0:12"
            coEvery {
                videoRepository.getLikedShortIds("viewer-1", listOf("s1"))
            } returns setOf("s1")

            val interactor = createInteractor("uid-2")

            // 9 emissions from finite flows + CommentsUpdated + FollowStatusUpdated + FollowerStatusUpdated = 12
            val results = interactor.initResults().take(12).toList()
            assertTrue(
                results.contains(
                    UserProfileScreenResult.CacheFactoryReady(
                        cacheDataSourceFactory
                    )
                )
            )
            assertTrue(results.contains(UserProfileScreenResult.ProfileLoading))
            assertTrue(results.contains(UserProfileScreenResult.ProfileLoaded(profile)))
            assertTrue(results.contains(UserProfileScreenResult.ProfileError("User profile not found.")))
            assertTrue(results.contains(UserProfileScreenResult.ProfileError("Profile error")))
            assertTrue(results.contains(UserProfileScreenResult.ShortsLoading))
            assertTrue(
                results.contains(
                    UserProfileScreenResult.ShortsLoaded(
                        items = listOf(
                            ProfileShortItem(
                                shortVideo = short1,
                                formattedDuration = "0:12"
                            )
                        ),
                        likedShortIds = setOf("s1")
                    )
                )
            )
            assertTrue(
                results.contains(
                    UserProfileScreenResult.ShortsLoaded(
                        items = emptyList(),
                        likedShortIds = emptySet()
                    )
                )
            )
            assertTrue(results.contains(UserProfileScreenResult.ShortsError("Shorts error")))
            assertTrue(results.contains(UserProfileScreenResult.CommentsUpdated(emptyList())))
            assertTrue(results.contains(UserProfileScreenResult.FollowStatusUpdated(false)))
            assertTrue(results.contains(UserProfileScreenResult.FollowerStatusUpdated(false)))
        }

    @Test
    fun `initResults skips likedShortIds query when user is signed out`() = runTest {
        every { authRepository.currentUser } returns null
        val short1 = ShortVideo(shortId = "s1", authorUid = "uid-2", durationMs = 5_000L)
        every { userRepository.observeUserProfile("uid-2") } returns flowOf(UserProfileState.Loading)
        every { videoRepository.observeUserShorts("uid-2") } returns flowOf(
            UserShortsState.Success(listOf(short1))
        )
        every { videoRepository.formatDurationSeconds(5_000L) } returns "0:05"

        val results = createInteractor("uid-2").initResults().take(4).toList()
        assertTrue(
            results.contains(
                UserProfileScreenResult.ShortsLoaded(
                    items = listOf(
                        ProfileShortItem(
                            shortVideo = short1,
                            formattedDuration = "0:05"
                        )
                    ),
                    likedShortIds = emptySet()
                )
            )
        )
        coVerify(exactly = 0) { videoRepository.getLikedShortIds(any(), any()) }
    }

    @Test
    fun `actionToResult maps navigation, player, and comment sheet actions`() = runTest {
        val interactor = createInteractor("uid-2")
        val short1 = ShortVideo(shortId = "s1")
        val comment = ShortComment(commentId = "c1", shortId = "s1", text = "Nice!")

        every { videoRepository.observeShortComments("s1") } returns flowOf(listOf(comment))

        interactor.actionToResult(UserProfileScreenAction.BackClick).test {
            assertEquals(UserProfileScreenResult.NavigateBack, awaitItem())
            awaitComplete()
        }

        interactor.actionToResult(UserProfileScreenAction.ShortClicked(short1)).test {
            assertEquals(UserProfileScreenResult.ShortPlayerOpened(short1), awaitItem())
            awaitComplete()
        }

        interactor.actionToResult(UserProfileScreenAction.OpenCommentsClick(short1)).test {
            assertEquals(UserProfileScreenResult.CommentsSheetOpened(short1), awaitItem())
            awaitComplete()
        }

        // CacheFactoryReady + CommentsUpdated(listOf(comment)) + FollowStatusUpdated + FollowerStatusUpdated = 4 emissions
        val activeCommentsResults = interactor.initResults().take(4).toList()
        assertTrue(
            activeCommentsResults.contains(
                UserProfileScreenResult.CommentsUpdated(listOf(comment))
            )
        )

        // Error in observeShortComments falls back to emptyList()
        every { videoRepository.observeShortComments("s1") } returns flow {
            throw RuntimeException("Stream failed")
        }
        val errorCommentsResults = interactor.initResults().take(4).toList()
        assertTrue(
            errorCommentsResults.contains(
                UserProfileScreenResult.CommentsUpdated(emptyList())
            )
        )

        interactor.actionToResult(UserProfileScreenAction.CommentInputChanged("hello")).test {
            assertEquals(UserProfileScreenResult.CommentInputUpdated("hello"), awaitItem())
            awaitComplete()
        }

        interactor.actionToResult(UserProfileScreenAction.DismissCommentsClick).test {
            assertEquals(UserProfileScreenResult.CommentsSheetDismissed, awaitItem())
            awaitComplete()
        }

        interactor.actionToResult(UserProfileScreenAction.CloseShortPlayerClick).test {
            assertEquals(UserProfileScreenResult.ShortPlayerClosed, awaitItem())
            awaitComplete()
        }
    }

    @Test
    fun `ToggleLikeClick emits optimistic LikeUpdated and rolls back on failure`() = runTest {
        val interactor = createInteractor("uid-2")
        val short1 = ShortVideo(shortId = "s1", authorUid = "uid-2")

        // Like success
        coEvery { videoRepository.toggleShortLike("viewer-1", short1, false) } returns true
        interactor.actionToResult(UserProfileScreenAction.ToggleLikeClick(short1, false)).test {
            assertEquals(
                UserProfileScreenResult.LikeUpdated(
                    shortId = "s1",
                    isLiked = true,
                    deltaCount = 1L
                ),
                awaitItem()
            )
            awaitComplete()
        }
        // Unlike failure -> optimistic -1L then rollback +1L
        coEvery {
            videoRepository.toggleShortLike("viewer-1", short1, true)
        } throws RuntimeException("Network error")
        interactor.actionToResult(UserProfileScreenAction.ToggleLikeClick(short1, true)).test {
            assertEquals(
                UserProfileScreenResult.LikeUpdated(
                    shortId = "s1",
                    isLiked = false,
                    deltaCount = -1L
                ),
                awaitItem()
            )
            assertEquals(
                UserProfileScreenResult.LikeUpdated(
                    shortId = "s1",
                    isLiked = true,
                    deltaCount = 1L
                ),
                awaitItem()
            )
            awaitComplete()
        }
        // Signed out -> no-op
        every { authRepository.currentUser } returns null
        interactor.actionToResult(UserProfileScreenAction.ToggleLikeClick(short1, false)).test {
            awaitComplete()
        }
    }

    @Test
    fun `SubmitCommentClick resolves profile, posts comment, and handles blank or error states`() =
        runTest {
            val interactor = createInteractor("uid-2")
            val short1 = ShortVideo(shortId = "s1", authorUid = "uid-2")
            val cachedProfile = UserProfile(uid = "viewer-1", username = "viewer")
            // Blank text -> no-op
            interactor.actionToResult(UserProfileScreenAction.SubmitCommentClick(short1, "   "))
                .test {
                    awaitComplete()
                }
            // Cached profile fast-path
            every { userRepository.getCachedUserProfile("viewer-1") } returns cachedProfile
            coEvery {
                videoRepository.addComment(
                    short1,
                    cachedProfile,
                    "Great clip!"
                )
            } returns ShortComment()
            interactor.actionToResult(
                UserProfileScreenAction.SubmitCommentClick(short1, "  Great clip!  ")
            ).test {
                assertEquals(UserProfileScreenResult.CommentSubmitting, awaitItem())
                assertEquals(UserProfileScreenResult.CommentSubmitted("s1"), awaitItem())
                awaitComplete()
            }
            // Repository failure with custom & null message
            coEvery {
                videoRepository.addComment(short1, cachedProfile, "Fail 1")
            } throws RuntimeException("Custom error")
            interactor.actionToResult(UserProfileScreenAction.SubmitCommentClick(short1, "Fail 1"))
                .test {
                    assertEquals(UserProfileScreenResult.CommentSubmitting, awaitItem())
                    assertEquals(
                        UserProfileScreenResult.CommentSubmitError("Custom error"),
                        awaitItem()
                    )
                    awaitComplete()
                }
            coEvery {
                videoRepository.addComment(short1, cachedProfile, "Fail 2")
            } throws RuntimeException()
            interactor.actionToResult(UserProfileScreenAction.SubmitCommentClick(short1, "Fail 2"))
                .test {
                    assertEquals(UserProfileScreenResult.CommentSubmitting, awaitItem())
                    assertEquals(
                        UserProfileScreenResult.CommentSubmitError("Unable to post comment."),
                        awaitItem()
                    )
                    awaitComplete()
                }
            // Cache miss -> observeUserProfile Success path
            every { userRepository.getCachedUserProfile("viewer-1") } returns null
            val observedProfile = UserProfile(uid = "viewer-1", username = "observed_user")
            every { userRepository.observeUserProfile("viewer-1") } returns flowOf(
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
            interactor.actionToResult(
                UserProfileScreenAction.SubmitCommentClick(
                    short1,
                    "Observed"
                )
            )
                .test {
                    assertEquals(UserProfileScreenResult.CommentSubmitting, awaitItem())
                    assertEquals(UserProfileScreenResult.CommentSubmitted("s1"), awaitItem())
                    awaitComplete()
                }
            // Cache miss + NotFound -> FirebaseUser fallback (both displayName present & null)
            every { userRepository.observeUserProfile("viewer-1") } returns flowOf(UserProfileState.NotFound)
            every { firebaseUser.displayName } returns "Jane Doe!"
            every { firebaseUser.photoUrl } returns null
            coEvery {
                videoRepository.addComment(
                    short1,
                    any(),
                    "Fallback 1"
                )
            } returns ShortComment()
            interactor.actionToResult(
                UserProfileScreenAction.SubmitCommentClick(
                    short1,
                    "Fallback 1"
                )
            )
                .test {
                    assertEquals(UserProfileScreenResult.CommentSubmitting, awaitItem())
                    assertEquals(UserProfileScreenResult.CommentSubmitted("s1"), awaitItem())
                    awaitComplete()
                }
            coVerify {
                videoRepository.addComment(
                    short1,
                    match { it.uid == "viewer-1" && it.username == "jane_doe_" },
                    "Fallback 1"
                )
            }
            every { firebaseUser.displayName } returns null
            coEvery {
                videoRepository.addComment(
                    short1,
                    any(),
                    "Fallback 2"
                )
            } returns ShortComment()
            interactor.actionToResult(
                UserProfileScreenAction.SubmitCommentClick(
                    short1,
                    "Fallback 2"
                )
            )
                .test {
                    assertEquals(UserProfileScreenResult.CommentSubmitting, awaitItem())
                    assertEquals(UserProfileScreenResult.CommentSubmitted("s1"), awaitItem())
                    awaitComplete()
                }
            coVerify {
                videoRepository.addComment(
                    short1,
                    match { it.uid == "viewer-1" && it.username == "user" },
                    "Fallback 2"
                )
            }
            // Signed out -> no-op
            every { authRepository.currentUser } returns null
            interactor.actionToResult(UserProfileScreenAction.SubmitCommentClick(short1, "Hi"))
                .test {
                    awaitComplete()
                }
        }

    @Test
    fun `RecordWatchProgress forwards watch duration when signed in and ignores when signed out `() =
        runTest {
            val interactor = createInteractor("uid-2")
            val short1 = ShortVideo(shortId = "s1", authorUid = "uid-2")
            coEvery { videoRepository.recordWatchProgress("viewer-1", short1, 7_500L) } returns Unit
            interactor.actionToResult(UserProfileScreenAction.RecordWatchProgress(short1, 7_500L))
                .test {
                    awaitComplete()
                }
            coVerify(exactly = 1) {
                videoRepository.recordWatchProgress(
                    "viewer-1",
                    short1,
                    7_500L
                )
            }
            every { authRepository.currentUser } returns null
            interactor.actionToResult(UserProfileScreenAction.RecordWatchProgress(short1, 3_000L))
                .test {
                    awaitComplete()
                }
            coVerify(exactly = 0) {
                videoRepository.recordWatchProgress(
                    "viewer-1",
                    short1,
                    3_000L
                )
            }
        }

    @Test
    fun `LoadMoreComments emits CommentsLoadingMore and CommentsPageLoaded with accurate hasMore flag`() =
        runTest {
            val interactor = createInteractor("uid-2")
            val fullPage = List(VideoRepository.COMMENTS_PAGE_SIZE.toInt()) { index ->
                ShortComment(
                    commentId = "c$index",
                    shortId = "s1",
                    authorUid = "uid-2",
                    text = "Comment $index",
                    createdAt = 1_000L + index
                )
            }
            val partialPage = listOf(
                ShortComment(
                    commentId = "c_last",
                    shortId = "s1",
                    authorUid = "viewer-1",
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
                UserProfileScreenAction.LoadMoreComments(shortId = "s1", afterCreatedAt = 999L)
            ).test {
                assertEquals(UserProfileScreenResult.CommentsLoadingMore, awaitItem())
                assertEquals(
                    UserProfileScreenResult.CommentsPageLoaded(
                        newComments = fullPage,
                        hasMore = true
                    ),
                    awaitItem()
                )
                awaitComplete()
            }

            // 2. Partial page -> hasMore = false
            interactor.actionToResult(
                UserProfileScreenAction.LoadMoreComments(shortId = "s1", afterCreatedAt = 1_019L)
            ).test {
                assertEquals(UserProfileScreenResult.CommentsLoadingMore, awaitItem())
                assertEquals(
                    UserProfileScreenResult.CommentsPageLoaded(
                        newComments = partialPage,
                        hasMore = false
                    ),
                    awaitItem()
                )
                awaitComplete()
            }
        }

    @Test
    fun `ToggleFollowClick emits FollowUpdating, FollowToggleCompleted, and handles errors`() =
        runTest {
            val followingFlow = MutableStateFlow<Set<String>>(emptySet())
            every { userRepository.followingUidsFlow } returns followingFlow
            val interactor = createInteractor("uid-2")

            // Follow success (not currently following -> toggles to true, +1L)
            coEvery { userRepository.toggleFollow("viewer-1", "uid-2", false) } returns true
            interactor.actionToResult(UserProfileScreenAction.ToggleFollowClick)
                .test {
                    assertEquals(UserProfileScreenResult.FollowUpdating, awaitItem())
                    assertEquals(
                        UserProfileScreenResult.FollowToggleCompleted(
                            isFollowing = true,
                            deltaFollowers = 1L
                        ),
                        awaitItem()
                    )
                    awaitComplete()
                }

            // Unfollow failure -> emits FollowUpdating then error/rollback result
            followingFlow.value = setOf("uid-2")
            coEvery {
                userRepository.toggleFollow("viewer-1", "uid-2", true)
            } throws RuntimeException("Network error")
            interactor.actionToResult(UserProfileScreenAction.ToggleFollowClick)
                .test {
                    assertEquals(UserProfileScreenResult.FollowUpdating, awaitItem())
                    val failureResult = awaitItem()
                    assertTrue(
                        failureResult is UserProfileScreenResult.FollowToggleError ||
                                failureResult is UserProfileScreenResult.FollowToggleCompleted
                    )
                    awaitComplete()
                }

            // Self-follow or signed out -> no-op
            val selfInteractor = createInteractor("viewer-1")
            selfInteractor.actionToResult(UserProfileScreenAction.ToggleFollowClick)
                .test {
                    awaitComplete()
                }

            every { authRepository.currentUser } returns null
            interactor.actionToResult(UserProfileScreenAction.ToggleFollowClick)
                .test {
                    awaitComplete()
                }
        }

    @Test
    fun `ShortViewed emits ShortViewRecorded only when recordShortView returns true`() = runTest {
        val interactor = createInteractor("uid-2")
        val short1 = ShortVideo(shortId = "s1", authorUid = "uid-2")
        coEvery { videoRepository.recordShortView("viewer-1", short1, 2_500L) } returns true

        interactor.actionToResult(
            UserProfileScreenAction.ShortViewed(shortVideo = short1, watchedMs = 2_500L)
        ).test {
            assertEquals(UserProfileScreenResult.ShortViewRecorded("s1"), awaitItem())
            awaitComplete()
        }

        // Duplicate session view -> recordShortView returns false -> no emission
        coEvery { videoRepository.recordShortView("viewer-1", short1, 3_000L) } returns false
        interactor.actionToResult(
            UserProfileScreenAction.ShortViewed(shortVideo = short1, watchedMs = 3_000L)
        ).test {
            awaitComplete()
        }
    }

    @Test
    fun `initResults emits FollowerStatusUpdated true when targetUid is in followerUidsFlow`() =
        runTest {
            every { userRepository.observeUserProfile("uid-2") } returns emptyFlow()
            every { videoRepository.observeUserShorts("uid-2") } returns emptyFlow()
            every { userRepository.observeIsFollowing("viewer-1", "uid-2") } returns emptyFlow()
            every { userRepository.followerUidsFlow } returns
                    MutableStateFlow(setOf("uid-2"))
            coEvery { userRepository.ensureFollowerIdsLoaded("viewer-1") } returns setOf("uid-2")

            // CacheFactoryReady + CommentsUpdated(emptyList()) + FollowerStatusUpdated(true) = 3
            val results = createInteractor("uid-2").initResults().take(3).toList()

            assertTrue(results.contains(UserProfileScreenResult.FollowerStatusUpdated(true)))
            coVerify(exactly = 1) { userRepository.ensureFollowerIdsLoaded("viewer-1") }
        }

    @Test
    fun `FollowingClick and FollowersClick emit navigation results with targetUid`() =
        runTest {
            val interactor = createInteractor("uid-2")

            interactor.actionToResult(UserProfileScreenAction.FollowingClick).test {
                assertEquals(
                    UserProfileScreenResult.NavigateToFollowingList(uid = "uid-2"),
                    awaitItem()
                )
                awaitComplete()
            }

            interactor.actionToResult(UserProfileScreenAction.FollowersClick).test {
                assertEquals(
                    UserProfileScreenResult.NavigateToFollowerList(uid = "uid-2"),
                    awaitItem()
                )
                awaitComplete()
            }
        }
}