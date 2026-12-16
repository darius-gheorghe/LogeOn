package com.sapphyx.logeon.test.viewModelImpl.pulse

import androidx.media3.datasource.cache.CacheDataSource
import app.cash.turbine.test
import com.google.firebase.auth.FirebaseUser
import com.sapphyx.logeon.data.model.ShortComment
import com.sapphyx.logeon.data.model.ShortVideo
import com.sapphyx.logeon.data.model.UserProfile
import com.sapphyx.logeon.data.repository.AuthenticationRepository
import com.sapphyx.logeon.data.repository.UserProfileState
import com.sapphyx.logeon.data.repository.UserRepository
import com.sapphyx.logeon.data.repository.VideoRepository
import com.sapphyx.logeon.viewModelImpl.pulse.PulseScreenAction
import com.sapphyx.logeon.viewModelImpl.pulse.PulseScreenInteractor
import com.sapphyx.logeon.viewModelImpl.pulse.PulseScreenResult
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class PulseScreenInteractorTest {

    private lateinit var authRepository: AuthenticationRepository
    private lateinit var userRepository: UserRepository
    private lateinit var videoRepository: VideoRepository
    private lateinit var cacheDataSourceFactory: CacheDataSource.Factory
    private lateinit var firebaseUser: FirebaseUser
    private lateinit var interactor: PulseScreenInteractor
    private lateinit var followingUidsFlow: MutableStateFlow<Set<String>>
    private lateinit var followerUidsFlow: MutableStateFlow<Set<String>>

    @Before
    fun setUp() {
        authRepository = mockk(relaxed = true)
        userRepository = mockk(relaxed = true)
        videoRepository = mockk(relaxed = true)
        cacheDataSourceFactory = mockk(relaxed = true)
        firebaseUser = mockk(relaxed = true)

        followingUidsFlow = MutableStateFlow(emptySet())
        followerUidsFlow = MutableStateFlow(emptySet())

        every { userRepository.followingUidsFlow } returns followingUidsFlow
        every { userRepository.followerUidsFlow } returns followerUidsFlow
        every { userRepository.observeFollowingUids(any()) } returns followingUidsFlow
        every { userRepository.observeFollowerUids(any()) } returns followerUidsFlow

        every { videoRepository.cacheDataSourceFactory } returns cacheDataSourceFactory
        every { authRepository.currentUser } returns firebaseUser
        every { firebaseUser.uid } returns "uid-1"
        every { userRepository.getCachedUserProfile(any()) } returns null
        every { userRepository.followingUidsFlow } returns MutableStateFlow(emptySet())

        every { userRepository.followingUidsFlow } returns MutableStateFlow(emptySet())
        every { userRepository.followerUidsFlow } returns MutableStateFlow(emptySet())
        coEvery { userRepository.ensureFollowerIdsLoaded(any()) } returns emptySet()

        interactor = PulseScreenInteractor(
            authRepository = authRepository,
            userRepository = userRepository,
            videoRepository = videoRepository
        )
    }

    @Test
    fun `initResults emits CacheFactoryReady, FeedLoading, FeedLoaded with liked IDs, and supports Refresh and Retry`() =
        runTest {
            val s1 = ShortVideo(shortId = "s1", authorUid = "a1")
            val s2 = ShortVideo(shortId = "s2", authorUid = "a2")
            coEvery {
                videoRepository.getRecommendedShorts(
                    uid = "uid-1",
                    forceRefresh = false
                )
            } returns listOf(s1, s2)
            coEvery {
                videoRepository.getRecommendedShorts(
                    uid = "uid-1",
                    forceRefresh = true
                )
            } returns listOf(s2)
            coEvery { videoRepository.getLikedShortIds("uid-1", listOf("s1", "s2")) } returns setOf(
                "s1"
            )
            coEvery { videoRepository.getLikedShortIds("uid-1", listOf("s2")) } returns emptySet()

            interactor.initResults().test {
                val initialItems = List(6) { awaitItem() }
                assertTrue(
                    initialItems.contains(
                        PulseScreenResult.CacheFactoryReady(cacheDataSourceFactory)
                    )
                )
                assertTrue(initialItems.contains(PulseScreenResult.CurrentUserReady("uid-1")))
                assertTrue(initialItems.contains(PulseScreenResult.FeedLoading))
                assertTrue(
                    initialItems.contains(
                        PulseScreenResult.FeedLoaded(
                            shorts = listOf(s1, s2),
                            likedShortIds = setOf("s1")
                        )
                    )
                )
                assertTrue(initialItems.contains(PulseScreenResult.FollowingSetSynced(emptySet())))

                // RefreshFeed emits FeedRefreshing then FeedLoaded(forceRefresh = true)
                interactor.actionToResult(PulseScreenAction.RefreshFeed).test {
                    assertEquals(PulseScreenResult.FeedRefreshing, awaitItem())
                    awaitComplete()
                }
                assertEquals(
                    PulseScreenResult.FeedLoaded(
                        shorts = listOf(s2),
                        likedShortIds = emptySet()
                    ),
                    awaitItem()
                )

                // RetryFeedLoad emits FeedLoading then FeedLoaded(forceRefresh = false)
                interactor.actionToResult(PulseScreenAction.RetryFeedLoad).test {
                    assertEquals(PulseScreenResult.FeedLoading, awaitItem())
                    awaitComplete()
                }
                assertEquals(PulseScreenResult.FeedLoading, awaitItem())
                assertEquals(
                    PulseScreenResult.FeedLoaded(
                        shorts = listOf(s1, s2),
                        likedShortIds = setOf("s1")
                    ),
                    awaitItem()
                )

                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `initResults skips isShortLiked when user is logged out and emits FeedError on failure`() =
        runTest {
            every { authRepository.currentUser } returns null
            val s1 = ShortVideo(shortId = "s1", authorUid = "a1")
            coEvery {
                videoRepository.getRecommendedShorts(
                    uid = "",
                    forceRefresh = false
                )
            } returns listOf(s1)

            interactor.initResults().test {
                val initialItems = List(6) { awaitItem() }
                assertTrue(
                    initialItems.contains(
                        PulseScreenResult.CacheFactoryReady(cacheDataSourceFactory)
                    )
                )
                assertTrue(initialItems.contains(PulseScreenResult.CurrentUserReady("")))
                assertTrue(initialItems.contains(PulseScreenResult.FeedLoading))
                assertTrue(
                    initialItems.contains(
                        PulseScreenResult.FeedLoaded(
                            shorts = listOf(s1),
                            likedShortIds = emptySet()
                        )
                    )
                )
                assertTrue(initialItems.contains(PulseScreenResult.FollowingSetSynced(emptySet())))

                // Trigger retry with exception (null message -> fallback message)
                coEvery {
                    videoRepository.getRecommendedShorts(
                        uid = "",
                        forceRefresh = false
                    )
                } throws RuntimeException()
                interactor.actionToResult(PulseScreenAction.RetryFeedLoad).test {
                    assertEquals(PulseScreenResult.FeedLoading, awaitItem())
                    awaitComplete()
                }
                assertEquals(PulseScreenResult.FeedLoading, awaitItem())
                assertEquals(
                    PulseScreenResult.FeedError("Unable to load Pulse feed."),
                    awaitItem()
                )

                // Trigger retry with explicit error message
                coEvery {
                    videoRepository.getRecommendedShorts(
                        uid = "",
                        forceRefresh = false
                    )
                } throws RuntimeException("Custom feed error")
                interactor.actionToResult(PulseScreenAction.RetryFeedLoad).test {
                    assertEquals(PulseScreenResult.FeedLoading, awaitItem())
                    awaitComplete()
                }
                assertEquals(PulseScreenResult.FeedLoading, awaitItem())
                assertEquals(
                    PulseScreenResult.FeedError("Custom feed error"),
                    awaitItem()
                )

                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `comments sheet actions stream comments, handle errors, and clear on dismiss`() = runTest {
        val short = ShortVideo(shortId = "s1", authorUid = "a1")
        val comment =
            ShortComment(commentId = "c1", shortId = "s1", authorUid = "u2", text = "Nice!")

        every { videoRepository.observeShortComments("s1") } returns flowOf(listOf(comment))

        interactor.initResults().test {
            // Drain initial 6 startup emissions
            val initialItems = List(6) { awaitItem() }
            assertTrue(
                initialItems.contains(
                    PulseScreenResult.CacheFactoryReady(cacheDataSourceFactory)
                )
            )
            assertTrue(initialItems.contains(PulseScreenResult.CurrentUserReady("uid-1")))
            assertTrue(initialItems.contains(PulseScreenResult.FeedLoading))
            assertTrue(initialItems.contains(PulseScreenResult.FeedLoaded(emptyList(), emptySet())))
            assertTrue(initialItems.contains(PulseScreenResult.FollowingSetSynced(emptySet())))

            // Open comments sheet
            interactor.actionToResult(PulseScreenAction.OpenCommentsClick(short)).test {
                assertEquals(PulseScreenResult.CommentsSheetOpened(short), awaitItem())
                awaitComplete()
            }
            assertEquals(PulseScreenResult.CommentsUpdated(listOf(comment)), awaitItem())

            // Dismiss comments sheet -> emits empty list
            interactor.actionToResult(PulseScreenAction.DismissCommentsClick).test {
                assertEquals(PulseScreenResult.CommentsSheetDismissed, awaitItem())
                awaitComplete()
            }
            assertEquals(PulseScreenResult.CommentsUpdated(emptyList()), awaitItem())

            // Error in observeShortComments falls back to empty list
            every { videoRepository.observeShortComments("s2") } returns flow {
                throw RuntimeException("Comments failed")
            }
            val short2 = ShortVideo(shortId = "s2", authorUid = "a1")
            interactor.actionToResult(PulseScreenAction.OpenCommentsClick(short2)).test {
                assertEquals(PulseScreenResult.CommentsSheetOpened(short2), awaitItem())
                awaitComplete()
            }
            assertEquals(PulseScreenResult.CommentsUpdated(emptyList()), awaitItem())

            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `simple UI actions map to expected results`() = runTest {
        interactor.actionToResult(PulseScreenAction.SearchClick).test {
            assertEquals(PulseScreenResult.NavigateToSearch, awaitItem())
            awaitComplete()
        }

        interactor.actionToResult(PulseScreenAction.AuthorClick("uid-1")).test {
            assertEquals(
                PulseScreenResult.NavigateToUser(targetUid = "uid-1", isCurrentUser = true),
                awaitItem()
            )
            awaitComplete()
        }

        interactor.actionToResult(PulseScreenAction.AuthorClick("uid-2")).test {
            assertEquals(
                PulseScreenResult.NavigateToUser(targetUid = "uid-2", isCurrentUser = false),
                awaitItem()
            )
            awaitComplete()
        }

        interactor.actionToResult(PulseScreenAction.ToggleMuteClick).test {
            assertEquals(PulseScreenResult.MuteToggled, awaitItem())
            awaitComplete()
        }
        interactor.actionToResult(PulseScreenAction.HideShortClick("s1")).test {
            assertEquals(PulseScreenResult.ShortHidden("s1"), awaitItem())
            awaitComplete()
        }
        interactor.actionToResult(PulseScreenAction.CommentInputChanged("Hello")).test {
            assertEquals(PulseScreenResult.CommentInputUpdated("Hello"), awaitItem())
            awaitComplete()
        }
    }

    @Test
    fun `ToggleLikeClick emits optimistic update, calls repository, and rolls back on failure`() =
        runTest {
            val short = ShortVideo(shortId = "s1", authorUid = "a1")
            // 1. Like success (false -> true)
            coEvery { videoRepository.toggleShortLike("uid-1", short, false) } returns true
            interactor.actionToResult(
                PulseScreenAction.ToggleLikeClick(
                    short,
                    currentlyLiked = false
                )
            )
                .test {
                    assertEquals(
                        PulseScreenResult.LikeUpdated(
                            shortId = "s1",
                            isLiked = true,
                            deltaCount = 1L
                        ),
                        awaitItem()
                    )
                    awaitComplete()
                }
            coVerify(exactly = 1) { videoRepository.toggleShortLike("uid-1", short, false) }
            // 2. Unlike success (true -> false)
            coEvery { videoRepository.toggleShortLike("uid-1", short, true) } returns false
            interactor.actionToResult(
                PulseScreenAction.ToggleLikeClick(
                    short,
                    currentlyLiked = true
                )
            )
                .test {
                    assertEquals(
                        PulseScreenResult.LikeUpdated(
                            shortId = "s1",
                            isLiked = false,
                            deltaCount = -1L
                        ),
                        awaitItem()
                    )
                    awaitComplete()
                }
            // 3. Like failure rolls back optimistic state
            coEvery {
                videoRepository.toggleShortLike(
                    "uid-1",
                    short,
                    false
                )
            } throws RuntimeException("Boom")
            interactor.actionToResult(
                PulseScreenAction.ToggleLikeClick(
                    short,
                    currentlyLiked = false
                )
            )
                .test {
                    assertEquals(
                        PulseScreenResult.LikeUpdated(
                            shortId = "s1",
                            isLiked = true,
                            deltaCount = 1L
                        ),
                        awaitItem()
                    )
                    assertEquals(
                        PulseScreenResult.LikeUpdated(
                            shortId = "s1",
                            isLiked = false,
                            deltaCount = -1L
                        ),
                        awaitItem()
                    )
                    awaitComplete()
                }
            // 4. Unlike failure rolls back optimistic state
            coEvery {
                videoRepository.toggleShortLike(
                    "uid-1",
                    short,
                    true
                )
            } throws RuntimeException("Boom")
            interactor.actionToResult(
                PulseScreenAction.ToggleLikeClick(
                    short,
                    currentlyLiked = true
                )
            )
                .test {
                    assertEquals(
                        PulseScreenResult.LikeUpdated(
                            shortId = "s1",
                            isLiked = false,
                            deltaCount = -1L
                        ),
                        awaitItem()
                    )
                    assertEquals(
                        PulseScreenResult.LikeUpdated(
                            shortId = "s1",
                            isLiked = true,
                            deltaCount = 1L
                        ),
                        awaitItem()
                    )
                    awaitComplete()
                }
            // 5. Logged-out user -> emits nothing
            every { authRepository.currentUser } returns null
            interactor.actionToResult(
                PulseScreenAction.ToggleLikeClick(
                    short,
                    currentlyLiked = false
                )
            )
                .test {
                    awaitComplete()
                }
        }

    @Test
    fun `SubmitCommentClick validates blank text, resolves profile or fallback, submits, and handles errors`() =
        runTest {
            val short = ShortVideo(shortId = "s1", authorUid = "a1")
            val profile = UserProfile(uid = "uid-1", username = "alex")
            // 1a. Blank text emits nothing
            interactor.actionToResult(PulseScreenAction.SubmitCommentClick(short, "   ")).test {
                awaitComplete()
            }

            // 1b. Uses cached UserProfile immediately without calling observeUserProfile
            every { userRepository.getCachedUserProfile("uid-1") } returns profile
            coEvery { videoRepository.addComment(short, profile, "Cached!") } returns
                    ShortComment(commentId = "c0", text = "Cached!")
            interactor.actionToResult(PulseScreenAction.SubmitCommentClick(short, "Cached!"))
                .test {
                    assertEquals(PulseScreenResult.CommentSubmitting, awaitItem())
                    assertEquals(PulseScreenResult.CommentSubmitted("s1"), awaitItem())
                    awaitComplete()
                }
            coVerify(exactly = 0) { userRepository.observeUserProfile("uid-1") }
            every { userRepository.getCachedUserProfile("uid-1") } returns null

            // 2. Success with loaded UserProfile
            every { userRepository.observeUserProfile("uid-1") } returns flowOf(
                UserProfileState.Loading,
                UserProfileState.Success(profile)
            )
            coEvery { videoRepository.addComment(short, profile, "Awesome!") } returns
                    ShortComment(commentId = "c1", text = "Awesome!")
            interactor.actionToResult(PulseScreenAction.SubmitCommentClick(short, "  Awesome!  "))
                .test {
                    assertEquals(PulseScreenResult.CommentSubmitting, awaitItem())
                    assertEquals(PulseScreenResult.CommentSubmitted("s1"), awaitItem())
                    awaitComplete()
                }

            // 3. Fallback profile when UserProfileState is NotFound (with displayName -> sanitized username)
            every { userRepository.observeUserProfile("uid-1") } returns flowOf(UserProfileState.NotFound)
            every { firebaseUser.displayName } returns "Alex Pop"
            val fallbackProfile1 = UserProfile(uid = "uid-1", username = "alex_pop")
            coEvery { videoRepository.addComment(short, fallbackProfile1, "Hi") } returns
                    ShortComment(commentId = "c2", text = "Hi")
            interactor.actionToResult(PulseScreenAction.SubmitCommentClick(short, "Hi")).test {
                assertEquals(PulseScreenResult.CommentSubmitting, awaitItem())
                assertEquals(PulseScreenResult.CommentSubmitted("s1"), awaitItem())
                awaitComplete()
            }

            // 4. Fallback profile when displayName is null -> "user"
            every { firebaseUser.displayName } returns null
            val fallbackProfile2 = UserProfile(uid = "uid-1", username = "user")
            coEvery { videoRepository.addComment(short, fallbackProfile2, "Yo") } returns
                    ShortComment(commentId = "c3", text = "Yo")
            interactor.actionToResult(PulseScreenAction.SubmitCommentClick(short, "Yo")).test {
                assertEquals(PulseScreenResult.CommentSubmitting, awaitItem())
                assertEquals(PulseScreenResult.CommentSubmitted("s1"), awaitItem())
                awaitComplete()
            }

            // 5. Exception emits CommentSubmitError (explicit message and fallback message)
            coEvery {
                videoRepository.addComment(
                    any(),
                    any(),
                    any()
                )
            } throws RuntimeException("Post failed")
            interactor.actionToResult(PulseScreenAction.SubmitCommentClick(short, "Fail1")).test {
                assertEquals(PulseScreenResult.CommentSubmitting, awaitItem())
                assertEquals(PulseScreenResult.CommentSubmitError("Post failed"), awaitItem())
                awaitComplete()
            }
            coEvery { videoRepository.addComment(any(), any(), any()) } throws RuntimeException()
            interactor.actionToResult(PulseScreenAction.SubmitCommentClick(short, "Fail2")).test {
                assertEquals(PulseScreenResult.CommentSubmitting, awaitItem())
                assertEquals(
                    PulseScreenResult.CommentSubmitError("Unable to post comment."),
                    awaitItem()
                )
                awaitComplete()
            }

            // 6. Logged-out user -> emits nothing
            every { authRepository.currentUser } returns null
            interactor.actionToResult(PulseScreenAction.SubmitCommentClick(short, "Test")).test {
                awaitComplete()
            }
        }

    @Test
    fun `RecordWatchProgress calls repository when logged in and no-ops when logged out`() =
        runTest {
            val short = ShortVideo(shortId = "s1", authorUid = "a1", durationMs = 10_000L)
            interactor.actionToResult(PulseScreenAction.RecordWatchProgress(short, 9_000L)).test {
                awaitComplete()
            }
            coVerify(exactly = 1) { videoRepository.recordWatchProgress("uid-1", short, 9_000L) }
            every { authRepository.currentUser } returns null
            interactor.actionToResult(PulseScreenAction.RecordWatchProgress(short, 9_000L)).test {
                awaitComplete()
            }
            coVerify(exactly = 1) { videoRepository.recordWatchProgress(any(), any(), any()) }
            assertTrue(true)
        }

    @Test
    fun `PrecacheShort delegates to videoRepository precacheShort`() = runTest {
        interactor.actionToResult(PulseScreenAction.PrecacheShort("https://example.com"))
            .test {
                awaitComplete()
            }

        coVerify(exactly = 1) { videoRepository.precacheShort("https://example.com") }
    }

    @Test
    fun `loadMoreComments emits CommentsLoadingMore and CommentsPageLoaded with accurate hasMore flag`() =
        runTest {
            val fullPage = List(VideoRepository.COMMENTS_PAGE_SIZE.toInt()) { index ->
                ShortComment(
                    commentId = "c$index",
                    shortId = "s1",
                    authorUid = "u1",
                    text = "Comment $index",
                    createdAt = 1_000L + index
                )
            }
            val partialPage = listOf(
                ShortComment(
                    commentId = "c_last",
                    shortId = "s1",
                    authorUid = "u2",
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
                PulseScreenAction.LoadMoreComments(shortId = "s1", afterCreatedAt = 999L)
            ).test {
                assertEquals(PulseScreenResult.CommentsLoadingMore, awaitItem())
                assertEquals(
                    PulseScreenResult.CommentsPageLoaded(
                        newComments = fullPage,
                        hasMore = true
                    ),
                    awaitItem()
                )
                awaitComplete()
            }

            // 2. Partial page -> hasMore = false
            interactor.actionToResult(
                PulseScreenAction.LoadMoreComments(shortId = "s1", afterCreatedAt = 1_019L)
            ).test {
                assertEquals(PulseScreenResult.CommentsLoadingMore, awaitItem())
                assertEquals(
                    PulseScreenResult.CommentsPageLoaded(
                        newComments = partialPage,
                        hasMore = false
                    ),
                    awaitItem()
                )
                awaitComplete()
            }
        }

    @Test
    fun `ToggleFollowClick emits optimistic FollowUpdated, calls repository, and rolls back on failure`() =
        runTest {
            // 1. Follow success (false -> true)
            coEvery { userRepository.toggleFollow("uid-1", "a1", false) } returns true
            interactor.actionToResult(
                PulseScreenAction.ToggleFollowAuthorClick(
                    authorUid = "a1",
                    currentlyFollowing = false
                )
            ).test {
                assertEquals(
                    PulseScreenResult.FollowUpdated(targetUid = "a1", isFollowing = true),
                    awaitItem()
                )
                awaitComplete()
            }
            coVerify(exactly = 1) { userRepository.toggleFollow("uid-1", "a1", false) }

            // 2. Follow failure rolls back optimistic state (true -> false)
            coEvery {
                userRepository.toggleFollow("uid-1", "a1", false)
            } throws RuntimeException("Follow failed")
            interactor.actionToResult(
                PulseScreenAction.ToggleFollowAuthorClick(
                    authorUid = "a1",
                    currentlyFollowing = false
                )
            ).test {
                assertEquals(
                    PulseScreenResult.FollowUpdated(targetUid = "a1", isFollowing = true),
                    awaitItem()
                )
                assertEquals(
                    PulseScreenResult.FollowUpdated(targetUid = "a1", isFollowing = false),
                    awaitItem()
                )
                awaitComplete()
            }

            // 3. Self-follow or logged-out user -> emits nothing
            interactor.actionToResult(
                PulseScreenAction.ToggleFollowAuthorClick(
                    authorUid = "uid-1",
                    currentlyFollowing = false
                )
            ).test {
                awaitComplete()
            }

            every { authRepository.currentUser } returns null
            interactor.actionToResult(
                PulseScreenAction.ToggleFollowAuthorClick(
                    authorUid = "a1",
                    currentlyFollowing = false
                )
            ).test {
                awaitComplete()
            }
        }


    @Test
    fun `ShortViewed delegates to videoRepository recordShortView without emitting results`() =
        runTest {
            val short = ShortVideo(shortId = "s1", authorUid = "a1")
            coEvery { videoRepository.recordShortView("uid-1", short, 2_500L) } returns true

            interactor.actionToResult(
                PulseScreenAction.ShortViewed(shortVideo = short, watchedMs = 2_500L)
            ).test {
                awaitComplete()
            }

            coVerify(exactly = 1) { videoRepository.recordShortView("uid-1", short, 2_500L) }
        }

    @Test
    fun `initResults loads and syncs followerUidsFlow into FollowerSetSynced`() = runTest {
        every { userRepository.observeFollowerUids("uid-1") } returns MutableStateFlow(
            setOf("follower-1", "follower-2")
        )

        interactor.initResults().test {
            val initialItems = List(6) { awaitItem() }
            assertTrue(
                initialItems.contains(
                    PulseScreenResult.FollowerSetSynced(setOf("follower-1", "follower-2"))
                )
            )
            cancelAndIgnoreRemainingEvents()
        }

        verify(exactly = 1) { userRepository.observeFollowerUids("uid-1") }
    }

    @Test
    fun `initResults streams real-time FollowingSetSynced and FollowerSetSynced updates`() =
        runTest {
            interactor.initResults().test {
                // Drain initial 6 startup emissions
                List(6) { awaitItem() }

                followerUidsFlow.value = setOf("a1")
                assertEquals(
                    PulseScreenResult.FollowerSetSynced(setOf("a1")),
                    awaitItem()
                )

                followingUidsFlow.value = setOf("a2")
                assertEquals(
                    PulseScreenResult.FollowingSetSynced(setOf("a2")),
                    awaitItem()
                )

                // When removed as a follower by a2, followingUidsFlow drops a2 in real time
                followingUidsFlow.value = emptySet()
                assertEquals(
                    PulseScreenResult.FollowingSetSynced(emptySet()),
                    awaitItem()
                )

                cancelAndIgnoreRemainingEvents()
            }
        }
}