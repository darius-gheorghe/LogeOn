package com.sapphyx.logeon.test.viewModelImpl.userProfile

import androidx.lifecycle.SavedStateHandle
import androidx.media3.datasource.cache.CacheDataSource
import app.cash.turbine.test
import com.google.firebase.auth.FirebaseUser
import com.sapphyx.logeon.data.model.CommentSortOption
import com.sapphyx.logeon.data.model.ShortComment
import com.sapphyx.logeon.data.model.ShortVideo
import com.sapphyx.logeon.data.model.UserProfile
import com.sapphyx.logeon.data.repository.AuthenticationRepository
import com.sapphyx.logeon.data.repository.RepostedShortsPage
import com.sapphyx.logeon.data.repository.UserProfileState
import com.sapphyx.logeon.data.repository.UserRepository
import com.sapphyx.logeon.data.repository.UserShortsState
import com.sapphyx.logeon.data.repository.VideoRepository
import com.sapphyx.logeon.navigation.ParameterizedDestination
import com.sapphyx.logeon.ui.composable.components.ProfileMediaTab
import com.sapphyx.logeon.ui.model.ProfileShortItem
import com.sapphyx.logeon.viewModelImpl.userProfile.UserProfileScreenAction
import com.sapphyx.logeon.viewModelImpl.userProfile.UserProfileScreenInteractor
import com.sapphyx.logeon.viewModelImpl.userProfile.UserProfileScreenResult
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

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
        every { authRepository.observeCurrentUserId() } returns flowOf("viewer-1")
        every { videoRepository.cacheDataSourceFactory } returns cacheDataSourceFactory

        every { userRepository.observeUserProfile(any()) } returns emptyFlow()
        every { userRepository.observeIsFollowing(any(), any()) } returns flowOf(false)
        every { userRepository.observeFollowerUids(any()) } returns flowOf(emptySet())

        every { videoRepository.observeUserShorts(any()) } returns emptyFlow()
        every { videoRepository.observeUserRepostedShorts(any()) } returns emptyFlow()
        coEvery { videoRepository.getLikedShortIds(any(), any()) } returns emptySet()
        coEvery { videoRepository.getRepostedShortIds(any(), any()) } returns emptySet()
        coEvery { videoRepository.getLikedCommentIds(any(), any(), any()) } returns emptySet()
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
    fun `createInitialState handles blank targetUid, cached profile hit, and cache miss`() {
        // 1. Blank targetUid -> default loading state
        val blankState = createInteractor("  ").createInitialState()
        assertTrue(blankState.isLoading)
        assertNull(blankState.profile)

        // 2. Cached profile hit
        val cached = UserProfile(uid = "uid-2", username = "alex", displayName = "Alex")
        every { userRepository.getCachedUserProfile("uid-2") } returns cached
        val cachedState = createInteractor("uid-2").createInitialState()
        assertFalse(cachedState.isLoading)
        assertEquals(cached, cachedState.profile)

        // 3. Cache miss -> placeholder UserProfile with uid
        every { userRepository.getCachedUserProfile("uid-3") } returns null
        val missState = createInteractor("uid-3").createInitialState()
        assertFalse(missState.isLoading)
        assertEquals(UserProfile(uid = "uid-3"), missState.profile)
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
    fun `initResults emits CacheFactoryReady, CurrentUserReady, profile, shorts, reposts, and comments`() =
        runTest {
            val profile = UserProfile(uid = "uid-2", username = "alex")
            val short1 = ShortVideo(shortId = "s1", authorUid = "uid-2", durationMs = 12_000L)
            val repost1 = ShortVideo(shortId = "r1", authorUid = "uid-3", durationMs = 15_000L)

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
            every { videoRepository.observeUserRepostedShorts("uid-2") } returns flowOf(
                UserShortsState.Loading,
                UserShortsState.Success(listOf(repost1)),
                UserShortsState.Error("Reposts error")
            )
            every { videoRepository.formatDurationSeconds(12_000L) } returns "0:12"
            every { videoRepository.formatDurationSeconds(15_000L) } returns "0:15"
            coEvery {
                videoRepository.getLikedShortIds("viewer-1", listOf("s1"))
            } returns setOf("s1")
            coEvery {
                videoRepository.getRepostedShortIds("viewer-1", listOf("s1"))
            } returns emptySet()
            coEvery {
                videoRepository.getLikedShortIds("viewer-1", listOf("r1"))
            } returns emptySet()
            coEvery {
                videoRepository.getRepostedShortIds("viewer-1", listOf("r1"))
            } returns setOf("r1")

            val interactor = createInteractor("uid-2")

            // 11 finite emissions (4 profile + 4 shorts + 3 reposts) + CacheFactoryReady + CurrentUserReady + FollowStatusUpdated + FollowerStatusUpdated = 15
            val results = interactor.initResults().take(15).toList()

            assertTrue(
                results.contains(UserProfileScreenResult.CacheFactoryReady(cacheDataSourceFactory))
            )
            assertTrue(results.contains(UserProfileScreenResult.CurrentUserReady("viewer-1")))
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
                        likedShortIds = setOf("s1"),
                        repostedShortIds = emptySet()
                    )
                )
            )
            assertTrue(
                results.contains(
                    UserProfileScreenResult.ShortsLoaded(
                        items = emptyList(),
                        likedShortIds = emptySet(),
                        repostedShortIds = emptySet()
                    )
                )
            )
            assertTrue(results.contains(UserProfileScreenResult.ShortsError("Shorts error")))
            assertTrue(results.contains(UserProfileScreenResult.RepostsLoading))
            assertTrue(
                results.contains(
                    UserProfileScreenResult.RepostsLoaded(
                        items = listOf(
                            ProfileShortItem(
                                shortVideo = repost1,
                                formattedDuration = "0:15"
                            )
                        ),
                        likedShortIds = emptySet(),
                        repostedShortIds = setOf("r1")
                    )
                )
            )
            assertTrue(results.contains(UserProfileScreenResult.RepostsError("Reposts error")))
            assertTrue(results.contains(UserProfileScreenResult.FollowStatusUpdated(false)))
            assertTrue(results.contains(UserProfileScreenResult.FollowerStatusUpdated(false)))
        }

    @Test
    fun `initResults skips likedShortIds and repostedShortIds queries when user is signed out `() =
        runTest {
            every { authRepository.currentUser } returns null
            every { authRepository.observeCurrentUserId() } returns flowOf("")
            val short1 = ShortVideo(shortId = "s1", authorUid = "uid-2", durationMs = 5_000L)
            every { userRepository.observeUserProfile("uid-2") } returns flowOf(UserProfileState.Loading)
            every { videoRepository.observeUserShorts("uid-2") } returns flowOf(
                UserShortsState.Success(listOf(short1))
            )
            every { videoRepository.formatDurationSeconds(5_000L) } returns "0:05"
            val results = createInteractor("uid-2").initResults().take(6).toList()
            assertTrue(results.contains(UserProfileScreenResult.CurrentUserReady("")))
            assertTrue(
                results.contains(
                    UserProfileScreenResult.ShortsLoaded(
                        items = listOf(
                            ProfileShortItem(
                                shortVideo = short1,
                                formattedDuration = "0:05"
                            )
                        ),
                        likedShortIds = emptySet(),
                        repostedShortIds = emptySet()
                    )
                )
            )
            coVerify(exactly = 0) { videoRepository.getLikedShortIds(any(), any()) }
            coVerify(exactly = 0) { videoRepository.getRepostedShortIds(any(), any()) }
        }

    @Test
    fun `actionToResult maps navigation, media tab, player, preview, comment sort, reply, and delete dialog actions`() =
        runTest {
            val interactor = createInteractor("uid-2")
            val short1 = ShortVideo(shortId = "s1")
            val comment = ShortComment(commentId = "c1", shortId = "s1", text = "Nice!")
            every {
                videoRepository.observeShortComments("s1", CommentSortOption.MOST_POPULAR)
            } returns flowOf(listOf(comment))
            coEvery {
                videoRepository.getLikedCommentIds("viewer-1", "s1", listOf("c1"))
            } returns setOf("c1")
            interactor.actionToResult(UserProfileScreenAction.BackClick).test {
                assertEquals(UserProfileScreenResult.NavigateBack, awaitItem())
                awaitComplete()
            }
            interactor.actionToResult(UserProfileScreenAction.SelectMediaTab(ProfileMediaTab.REPOSTS))
                .test {
                    assertEquals(
                        UserProfileScreenResult.MediaTabSelected(ProfileMediaTab.REPOSTS),
                        awaitItem()
                    )
                    awaitComplete()
                }
            interactor.actionToResult(UserProfileScreenAction.ShortClicked(short1)).test {
                assertEquals(UserProfileScreenResult.ShortPlayerOpened(short1), awaitItem())
                awaitComplete()
            }
            interactor.actionToResult(UserProfileScreenAction.ShortLongClicked(short1)).test {
                assertEquals(UserProfileScreenResult.ShortPreviewOpened(short1), awaitItem())
                awaitComplete()
            }
            interactor.actionToResult(UserProfileScreenAction.DismissShortPreviewClick).test {
                assertEquals(UserProfileScreenResult.ShortPreviewClosed, awaitItem())
                awaitComplete()
            }
            interactor.actionToResult(UserProfileScreenAction.OpenCommentsClick(short1)).test {
                assertEquals(
                    UserProfileScreenResult.CommentsSheetOpened(
                        shortVideo = short1,
                        sortOption = CommentSortOption.MOST_POPULAR
                    ),
                    awaitItem()
                )
                awaitComplete()
            }
            // CacheFactoryReady + CurrentUserReady + CommentsUpdated + FollowStatusUpdated + FollowerStatusUpdated = 5 emissions
            val activeCommentsResults = interactor.initResults().take(5).toList()
            assertTrue(
                activeCommentsResults.contains(
                    UserProfileScreenResult.CommentsUpdated(
                        comments = listOf(comment),
                        likedCommentIds = setOf("c1")
                    )
                )
            )
            interactor.actionToResult(
                UserProfileScreenAction.ChangeCommentSortOption(CommentSortOption.NEWEST)
            ).test {
                assertEquals(
                    UserProfileScreenResult.CommentSortOptionChanged(CommentSortOption.NEWEST),
                    awaitItem()
                )
                awaitComplete()
            }
            every {
                videoRepository.observeShortComments("s1", CommentSortOption.NEWEST)
            } returns flow {
                throw RuntimeException("Stream failed")
            }
            val errorCommentsResults = interactor.initResults().take(5).toList()
            assertTrue(
                errorCommentsResults.contains(
                    UserProfileScreenResult.CommentsUpdated(emptyList())
                )
            )
            interactor.actionToResult(UserProfileScreenAction.CommentInputChanged("hello")).test {
                assertEquals(UserProfileScreenResult.CommentInputUpdated("hello"), awaitItem())
                awaitComplete()
            }
            interactor.actionToResult(UserProfileScreenAction.ReplyToCommentClick(comment)).test {
                assertEquals(UserProfileScreenResult.ReplyingToCommentChanged(comment), awaitItem())
                awaitComplete()
            }
            interactor.actionToResult(UserProfileScreenAction.CancelReplyClick).test {
                assertEquals(UserProfileScreenResult.ReplyingToCommentChanged(null), awaitItem())
                awaitComplete()
            }
            interactor.actionToResult(UserProfileScreenAction.RequestDeleteCommentClick(comment))
                .test {
                    assertEquals(
                        UserProfileScreenResult.DeleteCommentConfirmationRequested(comment),
                        awaitItem()
                    )
                    awaitComplete()
                }
            interactor.actionToResult(UserProfileScreenAction.DismissDeleteCommentDialog).test {
                assertEquals(
                    UserProfileScreenResult.DeleteCommentConfirmationRequested(null),
                    awaitItem()
                )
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
            interactor.actionToResult(UserProfileScreenAction.PrecacheUpcomingShorts(listOf("url1")))
                .test {
                    awaitComplete()
                }
            verify(exactly = 1) { videoRepository.precacheUpcomingShorts(listOf("url1")) }
            interactor.actionToResult(UserProfileScreenAction.FlushPendingUpdates).test {
                awaitComplete()
            }
            coVerify(exactly = 1) { videoRepository.flushPendingUpdates() }
        }

    @Test
    fun `ToggleLikeClick and ToggleRepostClick emit optimistic updates and roll back on failure`() =
        runTest {
            val interactor = createInteractor("uid-2")
            val short1 = ShortVideo(shortId = "s1", authorUid = "uid-2")
            // 1. Like success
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
            // 2. Unlike failure -> rollback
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
            // 3. Repost success
            coEvery { videoRepository.toggleShortRepost("viewer-1", short1, false) } returns true
            interactor.actionToResult(UserProfileScreenAction.ToggleRepostClick(short1, false))
                .test {
                    assertEquals(
                        UserProfileScreenResult.RepostUpdated(
                            shortId = "s1",
                            isReposted = true,
                            deltaCount = 1L
                        ),
                        awaitItem()
                    )
                    awaitComplete()
                }
            // 4. Unrepost failure -> rollback
            coEvery {
                videoRepository.toggleShortRepost("viewer-1", short1, true)
            } throws RuntimeException("Repost failed")
            interactor.actionToResult(UserProfileScreenAction.ToggleRepostClick(short1, true))
                .test {
                    assertEquals(
                        UserProfileScreenResult.RepostUpdated(
                            shortId = "s1",
                            isReposted = false,
                            deltaCount = -1L
                        ),
                        awaitItem()
                    )
                    assertEquals(
                        UserProfileScreenResult.RepostUpdated(
                            shortId = "s1",
                            isReposted = true,
                            deltaCount = 1L
                        ),
                        awaitItem()
                    )
                    awaitComplete()
                }
            // 5. Signed out -> no-op
            every { authRepository.currentUser } returns null
            interactor.actionToResult(UserProfileScreenAction.ToggleLikeClick(short1, false)).test {
                awaitComplete()
            }
            interactor.actionToResult(UserProfileScreenAction.ToggleRepostClick(short1, false))
                .test {
                    awaitComplete()
                }
        }

    @Test
    fun `SubmitCommentClick resolves profile, posts top-level and reply comments, and handles blank or error states`() =
        runTest {
            val interactor = createInteractor("uid-2")
            val short1 = ShortVideo(shortId = "s1", authorUid = "uid-2")
            val cachedProfile = UserProfile(uid = "viewer-1", username = "viewer")

            // Blank text -> no-op
            interactor.actionToResult(UserProfileScreenAction.SubmitCommentClick(short1, "   "))
                .test {
                    awaitComplete()
                }

            // Cached profile fast-path (top-level comment)
            val createdTop = ShortComment(
                commentId = "c_top",
                shortId = "s1",
                authorUid = "viewer-1",
                text = "Great clip!"
            )
            every { userRepository.getCachedUserProfile("viewer-1") } returns cachedProfile
            coEvery {
                videoRepository.addComment(
                    short = short1,
                    authorProfile = cachedProfile,
                    text = "Great clip!",
                    parentCommentId = null,
                    replyToUid = null,
                    replyToUsername = null
                )
            } returns createdTop
            interactor.actionToResult(
                UserProfileScreenAction.SubmitCommentClick(short1, "  Great clip!  ")
            ).test {
                assertEquals(UserProfileScreenResult.CommentSubmitting, awaitItem())
                assertEquals(
                    UserProfileScreenResult.CommentSubmitted("s1", createdTop),
                    awaitItem()
                )
                awaitComplete()
            }

            // Reply to a nested reply normalizes parentCommentId to root commentId
            val nestedTarget = ShortComment(
                commentId = "r1",
                shortId = "s1",
                authorUid = "uid-3",
                authorUsername = "sam",
                parentCommentId = "c_root"
            )
            val createdReply = ShortComment(
                commentId = "r2",
                shortId = "s1",
                authorUid = "viewer-1",
                text = "Agreed!",
                parentCommentId = "c_root",
                replyToUid = "uid-3",
                replyToUsername = "sam"
            )
            coEvery {
                videoRepository.addComment(
                    short = short1,
                    authorProfile = cachedProfile,
                    text = "Agreed!",
                    parentCommentId = "c_root",
                    replyToUid = "uid-3",
                    replyToUsername = "sam"
                )
            } returns createdReply
            interactor.actionToResult(
                UserProfileScreenAction.SubmitCommentClick(
                    shortVideo = short1,
                    text = "Agreed!",
                    replyingToComment = nestedTarget
                )
            ).test {
                assertEquals(UserProfileScreenResult.CommentSubmitting, awaitItem())
                assertEquals(
                    UserProfileScreenResult.CommentSubmitted("s1", createdReply),
                    awaitItem()
                )
                awaitComplete()
            }

            // Repository failure with custom & null message
            coEvery {
                videoRepository.addComment(
                    short = short1,
                    authorProfile = cachedProfile,
                    text = "Fail 1",
                    parentCommentId = null,
                    replyToUid = null,
                    replyToUsername = null
                )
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
                videoRepository.addComment(
                    short = short1,
                    authorProfile = cachedProfile,
                    text = "Fail 2",
                    parentCommentId = null,
                    replyToUid = null,
                    replyToUsername = null
                )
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
            val createdObserved = ShortComment(commentId = "c_obs", text = "Observed")
            coEvery {
                videoRepository.addComment(
                    short = short1,
                    authorProfile = observedProfile,
                    text = "Observed",
                    parentCommentId = null,
                    replyToUid = null,
                    replyToUsername = null
                )
            } returns createdObserved
            interactor.actionToResult(
                UserProfileScreenAction.SubmitCommentClick(short1, "Observed")
            ).test {
                assertEquals(UserProfileScreenResult.CommentSubmitting, awaitItem())
                assertEquals(
                    UserProfileScreenResult.CommentSubmitted("s1", createdObserved),
                    awaitItem()
                )
                awaitComplete()
            }

            // Cache miss + NotFound -> FirebaseUser fallback (both displayName present & null)
            every { userRepository.observeUserProfile("viewer-1") } returns flowOf(UserProfileState.NotFound)
            every { firebaseUser.displayName } returns "Jane Doe!"
            every { firebaseUser.photoUrl } returns null
            val createdFallback1 = ShortComment(commentId = "c_fb1", text = "Fallback 1")
            coEvery {
                videoRepository.addComment(
                    short = short1,
                    authorProfile = any(),
                    text = "Fallback 1",
                    parentCommentId = null,
                    replyToUid = null,
                    replyToUsername = null
                )
            } returns createdFallback1
            interactor.actionToResult(
                UserProfileScreenAction.SubmitCommentClick(short1, "Fallback 1")
            ).test {
                assertEquals(UserProfileScreenResult.CommentSubmitting, awaitItem())
                assertEquals(
                    UserProfileScreenResult.CommentSubmitted("s1", createdFallback1),
                    awaitItem()
                )
                awaitComplete()
            }
            coVerify {
                videoRepository.addComment(
                    short = short1,
                    authorProfile = match { it.uid == "viewer-1" && it.username == "jane_doe_" },
                    text = "Fallback 1",
                    parentCommentId = null,
                    replyToUid = null,
                    replyToUsername = null
                )
            }

            every { firebaseUser.displayName } returns null
            val createdFallback2 = ShortComment(commentId = "c_fb2", text = "Fallback 2")
            coEvery {
                videoRepository.addComment(
                    short = short1,
                    authorProfile = any(),
                    text = "Fallback 2",
                    parentCommentId = null,
                    replyToUid = null,
                    replyToUsername = null
                )
            } returns createdFallback2
            interactor.actionToResult(
                UserProfileScreenAction.SubmitCommentClick(short1, "Fallback 2")
            ).test {
                assertEquals(UserProfileScreenResult.CommentSubmitting, awaitItem())
                assertEquals(
                    UserProfileScreenResult.CommentSubmitted("s1", createdFallback2),
                    awaitItem()
                )
                awaitComplete()
            }
            coVerify {
                videoRepository.addComment(
                    short = short1,
                    authorProfile = match { it.uid == "viewer-1" && it.username == "user" },
                    text = "Fallback 2",
                    parentCommentId = null,
                    replyToUid = null,
                    replyToUsername = null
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
    fun `ToggleCommentLikeClick emits optimistic CommentLikeUpdated and rolls back on failure`() =
        runTest {
            val interactor = createInteractor("uid-2")
            val comment = ShortComment(
                commentId = "c1",
                shortId = "s1",
                parentCommentId = "p1"
            )
            coEvery {
                videoRepository.toggleCommentLike("viewer-1", "s1", "c1", false)
            } returns true
            interactor.actionToResult(
                UserProfileScreenAction.ToggleCommentLikeClick(
                    shortId = "s1",
                    comment = comment,
                    currentlyLiked = false
                )
            ).test {
                assertEquals(
                    UserProfileScreenResult.CommentLikeUpdated(
                        commentId = "c1",
                        parentCommentId = "p1",
                        isLiked = true,
                        deltaCount = 1L
                    ),
                    awaitItem()
                )
                awaitComplete()
            }
            coEvery {
                videoRepository.toggleCommentLike("viewer-1", "s1", "c1", true)
            } throws RuntimeException("Error")
            interactor.actionToResult(
                UserProfileScreenAction.ToggleCommentLikeClick(
                    shortId = "s1",
                    comment = comment,
                    currentlyLiked = true
                )
            ).test {
                assertEquals(
                    UserProfileScreenResult.CommentLikeUpdated(
                        commentId = "c1",
                        parentCommentId = "p1",
                        isLiked = false,
                        deltaCount = -1L
                    ),
                    awaitItem()
                )
                assertEquals(
                    UserProfileScreenResult.CommentLikeUpdated(
                        commentId = "c1",
                        parentCommentId = "p1",
                        isLiked = true,
                        deltaCount = 1L
                    ),
                    awaitItem()
                )
                awaitComplete()
            }
        }

    @Test
    fun `ToggleRepliesExpandedClick and LoadMoreRepliesClick manage reply loading and pagination`() =
        runTest {
            val interactor = createInteractor("uid-2")
            val reply1 = ShortComment(
                commentId = "r1",
                shortId = "s1",
                parentCommentId = "c1",
                createdAt = 100L
            )
            val reply2 = ShortComment(
                commentId = "r2",
                shortId = "s1",
                parentCommentId = "c1",
                createdAt = 200L
            )
            // 1. Collapse when already expanded
            interactor.actionToResult(
                UserProfileScreenAction.ToggleRepliesExpandedClick(
                    shortId = "s1",
                    parentCommentId = "c1",
                    currentlyExpanded = true
                )
            ).test {
                assertEquals(
                    UserProfileScreenResult.CommentRepliesVisibilityChanged(
                        parentCommentId = "c1",
                        isExpanded = false
                    ),
                    awaitItem()
                )
                awaitComplete()
            }
            // 2. Expand success
            coEvery { videoRepository.getCommentReplies("s1", "c1") } returns listOf(reply1)
            coEvery {
                videoRepository.getLikedCommentIds("viewer-1", "s1", listOf("r1"))
            } returns setOf("r1")
            interactor.actionToResult(
                UserProfileScreenAction.ToggleRepliesExpandedClick(
                    shortId = "s1",
                    parentCommentId = "c1",
                    currentlyExpanded = false
                )
            ).test {
                assertEquals(UserProfileScreenResult.CommentRepliesLoading("c1"), awaitItem())
                assertEquals(
                    UserProfileScreenResult.CommentRepliesLoaded(
                        parentCommentId = "c1",
                        replies = listOf(reply1),
                        likedCommentIds = setOf("r1"),
                        hasMore = false
                    ),
                    awaitItem()
                )
                awaitComplete()
            }
            // 3. LoadMoreRepliesClick success
            coEvery {
                videoRepository.getCommentReplies("s1", "c1", lastCreatedAt = 100L)
            } returns listOf(reply2)
            coEvery {
                videoRepository.getLikedCommentIds("viewer-1", "s1", listOf("r2"))
            } returns setOf("r2")
            interactor.actionToResult(
                UserProfileScreenAction.LoadMoreRepliesClick("s1", "c1", 100L)
            ).test {
                assertEquals(UserProfileScreenResult.CommentRepliesLoadingMore("c1"), awaitItem())
                assertEquals(
                    UserProfileScreenResult.CommentRepliesPageLoaded(
                        parentCommentId = "c1",
                        newReplies = listOf(reply2),
                        likedCommentIds = setOf("r2"),
                        hasMore = false
                    ),
                    awaitItem()
                )
                awaitComplete()
            }
            // 4. LoadMoreRepliesClick error falls back with hasMore = true
            coEvery {
                videoRepository.getCommentReplies("s1", "c1", lastCreatedAt = 200L)
            } throws RuntimeException("Failed")
            interactor.actionToResult(
                UserProfileScreenAction.LoadMoreRepliesClick("s1", "c1", 200L)
            ).test {
                assertEquals(UserProfileScreenResult.CommentRepliesLoadingMore("c1"), awaitItem())
                assertEquals(
                    UserProfileScreenResult.CommentRepliesPageLoaded(
                        parentCommentId = "c1",
                        newReplies = emptyList(),
                        likedCommentIds = emptySet(),
                        hasMore = true
                    ),
                    awaitItem()
                )
                awaitComplete()
            }
            // 5. Expand failure collapses cleanly
            coEvery {
                videoRepository.getCommentReplies("s1", "c1")
            } throws RuntimeException("Failed")
            interactor.actionToResult(
                UserProfileScreenAction.ToggleRepliesExpandedClick(
                    shortId = "s1",
                    parentCommentId = "c1",
                    currentlyExpanded = false
                )
            ).test {
                assertEquals(UserProfileScreenResult.CommentRepliesLoading("c1"), awaitItem())
                assertEquals(
                    UserProfileScreenResult.CommentRepliesVisibilityChanged(
                        parentCommentId = "c1",
                        isExpanded = false
                    ),
                    awaitItem()
                )
                awaitComplete()
            }
        }

    @Test
    fun `ConfirmDeleteCommentClick emits CommentDeleting and CommentDeleted or CommentDeleteError`() =
        runTest {
            val interactor = createInteractor("uid-2")
            val comment = ShortComment(commentId = "c1", shortId = "s1", authorUid = "viewer-1")
            coEvery { videoRepository.deleteComment("viewer-1", "s1", comment) } returns 3
            interactor.actionToResult(
                UserProfileScreenAction.ConfirmDeleteCommentClick("s1", comment)
            ).test {
                assertEquals(UserProfileScreenResult.CommentDeleting("c1"), awaitItem())
                assertEquals(
                    UserProfileScreenResult.CommentDeleted(
                        shortId = "s1",
                        comment = comment,
                        deletedCount = 3
                    ),
                    awaitItem()
                )
                awaitComplete()
            }
            coEvery {
                videoRepository.deleteComment("viewer-1", "s1", comment)
            } throws RuntimeException("Delete failed")
            interactor.actionToResult(
                UserProfileScreenAction.ConfirmDeleteCommentClick("s1", comment)
            ).test {
                assertEquals(UserProfileScreenResult.CommentDeleting("c1"), awaitItem())
                assertEquals(
                    UserProfileScreenResult.CommentDeleteError(
                        commentId = "c1",
                        message = "Delete failed"
                    ),
                    awaitItem()
                )
                awaitComplete()
            }
        }

    @Test
    fun `RecordWatchProgress forwards watch duration when above threshold and signed in`() =
        runTest {
            val interactor = createInteractor("uid-2")
            val short1 = ShortVideo(shortId = "s1", authorUid = "uid-2")
            coEvery { videoRepository.recordWatchProgress("viewer-1", short1, 7_500L) } returns Unit
            interactor.actionToResult(UserProfileScreenAction.RecordWatchProgress(short1, 7_500L))
                .test {
                    awaitComplete()
                }
            coVerify(exactly = 1) {
                videoRepository.recordWatchProgress("viewer-1", short1, 7_500L)
            }
            // Below MIN_WATCH_PROGRESS_MS (500ms) -> ignored
            interactor.actionToResult(UserProfileScreenAction.RecordWatchProgress(short1, 200L))
                .test {
                    awaitComplete()
                }
            coVerify(exactly = 0) {
                videoRepository.recordWatchProgress("viewer-1", short1, 200L)
            }
            // Signed out -> ignored
            every { authRepository.currentUser } returns null
            interactor.actionToResult(UserProfileScreenAction.RecordWatchProgress(short1, 3_000L))
                .test {
                    awaitComplete()
                }
            coVerify(exactly = 0) {
                videoRepository.recordWatchProgress("viewer-1", short1, 3_000L)
            }
        }

    @Test
    fun `LoadMoreComments emits CommentsLoadingMore and CommentsPageLoaded with accurate hasMore and likedIds`() =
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
            val lastPage1Comment = fullPage.last()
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
                videoRepository.loadMoreComments(
                    shortId = "s1",
                    sortOption = CommentSortOption.MOST_POPULAR,
                    lastComment = lastPage1Comment
                )
            } returns fullPage
            coEvery {
                videoRepository.getLikedCommentIds(
                    uid = "viewer-1",
                    shortId = "s1",
                    commentIds = fullPage.map { it.commentId }
                )
            } returns setOf("c0")
            coEvery {
                videoRepository.loadMoreComments(
                    shortId = "s1",
                    sortOption = CommentSortOption.NEWEST,
                    lastComment = partialPage.first()
                )
            } returns partialPage
            coEvery {
                videoRepository.getLikedCommentIds(
                    uid = "viewer-1",
                    shortId = "s1",
                    commentIds = listOf("c_last")
                )
            } returns emptySet()
            // 1. Full page -> hasMore = true
            interactor.actionToResult(
                UserProfileScreenAction.LoadMoreComments(
                    shortId = "s1",
                    sortOption = CommentSortOption.MOST_POPULAR,
                    lastComment = lastPage1Comment
                )
            ).test {
                assertEquals(UserProfileScreenResult.CommentsLoadingMore, awaitItem())
                assertEquals(
                    UserProfileScreenResult.CommentsPageLoaded(
                        newComments = fullPage,
                        likedCommentIds = setOf("c0"),
                        hasMore = true
                    ),
                    awaitItem()
                )
                awaitComplete()
            }
            // 2. Partial page -> hasMore = false
            interactor.actionToResult(
                UserProfileScreenAction.LoadMoreComments(
                    shortId = "s1",
                    sortOption = CommentSortOption.NEWEST,
                    lastComment = partialPage.first()
                )
            ).test {
                assertEquals(UserProfileScreenResult.CommentsLoadingMore, awaitItem())
                assertEquals(
                    UserProfileScreenResult.CommentsPageLoaded(
                        newComments = partialPage,
                        likedCommentIds = emptySet(),
                        hasMore = false
                    ),
                    awaitItem()
                )
                awaitComplete()
            }
        }

    @Test
    fun `LoadMoreShorts and LoadMoreReposts emit loading and paginated results`() = runTest {
        val interactor = createInteractor("uid-2")
        val short2 =
            ShortVideo(shortId = "s2", authorUid = "uid-2", durationMs = 10_000L, createdAt = 900L)
        val repost2 =
            ShortVideo(shortId = "r2", authorUid = "uid-3", durationMs = 14_000L, createdAt = 800L)
        every { videoRepository.formatDurationSeconds(10_000L) } returns "0:10"
        every { videoRepository.formatDurationSeconds(14_000L) } returns "0:14"
        coEvery {
            videoRepository.loadMoreUserShorts(uid = "uid-2", lastCreatedAt = 1_000L)
        } returns listOf(short2)
        coEvery { videoRepository.getLikedShortIds("viewer-1", listOf("s2")) } returns setOf("s2")
        coEvery { videoRepository.getRepostedShortIds("viewer-1", listOf("s2")) } returns emptySet()
        interactor.actionToResult(UserProfileScreenAction.LoadMoreShorts(1_000L)).test {
            assertEquals(UserProfileScreenResult.ShortsLoadingMore, awaitItem())
            assertEquals(
                UserProfileScreenResult.ShortsPageLoaded(
                    newShortItems = listOf(ProfileShortItem(short2, "0:10")),
                    likedShortIds = setOf("s2"),
                    repostedShortIds = emptySet(),
                    hasMore = false
                ),
                awaitItem()
            )
            awaitComplete()
        }
        coEvery {
            videoRepository.loadMoreUserRepostedShorts(uid = "uid-2", lastRepostedAt = 900L)
        } returns RepostedShortsPage(
            shorts = listOf(repost2),
            lastRepostedAt = 800L,
            hasMore = true
        )
        coEvery { videoRepository.getLikedShortIds("viewer-1", listOf("r2")) } returns emptySet()
        coEvery {
            videoRepository.getRepostedShortIds(
                "viewer-1",
                listOf("r2")
            )
        } returns setOf("r2")
        interactor.actionToResult(UserProfileScreenAction.LoadMoreReposts(900L)).test {
            assertEquals(UserProfileScreenResult.RepostsLoadingMore, awaitItem())
            assertEquals(
                UserProfileScreenResult.RepostsPageLoaded(
                    newRepostItems = listOf(ProfileShortItem(repost2, "0:14")),
                    likedShortIds = emptySet(),
                    repostedShortIds = setOf("r2"),
                    lastRepostedAt = 800L,
                    hasMore = true
                ),
                awaitItem()
            )
            awaitComplete()
        }
    }

    @Test
    fun `ToggleFollowClick emits FollowUpdating, FollowToggleCompleted, and handles errors`() =
        runTest {
            val interactor = createInteractor("uid-2")
            // 1. Follow success (initial latestIsFollowing = false -> toggles to true)
            coEvery { userRepository.toggleFollow("viewer-1", "uid-2", false) } returns true
            interactor.actionToResult(UserProfileScreenAction.ToggleFollowClick).test {
                assertEquals(UserProfileScreenResult.FollowUpdating, awaitItem())
                assertEquals(
                    UserProfileScreenResult.FollowToggleCompleted(isFollowing = true),
                    awaitItem()
                )
                awaitComplete()
            }
            // 2. Unfollow failure (latestIsFollowing is now true -> emits FollowToggleError)
            coEvery {
                userRepository.toggleFollow("viewer-1", "uid-2", true)
            } throws RuntimeException("Network error")
            interactor.actionToResult(UserProfileScreenAction.ToggleFollowClick).test {
                assertEquals(UserProfileScreenResult.FollowUpdating, awaitItem())
                assertEquals(
                    UserProfileScreenResult.FollowToggleError("Network error"),
                    awaitItem()
                )
                awaitComplete()
            }
            // 3. Self-follow or signed out -> no-op
            val selfInteractor = createInteractor("viewer-1")
            selfInteractor.actionToResult(UserProfileScreenAction.ToggleFollowClick).test {
                awaitComplete()
            }
            every { authRepository.currentUser } returns null
            interactor.actionToResult(UserProfileScreenAction.ToggleFollowClick).test {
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
    fun `initResults emits FollowerStatusUpdated true when targetUid is in observeFollowerUids`() =
        runTest {
            every { userRepository.observeFollowerUids("viewer-1") } returns flowOf(setOf("uid-2"))
            val results = createInteractor("uid-2").initResults().take(4).toList()
            assertTrue(results.contains(UserProfileScreenResult.FollowerStatusUpdated(true)))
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

    @Test
    fun `TogglePinCommentClick emits optimistic update, delegates to repository, rolls back on error, and guards non-creators or replies`() =
        runTest {
            val interactor = createInteractor("viewer-1")
            val creatorShort = ShortVideo(shortId = "s1", authorUid = "viewer-1")
            val otherCreatorShort = ShortVideo(shortId = "s2", authorUid = "uid-2")
            val topComment = ShortComment(
                commentId = "c1",
                shortId = "s1",
                authorUid = "uid-2",
                text = "Awesome!",
                isPinned = false
            )
            val replyComment = topComment.copy(parentCommentId = "root-1")
            // 1. Creator pins top-level comment -> optimistic update + repository call
            coEvery {
                videoRepository.togglePinComment("viewer-1", creatorShort, topComment, true)
            } returns true
            interactor.actionToResult(
                UserProfileScreenAction.TogglePinCommentClick(
                    shortVideo = creatorShort,
                    comment = topComment,
                    shouldPin = true
                )
            ).test {
                assertEquals(
                    UserProfileScreenResult.CommentPinUpdated(commentId = "c1", isPinned = true),
                    awaitItem()
                )
                awaitComplete()
            }
            coVerify(exactly = 1) {
                videoRepository.togglePinComment("viewer-1", creatorShort, topComment, true)
            }
            // 2. Repository failure rolls back optimistic state and emits CommentPinError
            coEvery {
                videoRepository.togglePinComment("viewer-1", creatorShort, topComment, true)
            } throws RuntimeException("Pin failed")
            interactor.actionToResult(
                UserProfileScreenAction.TogglePinCommentClick(
                    shortVideo = creatorShort,
                    comment = topComment,
                    shouldPin = true
                )
            ).test {
                assertEquals(
                    UserProfileScreenResult.CommentPinUpdated(commentId = "c1", isPinned = true),
                    awaitItem()
                )
                assertEquals(
                    UserProfileScreenResult.CommentPinUpdated(commentId = "c1", isPinned = false),
                    awaitItem()
                )
                assertEquals(
                    UserProfileScreenResult.CommentPinError("Pin failed"),
                    awaitItem()
                )
                awaitComplete()
            }
            // 3. Non-creator -> emits nothing
            interactor.actionToResult(
                UserProfileScreenAction.TogglePinCommentClick(
                    shortVideo = otherCreatorShort,
                    comment = topComment,
                    shouldPin = true
                )
            ).test {
                awaitComplete()
            }
            // 4. Reply comment -> emits nothing
            interactor.actionToResult(
                UserProfileScreenAction.TogglePinCommentClick(
                    shortVideo = creatorShort,
                    comment = replyComment,
                    shouldPin = true
                )
            ).test {
                awaitComplete()
            }
            // 5. Logged-out user -> emits nothing
            every { authRepository.currentUser } returns null
            interactor.actionToResult(
                UserProfileScreenAction.TogglePinCommentClick(
                    shortVideo = creatorShort,
                    comment = topComment,
                    shouldPin = true
                )
            ).test {
                awaitComplete()
            }
        }
}