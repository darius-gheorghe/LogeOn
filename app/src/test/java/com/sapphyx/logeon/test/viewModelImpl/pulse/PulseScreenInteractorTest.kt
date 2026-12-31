package com.sapphyx.logeon.test.viewModelImpl.pulse

import androidx.media3.datasource.cache.CacheDataSource
import app.cash.turbine.test
import com.google.firebase.auth.FirebaseUser
import com.sapphyx.logeon.data.model.CommentSortOption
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
import kotlinx.coroutines.flow.emptyFlow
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
    private lateinit var currentUidFlow: MutableStateFlow<String>
    private lateinit var followingUidsFlow: MutableStateFlow<Set<String>>
    private lateinit var followerUidsFlow: MutableStateFlow<Set<String>>

    @Before
    fun setUp() {
        authRepository = mockk(relaxed = true)
        userRepository = mockk(relaxed = true)
        videoRepository = mockk(relaxed = true)
        cacheDataSourceFactory = mockk(relaxed = true)
        firebaseUser = mockk(relaxed = true)

        currentUidFlow = MutableStateFlow("uid-1")
        followingUidsFlow = MutableStateFlow(emptySet())
        followerUidsFlow = MutableStateFlow(emptySet())

        every { authRepository.observeCurrentUserId() } returns currentUidFlow
        every { authRepository.currentUser } returns firebaseUser
        every { firebaseUser.uid } returns "uid-1"

        every { userRepository.followingUidsFlow } returns followingUidsFlow
        every { userRepository.followerUidsFlow } returns followerUidsFlow
        every { userRepository.observeFollowingUids(any()) } returns followingUidsFlow
        every { userRepository.observeFollowerUids(any()) } returns followerUidsFlow
        every { userRepository.getCachedUserProfile(any()) } returns null

        every { videoRepository.cacheDataSourceFactory } returns cacheDataSourceFactory
        every { videoRepository.feedInvalidated } returns emptyFlow()
        coEvery { videoRepository.getLikedShortIds(any(), any()) } returns emptySet()
        coEvery { videoRepository.getRepostedShortIds(any(), any()) } returns emptySet()
        coEvery { videoRepository.getLikedCommentIds(any(), any(), any()) } returns emptySet()

        interactor = PulseScreenInteractor(
            authRepository = authRepository,
            userRepository = userRepository,
            videoRepository = videoRepository
        )
    }

    @Test
    fun `initResults emits CacheFactoryReady, FeedLoading, FeedLoaded with liked and reposted IDs, and supports Refresh and Retry`() =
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
            coEvery {
                videoRepository.getLikedShortIds("uid-1", listOf("s1", "s2"))
            } returns setOf("s1")
            coEvery {
                videoRepository.getRepostedShortIds("uid-1", listOf("s1", "s2"))
            } returns setOf("s2")
            coEvery { videoRepository.getLikedShortIds("uid-1", listOf("s2")) } returns emptySet()
            coEvery {
                videoRepository.getRepostedShortIds(
                    "uid-1",
                    listOf("s2")
                )
            } returns emptySet()

            interactor.initResults().test {
                // 1 cache + 1 currentUser + 2 feed + 1 following + 1 follower = 6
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
                            likedShortIds = setOf("s1"),
                            repostedShortIds = setOf("s2")
                        )
                    )
                )
                assertTrue(initialItems.contains(PulseScreenResult.FollowingSetSynced(emptySet())))
                assertTrue(initialItems.contains(PulseScreenResult.FollowerSetSynced(emptySet())))

                // RefreshFeed emits FeedRefreshing then FeedLoaded(forceRefresh = true)
                interactor.actionToResult(PulseScreenAction.RefreshFeed).test {
                    assertEquals(PulseScreenResult.FeedRefreshing, awaitItem())
                    awaitComplete()
                }
                assertEquals(
                    PulseScreenResult.FeedLoaded(
                        shorts = listOf(s2),
                        likedShortIds = emptySet(),
                        repostedShortIds = emptySet()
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
                        likedShortIds = setOf("s1"),
                        repostedShortIds = setOf("s2")
                    ),
                    awaitItem()
                )

                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `initResults skips liked and reposted lookups when logged out and emits FeedError on failure`() =
        runTest {
            every { authRepository.currentUser } returns null
            currentUidFlow.value = ""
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
                            likedShortIds = emptySet(),
                            repostedShortIds = emptySet()
                        )
                    )
                )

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
    fun `comments sheet actions stream comments with sort option and liked IDs, handle errors, and clear cache scope on dismiss`() =
        runTest {
            val short = ShortVideo(shortId = "s1", authorUid = "a1")
            val comment =
                ShortComment(commentId = "c1", shortId = "s1", authorUid = "u2", text = "Nice!")
            val newestComment =
                ShortComment(commentId = "c2", shortId = "s1", authorUid = "u3", text = "Newest!")
            every {
                videoRepository.observeShortComments("s1", CommentSortOption.MOST_POPULAR)
            } returns flowOf(listOf(comment))
            every {
                videoRepository.observeShortComments("s1", CommentSortOption.NEWEST)
            } returns flowOf(listOf(newestComment))
            coEvery {
                videoRepository.getLikedCommentIds("uid-1", "s1", listOf("c1"))
            } returns setOf("c1")
            coEvery {
                videoRepository.getLikedCommentIds("uid-1", "s1", listOf("c2"))
            } returns emptySet()
            interactor.initResults().test {
                // Drain initial 6 startup emissions
                val initialItems = List(6) { awaitItem() }
                assertTrue(
                    initialItems.contains(
                        PulseScreenResult.FeedLoaded(emptyList(), emptySet(), emptySet())
                    )
                )
                // Open comments sheet (defaults to MOST_POPULAR)
                interactor.actionToResult(PulseScreenAction.OpenCommentsClick(short)).test {
                    assertEquals(
                        PulseScreenResult.CommentsSheetOpened(
                            shortVideo = short,
                            sortOption = CommentSortOption.MOST_POPULAR
                        ),
                        awaitItem()
                    )
                    awaitComplete()
                }
                assertEquals(
                    PulseScreenResult.CommentsUpdated(
                        comments = listOf(comment),
                        likedCommentIds = setOf("c1")
                    ),
                    awaitItem()
                )
                // Switch sort option to NEWEST -> re-subscribes stream
                interactor.actionToResult(
                    PulseScreenAction.ChangeCommentSortOption(CommentSortOption.NEWEST)
                ).test {
                    assertEquals(
                        PulseScreenResult.CommentSortOptionChanged(CommentSortOption.NEWEST),
                        awaitItem()
                    )
                    awaitComplete()
                }
                assertEquals(
                    PulseScreenResult.CommentsUpdated(
                        comments = listOf(newestComment),
                        likedCommentIds = emptySet()
                    ),
                    awaitItem()
                )
                // Dismiss comments sheet -> clears comment like scope and emits CommentsSheetDismissed
                interactor.actionToResult(PulseScreenAction.DismissCommentsClick).test {
                    assertEquals(PulseScreenResult.CommentsSheetDismissed, awaitItem())
                    awaitComplete()
                }
                verify(exactly = 1) {
                    videoRepository.clearCommentLikeScope(uid = "uid-1", shortId = "s1")
                }
                // Error in observeShortComments falls back to empty list
                every {
                    videoRepository.observeShortComments("s2", CommentSortOption.MOST_POPULAR)
                } returns flow {
                    throw RuntimeException("Comments failed")
                }
                val short2 = ShortVideo(shortId = "s2", authorUid = "a1")
                interactor.actionToResult(PulseScreenAction.OpenCommentsClick(short2)).test {
                    assertEquals(
                        PulseScreenResult.CommentsSheetOpened(
                            shortVideo = short2,
                            sortOption = CommentSortOption.MOST_POPULAR
                        ),
                        awaitItem()
                    )
                    awaitComplete()
                }
                assertEquals(
                    PulseScreenResult.CommentsUpdated(emptyList(), emptySet()),
                    awaitItem()
                )
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `simple UI actions, reply actions, and delete dialog actions map to expected results`() =
        runTest {
            val comment = ShortComment(commentId = "c1", shortId = "s1", text = "Hi")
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
            interactor.actionToResult(PulseScreenAction.ReplyToCommentClick(comment)).test {
                assertEquals(PulseScreenResult.ReplyingToCommentChanged(comment), awaitItem())
                awaitComplete()
            }
            interactor.actionToResult(PulseScreenAction.CancelReplyClick).test {
                assertEquals(PulseScreenResult.ReplyingToCommentChanged(null), awaitItem())
                awaitComplete()
            }
            interactor.actionToResult(PulseScreenAction.RequestDeleteCommentClick(comment)).test {
                assertEquals(
                    PulseScreenResult.DeleteCommentConfirmationRequested(comment),
                    awaitItem()
                )
                awaitComplete()
            }
            interactor.actionToResult(PulseScreenAction.DismissDeleteCommentDialog).test {
                assertEquals(
                    PulseScreenResult.DeleteCommentConfirmationRequested(null),
                    awaitItem()
                )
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
                PulseScreenAction.ToggleLikeClick(short, currentlyLiked = false)
            ).test {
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
                PulseScreenAction.ToggleLikeClick(short, currentlyLiked = true)
            ).test {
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
                videoRepository.toggleShortLike("uid-1", short, false)
            } throws RuntimeException("Boom")
            interactor.actionToResult(
                PulseScreenAction.ToggleLikeClick(short, currentlyLiked = false)
            ).test {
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
                videoRepository.toggleShortLike("uid-1", short, true)
            } throws RuntimeException("Boom")
            interactor.actionToResult(
                PulseScreenAction.ToggleLikeClick(short, currentlyLiked = true)
            ).test {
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
                PulseScreenAction.ToggleLikeClick(short, currentlyLiked = false)
            ).test {
                awaitComplete()
            }
        }

    @Test
    fun `ToggleRepostClick emits optimistic update, calls repository, and rolls back on failure`() =
        runTest {
            val short = ShortVideo(shortId = "s1", authorUid = "a1")

            // 1. Repost success (false -> true)
            coEvery { videoRepository.toggleShortRepost("uid-1", short, false) } returns true
            interactor.actionToResult(
                PulseScreenAction.ToggleRepostClick(short, currentlyReposted = false)
            ).test {
                assertEquals(
                    PulseScreenResult.RepostUpdated(
                        shortId = "s1",
                        isReposted = true,
                        deltaCount = 1L
                    ),
                    awaitItem()
                )
                awaitComplete()
            }
            coVerify(exactly = 1) { videoRepository.toggleShortRepost("uid-1", short, false) }

            // 2. Repost failure rolls back optimistic state
            coEvery {
                videoRepository.toggleShortRepost("uid-1", short, false)
            } throws RuntimeException("Boom")
            interactor.actionToResult(
                PulseScreenAction.ToggleRepostClick(short, currentlyReposted = false)
            ).test {
                assertEquals(
                    PulseScreenResult.RepostUpdated(
                        shortId = "s1",
                        isReposted = true,
                        deltaCount = 1L
                    ),
                    awaitItem()
                )
                assertEquals(
                    PulseScreenResult.RepostUpdated(
                        shortId = "s1",
                        isReposted = false,
                        deltaCount = -1L
                    ),
                    awaitItem()
                )
                awaitComplete()
            }

            // 3. Logged-out user -> emits nothing
            every { authRepository.currentUser } returns null
            interactor.actionToResult(
                PulseScreenAction.ToggleRepostClick(short, currentlyReposted = false)
            ).test {
                awaitComplete()
            }
        }

    @Test
    fun `SubmitCommentClick validates blank text, resolves profile or fallback, submits top-level and reply comments, and handles errors`() =
        runTest {
            val short = ShortVideo(shortId = "s1", authorUid = "a1")
            val profile = UserProfile(uid = "uid-1", username = "alex")

            // 1a. Blank text emits nothing
            interactor.actionToResult(PulseScreenAction.SubmitCommentClick(short, "   ")).test {
                awaitComplete()
            }

            // 1b. Uses cached UserProfile immediately without calling observeUserProfile
            every { userRepository.getCachedUserProfile("uid-1") } returns profile
            val createdCached = ShortComment(commentId = "c0", shortId = "s1", text = "Cached!")
            coEvery {
                videoRepository.addComment(
                    short = short,
                    authorProfile = profile,
                    text = "Cached!",
                    parentCommentId = null,
                    replyToUid = null,
                    replyToUsername = null
                )
            } returns createdCached
            interactor.actionToResult(PulseScreenAction.SubmitCommentClick(short, "Cached!"))
                .test {
                    assertEquals(PulseScreenResult.CommentSubmitting, awaitItem())
                    assertEquals(
                        PulseScreenResult.CommentSubmitted("s1", createdCached),
                        awaitItem()
                    )
                    awaitComplete()
                }
            coVerify(exactly = 0) { userRepository.observeUserProfile("uid-1") }
            // 1c. Reply to nested reply resolves parentCommentId to root commentId
            val nestedTarget = ShortComment(
                commentId = "r1",
                shortId = "s1",
                authorUid = "uid-2",
                authorUsername = "sam",
                parentCommentId = "c_root"
            )
            val createdReply = ShortComment(
                commentId = "r2",
                shortId = "s1",
                authorUid = "uid-1",
                text = "Reply text",
                parentCommentId = "c_root",
                replyToUid = "uid-2",
                replyToUsername = "sam"
            )
            coEvery {
                videoRepository.addComment(
                    short = short,
                    authorProfile = profile,
                    text = "Reply text",
                    parentCommentId = "c_root",
                    replyToUid = "uid-2",
                    replyToUsername = "sam"
                )
            } returns createdReply
            interactor.actionToResult(
                PulseScreenAction.SubmitCommentClick(
                    shortVideo = short,
                    text = "Reply text",
                    replyingToComment = nestedTarget
                )
            ).test {
                assertEquals(PulseScreenResult.CommentSubmitting, awaitItem())
                assertEquals(
                    PulseScreenResult.CommentSubmitted("s1", createdReply),
                    awaitItem()
                )
                awaitComplete()
            }
            every { userRepository.getCachedUserProfile("uid-1") } returns null
            // 2. Success with loaded UserProfile
            every { userRepository.observeUserProfile("uid-1") } returns flowOf(
                UserProfileState.Loading,
                UserProfileState.Success(profile)
            )
            val createdAwesome = ShortComment(commentId = "c1", shortId = "s1", text = "Awesome!")
            coEvery {
                videoRepository.addComment(
                    short = short,
                    authorProfile = profile,
                    text = "Awesome!",
                    parentCommentId = null,
                    replyToUid = null,
                    replyToUsername = null
                )
            } returns createdAwesome
            interactor.actionToResult(PulseScreenAction.SubmitCommentClick(short, "  Awesome!  "))
                .test {
                    assertEquals(PulseScreenResult.CommentSubmitting, awaitItem())
                    assertEquals(
                        PulseScreenResult.CommentSubmitted("s1", createdAwesome),
                        awaitItem()
                    )
                    awaitComplete()
                }
            // 3. Fallback profile when UserProfileState is NotFound (with displayName -> sanitized username)
            every { userRepository.observeUserProfile("uid-1") } returns flowOf(UserProfileState.NotFound)
            every { firebaseUser.displayName } returns "Alex Pop"
            val fallbackProfile1 = UserProfile(uid = "uid-1", username = "alex_pop")
            val createdHi = ShortComment(commentId = "c2", shortId = "s1", text = "Hi")
            coEvery {
                videoRepository.addComment(
                    short = short,
                    authorProfile = fallbackProfile1,
                    text = "Hi",
                    parentCommentId = null,
                    replyToUid = null,
                    replyToUsername = null
                )
            } returns createdHi
            interactor.actionToResult(PulseScreenAction.SubmitCommentClick(short, "Hi")).test {
                assertEquals(PulseScreenResult.CommentSubmitting, awaitItem())
                assertEquals(PulseScreenResult.CommentSubmitted("s1", createdHi), awaitItem())
                awaitComplete()
            }
            // 4. Fallback profile when displayName is null -> "user"
            every { firebaseUser.displayName } returns null
            val fallbackProfile2 = UserProfile(uid = "uid-1", username = "user")
            val createdYo = ShortComment(commentId = "c3", shortId = "s1", text = "Yo")
            coEvery {
                videoRepository.addComment(
                    short = short,
                    authorProfile = fallbackProfile2,
                    text = "Yo",
                    parentCommentId = null,
                    replyToUid = null,
                    replyToUsername = null
                )
            } returns createdYo
            interactor.actionToResult(PulseScreenAction.SubmitCommentClick(short, "Yo")).test {
                assertEquals(PulseScreenResult.CommentSubmitting, awaitItem())
                assertEquals(PulseScreenResult.CommentSubmitted("s1", createdYo), awaitItem())
                awaitComplete()
            }
            // 5. Exception emits CommentSubmitError (explicit message and fallback message)
            coEvery {
                videoRepository.addComment(any(), any(), any(), any(), any(), any())
            } throws RuntimeException("Post failed")
            interactor.actionToResult(PulseScreenAction.SubmitCommentClick(short, "Fail1")).test {
                assertEquals(PulseScreenResult.CommentSubmitting, awaitItem())
                assertEquals(PulseScreenResult.CommentSubmitError("Post failed"), awaitItem())
                awaitComplete()
            }
            coEvery {
                videoRepository.addComment(any(), any(), any(), any(), any(), any())
            } throws RuntimeException()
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
    fun `ToggleCommentLikeClick emits optimistic CommentLikeUpdated and rolls back on failure`() =
        runTest {
            val comment = ShortComment(commentId = "c1", shortId = "s1", parentCommentId = "p1")
            coEvery {
                videoRepository.toggleCommentLike("uid-1", "s1", "c1", false)
            } returns true
            interactor.actionToResult(
                PulseScreenAction.ToggleCommentLikeClick(
                    shortId = "s1",
                    comment = comment,
                    currentlyLiked = false
                )
            ).test {
                assertEquals(
                    PulseScreenResult.CommentLikeUpdated(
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
                videoRepository.toggleCommentLike("uid-1", "s1", "c1", true)
            } throws RuntimeException("Error")
            interactor.actionToResult(
                PulseScreenAction.ToggleCommentLikeClick(
                    shortId = "s1",
                    comment = comment,
                    currentlyLiked = true
                )
            ).test {
                assertEquals(
                    PulseScreenResult.CommentLikeUpdated(
                        commentId = "c1",
                        parentCommentId = "p1",
                        isLiked = false,
                        deltaCount = -1L
                    ),
                    awaitItem()
                )
                assertEquals(
                    PulseScreenResult.CommentLikeUpdated(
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
    fun `ToggleRepliesExpandedClick and LoadMoreRepliesClick load replies and handle pagination`() =
        runTest {
            val reply1 = ShortComment(
                commentId = "r1",
                shortId = "s1",
                parentCommentId = "c1",
                createdAt = 100L
            )

            // 1. Collapse when currentlyExpanded = true
            interactor.actionToResult(
                PulseScreenAction.ToggleRepliesExpandedClick(
                    shortId = "s1",
                    parentCommentId = "c1",
                    currentlyExpanded = true
                )
            ).test {
                assertEquals(
                    PulseScreenResult.CommentRepliesVisibilityChanged(
                        parentCommentId = "c1",
                        isExpanded = false
                    ),
                    awaitItem()
                )
                awaitComplete()
            }

            // 2. Expand and load first page
            coEvery { videoRepository.getCommentReplies("s1", "c1") } returns listOf(reply1)
            coEvery {
                videoRepository.getLikedCommentIds("uid-1", "s1", listOf("r1"))
            } returns setOf("r1")
            interactor.actionToResult(
                PulseScreenAction.ToggleRepliesExpandedClick(
                    shortId = "s1",
                    parentCommentId = "c1",
                    currentlyExpanded = false
                )
            ).test {
                assertEquals(PulseScreenResult.CommentRepliesLoading("c1"), awaitItem())
                assertEquals(
                    PulseScreenResult.CommentRepliesLoaded(
                        parentCommentId = "c1",
                        replies = listOf(reply1),
                        likedCommentIds = setOf("r1"),
                        hasMore = false
                    ),
                    awaitItem()
                )
                awaitComplete()
            }

            // 3. LoadMoreRepliesClick fetches next page with cursor
            val reply2 = ShortComment(
                commentId = "r2",
                shortId = "s1",
                parentCommentId = "c1",
                createdAt = 200L
            )
            coEvery {
                videoRepository.getCommentReplies("s1", "c1", lastCreatedAt = 100L)
            } returns listOf(reply2)
            coEvery {
                videoRepository.getLikedCommentIds("uid-1", "s1", listOf("r2"))
            } returns emptySet()
            interactor.actionToResult(
                PulseScreenAction.LoadMoreRepliesClick(
                    shortId = "s1",
                    parentCommentId = "c1",
                    lastCreatedAt = 100L
                )
            ).test {
                assertEquals(PulseScreenResult.CommentRepliesLoadingMore("c1"), awaitItem())
                assertEquals(
                    PulseScreenResult.CommentRepliesPageLoaded(
                        parentCommentId = "c1",
                        newReplies = listOf(reply2),
                        likedCommentIds = emptySet(),
                        hasMore = false
                    ),
                    awaitItem()
                )
                awaitComplete()
            }

            // 4. Error while expanding collapses replies
            coEvery {
                videoRepository.getCommentReplies("s1", "c1")
            } throws RuntimeException("Failed")
            interactor.actionToResult(
                PulseScreenAction.ToggleRepliesExpandedClick(
                    shortId = "s1",
                    parentCommentId = "c1",
                    currentlyExpanded = false
                )
            ).test {
                assertEquals(PulseScreenResult.CommentRepliesLoading("c1"), awaitItem())
                assertEquals(
                    PulseScreenResult.CommentRepliesVisibilityChanged(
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
            val comment = ShortComment(commentId = "c1", shortId = "s1", authorUid = "uid-1")
            coEvery { videoRepository.deleteComment("uid-1", "s1", comment) } returns 2
            interactor.actionToResult(
                PulseScreenAction.ConfirmDeleteCommentClick("s1", comment)
            ).test {
                assertEquals(PulseScreenResult.CommentDeleting("c1"), awaitItem())
                assertEquals(
                    PulseScreenResult.CommentDeleted(
                        shortId = "s1",
                        comment = comment,
                        deletedCount = 2
                    ),
                    awaitItem()
                )
                awaitComplete()
            }

            coEvery {
                videoRepository.deleteComment("uid-1", "s1", comment)
            } throws RuntimeException("Delete failed")
            interactor.actionToResult(
                PulseScreenAction.ConfirmDeleteCommentClick("s1", comment)
            ).test {
                assertEquals(PulseScreenResult.CommentDeleting("c1"), awaitItem())
                assertEquals(
                    PulseScreenResult.CommentDeleteError(
                        commentId = "c1",
                        message = "Delete failed"
                    ),
                    awaitItem()
                )
                awaitComplete()
            }
        }

    @Test
    fun `RecordWatchProgress calls repository when above threshold and logged in`() =
        runTest {
            val short = ShortVideo(shortId = "s1", authorUid = "a1", durationMs = 10_000L)

            // Below threshold (< 500ms) -> no-op
            interactor.actionToResult(PulseScreenAction.RecordWatchProgress(short, 400L)).test {
                awaitComplete()
            }
            coVerify(exactly = 0) { videoRepository.recordWatchProgress(any(), any(), any()) }

            // Above threshold (>= 500ms) -> records progress
            interactor.actionToResult(PulseScreenAction.RecordWatchProgress(short, 9_000L)).test {
                awaitComplete()
            }
            coVerify(exactly = 1) { videoRepository.recordWatchProgress("uid-1", short, 9_000L) }

            // Logged out -> no-op
            every { authRepository.currentUser } returns null
            interactor.actionToResult(PulseScreenAction.RecordWatchProgress(short, 9_000L)).test {
                awaitComplete()
            }
            coVerify(exactly = 1) { videoRepository.recordWatchProgress(any(), any(), any()) }
        }

    @Test
    fun `PrecacheUpcomingShorts and FlushPendingUpdates delegate to videoRepository`() = runTest {
        val urls = listOf("https://example.com/1.mp4", "https://example.com/2.mp4")
        interactor.actionToResult(PulseScreenAction.PrecacheUpcomingShorts(urls)).test {
            awaitComplete()
        }
        verify(exactly = 1) { videoRepository.precacheUpcomingShorts(urls) }

        interactor.actionToResult(PulseScreenAction.FlushPendingUpdates).test {
            awaitComplete()
        }
        coVerify(exactly = 1) { videoRepository.flushPendingUpdates() }
    }

    @Test
    fun `LoadMoreFeed emits FeedLoadingMore and FeedMoreLoaded with liked and reposted IDs`() =
        runTest {
            val s3 = ShortVideo(shortId = "s3", authorUid = "a3")
            coEvery { videoRepository.loadMoreRecommendedShorts(uid = "uid-1") } returns listOf(s3)
            coEvery { videoRepository.getLikedShortIds("uid-1", listOf("s3")) } returns setOf("s3")
            coEvery {
                videoRepository.getRepostedShortIds(
                    "uid-1",
                    listOf("s3")
                )
            } returns emptySet()

            interactor.actionToResult(PulseScreenAction.LoadMoreFeed).test {
                assertEquals(PulseScreenResult.FeedLoadingMore, awaitItem())
                assertEquals(
                    PulseScreenResult.FeedMoreLoaded(
                        shorts = listOf(s3),
                        likedShortIds = setOf("s3"),
                        repostedShortIds = emptySet(),
                        hasMore = true
                    ),
                    awaitItem()
                )
                awaitComplete()
            }

            // Failure falls back to empty page with hasMore = false
            coEvery {
                videoRepository.loadMoreRecommendedShorts(uid = "uid-1")
            } throws RuntimeException("Network error")
            interactor.actionToResult(PulseScreenAction.LoadMoreFeed).test {
                assertEquals(PulseScreenResult.FeedLoadingMore, awaitItem())
                assertEquals(
                    PulseScreenResult.FeedMoreLoaded(
                        shorts = emptyList(),
                        likedShortIds = emptySet(),
                        repostedShortIds = emptySet(),
                        hasMore = false
                    ),
                    awaitItem()
                )
                awaitComplete()
            }
        }

    @Test
    fun `loadMoreComments emits CommentsLoadingMore and CommentsPageLoaded with accurate hasMore and likedIds`() =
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
            val lastPage1Comment = fullPage.last()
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
                videoRepository.loadMoreComments(
                    shortId = "s1",
                    sortOption = CommentSortOption.MOST_POPULAR,
                    lastComment = lastPage1Comment
                )
            } returns fullPage
            coEvery {
                videoRepository.getLikedCommentIds(
                    uid = "uid-1",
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
                    uid = "uid-1",
                    shortId = "s1",
                    commentIds = listOf("c_last")
                )
            } returns emptySet()
            // 1. Full page -> hasMore = true
            interactor.actionToResult(
                PulseScreenAction.LoadMoreComments(
                    shortId = "s1",
                    sortOption = CommentSortOption.MOST_POPULAR,
                    lastComment = lastPage1Comment
                )
            ).test {
                assertEquals(PulseScreenResult.CommentsLoadingMore, awaitItem())
                assertEquals(
                    PulseScreenResult.CommentsPageLoaded(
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
                PulseScreenAction.LoadMoreComments(
                    shortId = "s1",
                    sortOption = CommentSortOption.NEWEST,
                    lastComment = partialPage.first()
                )
            ).test {
                assertEquals(PulseScreenResult.CommentsLoadingMore, awaitItem())
                assertEquals(
                    PulseScreenResult.CommentsPageLoaded(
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
                followingUidsFlow.value = emptySet()
                assertEquals(
                    PulseScreenResult.FollowingSetSynced(emptySet()),
                    awaitItem()
                )
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `TogglePinCommentClick emits optimistic update, delegates to repository, rolls back on error, and guards non-creators or replies`() =
        runTest {
            val creatorShort = ShortVideo(shortId = "s1", authorUid = "uid-1")
            val otherCreatorShort = ShortVideo(shortId = "s2", authorUid = "other-creator")
            val topComment = ShortComment(
                commentId = "c1",
                shortId = "s1",
                authorUid = "viewer-1",
                text = "Awesome!",
                isPinned = false
            )
            val replyComment = topComment.copy(parentCommentId = "root-1")
            // 1. Creator pins top-level comment -> optimistic update + repository call
            coEvery {
                videoRepository.togglePinComment("uid-1", creatorShort, topComment, true)
            } returns true
            interactor.actionToResult(
                PulseScreenAction.TogglePinCommentClick(
                    shortVideo = creatorShort,
                    comment = topComment,
                    shouldPin = true
                )
            ).test {
                assertEquals(
                    PulseScreenResult.CommentPinUpdated(
                        shortId = "s1",
                        commentId = "c1",
                        isPinned = true
                    ),
                    awaitItem()
                )
                awaitComplete()
            }
            coVerify(exactly = 1) {
                videoRepository.togglePinComment("uid-1", creatorShort, topComment, true)
            }
            // 2. Repository failure rolls back optimistic state and emits CommentPinError
            coEvery {
                videoRepository.togglePinComment("uid-1", creatorShort, topComment, true)
            } throws RuntimeException("Pin failed")
            interactor.actionToResult(
                PulseScreenAction.TogglePinCommentClick(
                    shortVideo = creatorShort,
                    comment = topComment,
                    shouldPin = true
                )
            ).test {
                assertEquals(
                    PulseScreenResult.CommentPinUpdated(
                        shortId = "s1",
                        commentId = "c1",
                        isPinned = true
                    ),
                    awaitItem()
                )
                assertEquals(
                    PulseScreenResult.CommentPinUpdated(
                        shortId = "s1",
                        commentId = "c1",
                        isPinned = false
                    ),
                    awaitItem()
                )
                assertEquals(
                    PulseScreenResult.CommentPinError("Pin failed"),
                    awaitItem()
                )
                awaitComplete()
            }
            // 3. Non-creator -> emits nothing
            interactor.actionToResult(
                PulseScreenAction.TogglePinCommentClick(
                    shortVideo = otherCreatorShort,
                    comment = topComment,
                    shouldPin = true
                )
            ).test {
                awaitComplete()
            }
            // 4. Reply comment -> emits nothing
            interactor.actionToResult(
                PulseScreenAction.TogglePinCommentClick(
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
                PulseScreenAction.TogglePinCommentClick(
                    shortVideo = creatorShort,
                    comment = topComment,
                    shouldPin = true
                )
            ).test {
                awaitComplete()
            }
        }
}