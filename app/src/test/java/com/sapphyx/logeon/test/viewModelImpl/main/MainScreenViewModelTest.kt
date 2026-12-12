package com.sapphyx.logeon.test.viewModelImpl.main

import app.cash.turbine.test
import com.sapphyx.logeon.navigation.LogeOnDestinations
import com.sapphyx.logeon.util.MainDispatcherRule
import com.sapphyx.logeon.viewModelImpl.main.MainScreenInteractor
import com.sapphyx.logeon.viewModelImpl.main.MainScreenAction
import com.sapphyx.logeon.viewModelImpl.main.MainScreenEffect
import com.sapphyx.logeon.viewModelImpl.main.MainScreenResult
import com.sapphyx.logeon.viewModelImpl.main.MainScreenState
import com.sapphyx.logeon.viewModelImpl.main.MainScreenViewModel
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class MainScreenViewModelTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    @Test
    fun `initial auth state from Loading updates uiState without emitting AuthNavigation`() =
        runTest {
            val resultsFlow = MutableSharedFlow<MainScreenResult>(extraBufferCapacity = 4)
            val interactor: MainScreenInteractor = mockk {
                every { initResults() } returns resultsFlow
                every { isUserNotLoggedIn() } returns false
                every { isUserOnboardedLocally() } returns false
            }

            val viewModel = MainScreenViewModel(interactor)
            assertEquals(MainScreenState.Loading, viewModel.uiState.value)

            viewModel.uiEffect.test {
                resultsFlow.tryEmit(MainScreenResult.OnboardingRequired)
                assertEquals(MainScreenState.OnboardingRequired, viewModel.uiState.value)
                expectNoEvents()

                // Duplicate state emits no effect
                resultsFlow.tryEmit(MainScreenResult.OnboardingRequired)
                assertEquals(MainScreenState.OnboardingRequired, viewModel.uiState.value)
                expectNoEvents()
            }
        }

    @Test
    fun `transitions between auth and onboarding states emit AuthNavigation effects`() = runTest {
        val resultsFlow = MutableSharedFlow<MainScreenResult>(extraBufferCapacity = 8)
        val interactor: MainScreenInteractor = mockk {
            every { initResults() } returns resultsFlow
            every { isUserNotLoggedIn() } returns false
            every { isUserOnboardedLocally() } returns false
        }

        val viewModel = MainScreenViewModel(interactor)

        viewModel.uiEffect.test {
            // Initial transition from Loading -> NotLoggedIn (no effect)
            resultsFlow.tryEmit(MainScreenResult.NotLoggedIn)
            assertEquals(MainScreenState.NotLoggedIn, viewModel.uiState.value)
            expectNoEvents()

            // NotLoggedIn -> UnverifiedEmail
            resultsFlow.tryEmit(MainScreenResult.UnverifiedEmail)
            assertEquals(MainScreenState.UnverifiedEmail, viewModel.uiState.value)
            assertEquals(
                MainScreenEffect.AuthNavigation(LogeOnDestinations.VerifyEmail.route),
                awaitItem()
            )

            // UnverifiedEmail -> OnboardingRequired
            resultsFlow.tryEmit(MainScreenResult.OnboardingRequired)
            assertEquals(MainScreenState.OnboardingRequired, viewModel.uiState.value)
            assertEquals(
                MainScreenEffect.AuthNavigation(LogeOnDestinations.Onboarding.route),
                awaitItem()
            )

            // OnboardingRequired -> LoggedIn
            resultsFlow.tryEmit(MainScreenResult.LoggedIn)
            assertEquals(MainScreenState.LoggedIn, viewModel.uiState.value)
            assertEquals(
                MainScreenEffect.AuthNavigation(LogeOnDestinations.Home.route),
                awaitItem()
            )

            // LoggedIn -> NotLoggedIn (Sign Out)
            resultsFlow.tryEmit(MainScreenResult.NotLoggedIn)
            assertEquals(MainScreenState.NotLoggedIn, viewModel.uiState.value)
            assertEquals(
                MainScreenEffect.AuthNavigation(LogeOnDestinations.Login.route),
                awaitItem()
            )
        }
    }

    @Test
    fun `ProfileError transitions to Error state and recovery emits no AuthNavigation`() =
        runTest {
            val resultsFlow = MutableSharedFlow<MainScreenResult>(extraBufferCapacity = 4)
            val interactor: MainScreenInteractor = mockk {
                every { initResults() } returns resultsFlow
                every { isUserNotLoggedIn() } returns false
                every { isUserOnboardedLocally() } returns false
            }

            val viewModel = MainScreenViewModel(interactor)

            viewModel.uiEffect.test {
                resultsFlow.tryEmit(MainScreenResult.ProfileError("Network timeout"))
                assertEquals(MainScreenState.Error("Network timeout"), viewModel.uiState.value)
                expectNoEvents()

                resultsFlow.tryEmit(MainScreenResult.Loading)
                assertEquals(MainScreenState.Loading, viewModel.uiState.value)
                expectNoEvents()

                resultsFlow.tryEmit(MainScreenResult.LoggedIn)
                assertEquals(MainScreenState.LoggedIn, viewModel.uiState.value)
                expectNoEvents()
            }
        }

    @Test
    fun `navigation results and BottomBarClick emit expected navigation effects`() = runTest {
        val resultsFlow = MutableSharedFlow<MainScreenResult>(extraBufferCapacity = 4)
        val interactor: MainScreenInteractor = mockk {
            every { initResults() } returns resultsFlow
            every { isUserNotLoggedIn() } returns false
            every { isUserOnboardedLocally() } returns false
            every {
                actionToResult(MainScreenAction.BottomBarClick(LogeOnDestinations.Profile.route))
            } returns flowOf(MainScreenResult.NavigateWithNavBar(LogeOnDestinations.Profile.route))
        }

        val viewModel = MainScreenViewModel(interactor)

        viewModel.uiEffect.test {
            resultsFlow.tryEmit(MainScreenResult.NavigateWithDestination(LogeOnDestinations.SignUp))
            assertEquals(
                MainScreenEffect.NavigateWithDestination(LogeOnDestinations.SignUp.route),
                awaitItem()
            )

            viewModel.processUiAction(
                MainScreenAction.BottomBarClick(LogeOnDestinations.Profile.route)
            )
            assertEquals(
                MainScreenEffect.NavigateWithNavBar(LogeOnDestinations.Profile.route),
                awaitItem()
            )

            resultsFlow.tryEmit(MainScreenResult.PopBack)
            assertEquals(MainScreenEffect.PopBack, awaitItem())
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `handleResult with NavigateWithRoute emits NavigateWithDestination effect and keeps state`() =
        runTest(UnconfinedTestDispatcher()) {
            val resultsFlow = MutableSharedFlow<MainScreenResult>(extraBufferCapacity = 4)
            val interactor: MainScreenInteractor = mockk {
                every { initResults() } returns resultsFlow
                every { isUserNotLoggedIn() } returns false
                every { isUserOnboardedLocally() } returns false
            }
            val viewModel = MainScreenViewModel(interactor)
            val effects = mutableListOf<MainScreenEffect>()
            val job = launch { viewModel.uiEffect.collect { effects.add(it) } }

            val nextState = viewModel.handleResult(
                previousState = MainScreenState.LoggedIn,
                result = MainScreenResult.NavigateWithRoute("user-profile/user-99")
            )
            job.cancel()

            assertEquals(MainScreenState.LoggedIn, nextState)
            assertEquals(
                listOf(MainScreenEffect.NavigateWithDestination("user-profile/user-99")),
                effects
            )
        }

    @Test
    fun `Loading result keeps previousState when user is already on an active screen`() = runTest {
        val interactor: MainScreenInteractor = mockk {
            every { isUserNotLoggedIn() } returns true
        }
        val resultsFlow = MutableSharedFlow<MainScreenResult>()
        every { interactor.initResults() } returns resultsFlow

        val viewModel = MainScreenViewModel(interactor)

        viewModel.uiState.test {
            assertEquals(MainScreenState.NotLoggedIn, awaitItem())

            resultsFlow.emit(MainScreenResult.Loading)
            expectNoEvents()

            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `Loading result transitions to Loading when previousState is Error`() = runTest {
        val interactor: MainScreenInteractor = mockk {
            every { isUserNotLoggedIn() } returns false
            every { isUserOnboardedLocally() } returns false
        }
        val resultsFlow = MutableSharedFlow<MainScreenResult>()
        every { interactor.initResults() } returns resultsFlow

        val viewModel = MainScreenViewModel(interactor)

        viewModel.uiState.test {
            assertEquals(MainScreenState.Loading, awaitItem())

            resultsFlow.emit(MainScreenResult.ProfileError("Network error"))
            assertEquals(MainScreenState.Error("Network error"), awaitItem())

            resultsFlow.emit(MainScreenResult.Loading)
            assertEquals(MainScreenState.Loading, awaitItem())

            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `initialUiState is LoggedIn when user is signed in and onboarded locally`() = runTest {
        val interactor: MainScreenInteractor = mockk(relaxed = true)
        every { interactor.isUserNotLoggedIn() } returns false
        every { interactor.isUserOnboardedLocally() } returns true
        every { interactor.initResults() } returns emptyFlow()

        val viewModel = MainScreenViewModel(interactor)

        assertEquals(MainScreenState.LoggedIn, viewModel.uiState.value)
    }
}