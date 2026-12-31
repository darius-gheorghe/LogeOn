package com.sapphyx.logeon.test.viewModelImpl.userSearch

import app.cash.turbine.test
import com.google.firebase.auth.FirebaseUser
import com.sapphyx.logeon.data.model.UserProfile
import com.sapphyx.logeon.data.repository.AuthenticationRepository
import com.sapphyx.logeon.data.repository.UserRepository
import com.sapphyx.logeon.viewModelImpl.userSearch.UserSearchScreenAction
import com.sapphyx.logeon.viewModelImpl.userSearch.UserSearchScreenInteractor
import com.sapphyx.logeon.viewModelImpl.userSearch.UserSearchScreenResult
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import kotlin.time.Duration.Companion.milliseconds

@OptIn(ExperimentalCoroutinesApi::class)
class UserSearchScreenInteractorTest {

    private lateinit var authRepository: AuthenticationRepository
    private lateinit var userRepository: UserRepository
    private lateinit var firebaseUser: FirebaseUser
    private lateinit var interactor: UserSearchScreenInteractor

    @Before
    fun setUp() {
        authRepository = mockk(relaxed = true)
        userRepository = mockk(relaxed = true)
        firebaseUser = mockk(relaxed = true)

        every { authRepository.currentUser } returns firebaseUser
        every { firebaseUser.uid } returns "uid-1"

        interactor = UserSearchScreenInteractor(
            authRepository = authRepository,
            userRepository = userRepository
        )
    }

    @Test
    fun `initResults debounces query, strips @ prefix, loads results, handles errors, and clears`() =
        runTest {
            val alex = UserProfile(uid = "u2", username = "alex")
            coEvery { userRepository.searchUsers(query = "alex") } returns listOf(alex)

            interactor.initResults().test {
                // Initial blank query emits SearchCleared after debounce
                advanceTimeBy(301L.milliseconds)
                assertEquals(UserSearchScreenResult.SearchCleared, awaitItem())

                // 1. QueryChanged updates query immediately and triggers debounced search
                interactor.actionToResult(UserSearchScreenAction.QueryChanged("  @alex  ")).test {
                    assertEquals(UserSearchScreenResult.QueryUpdated("  @alex  "), awaitItem())
                    awaitComplete()
                }
                advanceTimeBy(301L.milliseconds)
                assertEquals(UserSearchScreenResult.Searching, awaitItem())
                assertEquals(UserSearchScreenResult.SearchLoaded(listOf(alex)), awaitItem())
                verify(exactly = 1) { userRepository.seedProfile(alex) }

                // 2. ClearQueryClick resets query immediately and emits SearchCleared
                interactor.actionToResult(UserSearchScreenAction.ClearQueryClick).test {
                    assertEquals(UserSearchScreenResult.QueryUpdated(""), awaitItem())
                    assertEquals(UserSearchScreenResult.SearchCleared, awaitItem())
                    awaitComplete()
                }
                advanceTimeBy(301L.milliseconds)
                assertEquals(UserSearchScreenResult.SearchCleared, awaitItem())

                // 3. Error with custom message
                coEvery { userRepository.searchUsers(query = "fail1") } throws
                        RuntimeException("Firestore offline")
                interactor.actionToResult(UserSearchScreenAction.QueryChanged("fail1")).test {
                    assertEquals(UserSearchScreenResult.QueryUpdated("fail1"), awaitItem())
                    awaitComplete()
                }
                advanceTimeBy(301L.milliseconds)
                assertEquals(UserSearchScreenResult.Searching, awaitItem())
                assertEquals(
                    UserSearchScreenResult.SearchError("Firestore offline"),
                    awaitItem()
                )

                // 4. Error with null message falls back to default error message
                coEvery { userRepository.searchUsers(query = "fail2") } throws RuntimeException()
                interactor.actionToResult(UserSearchScreenAction.QueryChanged("fail2")).test {
                    assertEquals(UserSearchScreenResult.QueryUpdated("fail2"), awaitItem())
                    awaitComplete()
                }
                advanceTimeBy(301L.milliseconds)
                assertEquals(UserSearchScreenResult.Searching, awaitItem())
                assertEquals(
                    UserSearchScreenResult.SearchError("Unable to search users."),
                    awaitItem()
                )

                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `RetrySearchClick emits SearchCleared when query is empty and re-executes search when query is present`() =
        runTest {
            val alex = UserProfile(uid = "u2", username = "alex")
            coEvery { userRepository.searchUsers(query = "alex") } returnsMany listOf(
                emptyList(),
                listOf(alex)
            )

            // Blank query -> emits SearchCleared immediately
            interactor.actionToResult(UserSearchScreenAction.RetrySearchClick).test {
                assertEquals(UserSearchScreenResult.SearchCleared, awaitItem())
                awaitComplete()
            }

            interactor.initResults().test {
                advanceTimeBy(301L.milliseconds)
                assertEquals(UserSearchScreenResult.SearchCleared, awaitItem())

                interactor.actionToResult(UserSearchScreenAction.QueryChanged("@alex")).test {
                    assertEquals(UserSearchScreenResult.QueryUpdated("@alex"), awaitItem())
                    awaitComplete()
                }
                advanceTimeBy(301L.milliseconds)
                assertEquals(UserSearchScreenResult.Searching, awaitItem())
                assertEquals(UserSearchScreenResult.SearchLoaded(emptyList()), awaitItem())

                // Non-empty query -> emits Searching and re-runs search via retryTrigger
                interactor.actionToResult(UserSearchScreenAction.RetrySearchClick).test {
                    assertEquals(UserSearchScreenResult.Searching, awaitItem())
                    awaitComplete()
                }
                assertEquals(UserSearchScreenResult.Searching, awaitItem())
                assertEquals(UserSearchScreenResult.SearchLoaded(listOf(alex)), awaitItem())

                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `UserClick and BackClick map to expected navigation results`() = runTest {
        interactor.actionToResult(UserSearchScreenAction.UserClick("uid-1")).test {
            assertEquals(
                UserSearchScreenResult.NavigateToUser(targetUid = "uid-1", isCurrentUser = true),
                awaitItem()
            )
            awaitComplete()
        }

        interactor.actionToResult(UserSearchScreenAction.UserClick("uid-2")).test {
            assertEquals(
                UserSearchScreenResult.NavigateToUser(targetUid = "uid-2", isCurrentUser = false),
                awaitItem()
            )
            awaitComplete()
        }

        every { authRepository.currentUser } returns null
        interactor.actionToResult(UserSearchScreenAction.UserClick("uid-2")).test {
            assertEquals(
                UserSearchScreenResult.NavigateToUser(targetUid = "uid-2", isCurrentUser = false),
                awaitItem()
            )
            awaitComplete()
        }

        interactor.actionToResult(UserSearchScreenAction.BackClick).test {
            assertEquals(UserSearchScreenResult.NavigateBack, awaitItem())
            awaitComplete()
        }
    }
}