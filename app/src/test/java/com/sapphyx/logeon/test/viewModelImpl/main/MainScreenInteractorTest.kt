package com.sapphyx.logeon.test.viewModelImpl.main

import app.cash.turbine.test
import com.google.firebase.auth.FirebaseUser
import com.sapphyx.logeon.data.model.UserProfile
import com.sapphyx.logeon.data.repository.AuthStatus
import com.sapphyx.logeon.data.repository.AuthenticationRepository
import com.sapphyx.logeon.data.repository.UserProfileState
import com.sapphyx.logeon.data.repository.UserRepository
import com.sapphyx.logeon.navigation.LogeOnDestinations
import com.sapphyx.logeon.navigation.NavigationCommands
import com.sapphyx.logeon.navigation.NavigationManager
import com.sapphyx.logeon.navigation.ParameterizedDestination
import com.sapphyx.logeon.viewModelImpl.main.MainScreenInteractor
import com.sapphyx.logeon.viewModelImpl.main.MainScreenAction
import com.sapphyx.logeon.viewModelImpl.main.MainScreenResult
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class MainScreenInteractorTest {

    private val authRepository: AuthenticationRepository = mockk(relaxed = true)
    private val userRepository: UserRepository = mockk()
    private val navigationManager: NavigationManager = mockk {
        every { navigateCommands } returns MutableSharedFlow()
    }

    private val interactor = MainScreenInteractor(authRepository, userRepository, navigationManager)

    @Before
    fun setUp() {
        every { authRepository.isAccountDeletionInProgress } returns MutableStateFlow(false)
        every { userRepository.isOnboardingCompletedLocally(any()) } returns false
    }

    @Test
    fun `initResults emits NotLoggedIn when AuthStatus is LoggedOut`() = runTest {
        every { authRepository.observeAuthState() } returns flowOf(AuthStatus.LoggedOut)

        interactor.initResults().test {
            assertEquals(MainScreenResult.NotLoggedIn, awaitItem())
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `initResults emits UnverifiedEmail when AuthStatus is UnverifiedEmail`() = runTest {
        every { authRepository.observeAuthState() } returns flowOf(AuthStatus.UnverifiedEmail)

        interactor.initResults().test {
            assertEquals(MainScreenResult.UnverifiedEmail, awaitItem())
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `initResults emits NotLoggedIn when Verified but currentUser is null`() = runTest {
        every { authRepository.observeAuthState() } returns flowOf(AuthStatus.Verified)
        every { authRepository.currentUser } returns null

        interactor.initResults().test {
            assertEquals(MainScreenResult.NotLoggedIn, awaitItem())
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `initResults maps UserProfileState emissions when Verified`() = runTest {
        val mockUser: FirebaseUser = mockk {
            every { uid } returns "uid-123"
        }
        every { authRepository.observeAuthState() } returns flowOf(AuthStatus.Verified)
        every { authRepository.currentUser } returns mockUser
        every { userRepository.observeUserProfile("uid-123") } returns flowOf(
            UserProfileState.Loading,
            UserProfileState.NotFound,
            UserProfileState.Error("Firestore unavailable"),
            UserProfileState.Success(UserProfile(uid = "uid-123", onboardingCompleted = true))
        )

        interactor.initResults().test {
            assertEquals(MainScreenResult.Loading, awaitItem())
            assertEquals(MainScreenResult.OnboardingRequired, awaitItem())
            assertEquals(MainScreenResult.ProfileError("Firestore unavailable"), awaitItem())
            assertEquals(MainScreenResult.LoggedIn, awaitItem())
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `initResults maps NavigationCommands into MainScreenResults`() = runTest {
        val navFlow = MutableSharedFlow<NavigationCommands>(extraBufferCapacity = 2)
        every { authRepository.observeAuthState() } returns emptyFlow()
        every { navigationManager.navigateCommands } returns navFlow

        interactor.initResults().test {
            navFlow.tryEmit(NavigationCommands.NavigateCommand(LogeOnDestinations.SignUp))
            assertEquals(
                MainScreenResult.NavigateWithDestination(LogeOnDestinations.SignUp),
                awaitItem()
            )

            navFlow.tryEmit(NavigationCommands.PopBackCommand)
            assertEquals(MainScreenResult.PopBack, awaitItem())
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `RetryProfileLoad emits Loading and re-triggers observeSessionStatus`() = runTest {
        val mockUser: FirebaseUser = mockk {
            every { uid } returns "uid-123"
        }
        every { authRepository.observeAuthState() } returns flowOf(AuthStatus.Verified)
        every { authRepository.currentUser } returns mockUser
        every { userRepository.observeUserProfile("uid-123") } returnsMany listOf(
            flowOf(UserProfileState.Error("Temporary error")),
            flowOf(
                UserProfileState.Success(
                    UserProfile(
                        uid = "uid-123",
                        onboardingCompleted = true
                    )
                )
            )
        )

        interactor.initResults().test {
            assertEquals(MainScreenResult.ProfileError("Temporary error"), awaitItem())

            interactor.actionToResult(MainScreenAction.RetryProfileLoad).test {
                assertEquals(MainScreenResult.Loading, awaitItem())
                awaitComplete()
            }

            assertEquals(MainScreenResult.LoggedIn, awaitItem())
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `SignOutClick calls authRepository signOut and emits NotLoggedIn`() = runTest {
        interactor.actionToResult(MainScreenAction.SignOutClick).test {
            assertEquals(MainScreenResult.NotLoggedIn, awaitItem())
            awaitComplete()
        }

        verify(exactly = 1) { authRepository.signOut() }
    }

    @Test
    fun `BottomBarClick emits NavigateWithNavBar`() = runTest {
        interactor.actionToResult(MainScreenAction.BottomBarClick(LogeOnDestinations.Home.route))
            .test {
                assertEquals(
                    MainScreenResult.NavigateWithNavBar(LogeOnDestinations.Home.route),
                    awaitItem()
                )
                awaitComplete()
            }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `initResults emits NavigateWithRoute when navigationManager emits NavigateRouteCommand`() =
        runTest(UnconfinedTestDispatcher()) {
            val navigationManager = NavigationManager()
            val interactor = MainScreenInteractor(
                authRepository = authRepository,
                userRepository = userRepository,
                navigationManager = navigationManager
            )

            val results = mutableListOf<MainScreenResult>()
            val job = launch { interactor.initResults().collect { results.add(it) } }

            navigationManager.navigate(ParameterizedDestination.UserProfile("user-99"))
            job.cancel()

            assertTrue(results.contains(MainScreenResult.NavigateWithRoute("user-profile/user-99")))
        }

    @Test
    fun `initResults emits Loading instead of OnboardingRequired when profile is NotFound during account deletion`() =
        runTest {
            val deletionFlow = MutableStateFlow(true)
            val mockUser: FirebaseUser = mockk()

            every { authRepository.isAccountDeletionInProgress } returns deletionFlow
            every { authRepository.observeAuthState() } returns flowOf(AuthStatus.Verified)
            every { authRepository.currentUser } returns mockUser
            every { mockUser.uid } returns "uid-123"
            every { userRepository.observeUserProfile("uid-123") } returns flowOf(
                UserProfileState.NotFound
            )
            every { navigationManager.navigateCommands } returns MutableSharedFlow(
                extraBufferCapacity = 2
            )

            interactor.initResults().test {
                assertEquals(MainScreenResult.Loading, awaitItem())
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `isUserLoggedOut returns true when currentUser is null`() {
        every { authRepository.currentUser } returns null

        assertTrue(interactor.isUserNotLoggedIn())
    }

    @Test
    fun `isUserLoggedOut returns false when currentUser is non-null`() {
        every { authRepository.currentUser } returns mockk()

        assertFalse(interactor.isUserNotLoggedIn())
    }

    @Test
    fun `isUserOnboardedLocally returns true when currentUser exists and onboarding is cached locally`() {
        val mockUser: FirebaseUser = mockk {
            every { uid } returns "uid-123"
        }
        every { authRepository.currentUser } returns mockUser
        every { userRepository.isOnboardingCompletedLocally("uid-123") } returns true

        assertTrue(interactor.isUserOnboardedLocally())
    }

    @Test
    fun `isUserOnboardedLocally returns false when currentUser is null or onboarding is not cached`() {
        every { authRepository.currentUser } returns null
        assertFalse(interactor.isUserOnboardedLocally())

        val mockUser: FirebaseUser = mockk {
            every { uid } returns "uid-123"
        }
        every { authRepository.currentUser } returns mockUser
        every { userRepository.isOnboardingCompletedLocally("uid-123") } returns false
        assertFalse(interactor.isUserOnboardedLocally())
    }

    @Test
    fun `initResults emits LoggedIn immediately via onStart when onboarding is completed locally`() =
        runTest {
            val mockUser: FirebaseUser = mockk {
                every { uid } returns "uid-123"
            }
            every { authRepository.observeAuthState() } returns flowOf(AuthStatus.Verified)
            every { authRepository.currentUser } returns mockUser
            every { userRepository.isOnboardingCompletedLocally("uid-123") } returns true
            every { userRepository.observeUserProfile("uid-123") } returns emptyFlow()

            interactor.initResults().test {
                assertEquals(MainScreenResult.LoggedIn, awaitItem())
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `initResults maps NavigateTabCommand to NavigateWithNavBar`() = runTest {
        val commandsFlow = MutableSharedFlow<NavigationCommands>(extraBufferCapacity = 2)
        every { authRepository.observeAuthState() } returns flowOf(AuthStatus.LoggedOut)
        every { navigationManager.navigateCommands } returns commandsFlow

        interactor.initResults().test {
            assertEquals(MainScreenResult.NotLoggedIn, awaitItem())

            commandsFlow.emit(NavigationCommands.NavigateTabCommand(LogeOnDestinations.Profile))
            assertEquals(
                MainScreenResult.NavigateWithNavBar(LogeOnDestinations.Profile.route),
                awaitItem()
            )

            cancelAndIgnoreRemainingEvents()
        }
    }
}