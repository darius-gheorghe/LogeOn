package com.sapphyx.logeon.test.viewModelImpl.profile

import android.net.Uri
import app.cash.turbine.test
import com.sapphyx.logeon.data.model.UserProfile
import com.sapphyx.logeon.data.repository.util.user.UsernameValidationResult
import com.sapphyx.logeon.navigation.LogeOnDestinations
import com.sapphyx.logeon.navigation.NavigationManager
import com.sapphyx.logeon.viewModelImpl.profile.ProfileScreenAction
import com.sapphyx.logeon.viewModelImpl.profile.ProfileScreenEffect
import com.sapphyx.logeon.viewModelImpl.profile.ProfileScreenInteractor
import com.sapphyx.logeon.viewModelImpl.profile.ProfileScreenResult
import com.sapphyx.logeon.viewModelImpl.profile.ProfileScreenViewModel
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.time.Duration.Companion.milliseconds

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class ProfileScreenViewModelTest {

    private val testDispatcher = StandardTestDispatcher()
    private lateinit var navigationManager: NavigationManager
    private lateinit var interactor: ProfileScreenInteractor
    private lateinit var initFlow: MutableSharedFlow<ProfileScreenResult>

    private val sampleProfile = UserProfile(
        uid = "uid-1",
        username = "alex",
        displayName = "Alex",
        bio = "Explorer",
        country = "Romania",
        dateOfBirthMillis = 961027200000L
    )

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        initFlow = MutableSharedFlow(replay = 1)
        navigationManager = mockk(relaxed = true)
        interactor = mockk {
            every { initResults() } returns initFlow
        }
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `initResults loads profile and age into state`() = runTest {
        val viewModel = ProfileScreenViewModel(navigationManager, interactor)
        initFlow.emit(ProfileScreenResult.ProfileLoaded(profile = sampleProfile, age = 26))
        testDispatcher.scheduler.advanceUntilIdle()

        val state = viewModel.uiState.value
        assertFalse(state.isLoading)
        assertEquals(sampleProfile, state.profile)
        assertEquals(26, state.age)
        assertNull(state.loadError)
    }

    @Test
    fun `EditClick populates edit fields from loaded profile and CancelEditClick exits edit mode`() =
        runTest {
            val viewModel = ProfileScreenViewModel(navigationManager, interactor)
            initFlow.emit(ProfileScreenResult.ProfileLoaded(profile = sampleProfile, age = 26))
            every { interactor.actionToResult(ProfileScreenAction.EditClick) } returns
                    flowOf(ProfileScreenResult.EditModeStarted)
            every { interactor.actionToResult(ProfileScreenAction.CancelEditClick) } returns
                    flowOf(ProfileScreenResult.EditModeCancelled)

            testDispatcher.scheduler.advanceUntilIdle()

            viewModel.processUiAction(ProfileScreenAction.EditClick)
            testDispatcher.scheduler.advanceUntilIdle()

            val editingState = viewModel.uiState.value
            assertTrue(editingState.isEditing)
            assertEquals("alex", editingState.editUsername)
            assertEquals("Alex", editingState.editDisplayName)
            assertEquals("Explorer", editingState.editBio)
            assertEquals("Romania", editingState.editCountry)
            assertNull(editingState.selectedPhotoUri)
            assertFalse(editingState.isPhotoRemoved)

            viewModel.processUiAction(ProfileScreenAction.CancelEditClick)
            testDispatcher.scheduler.advanceUntilIdle()

            val cancelledState = viewModel.uiState.value
            assertFalse(cancelledState.isEditing)
            assertNull(cancelledState.selectedPhotoUri)
            assertFalse(cancelledState.isPhotoRemoved)
        }

    @Test
    fun `stale EditUsernameChecked result is ignored when editUsername has moved on`() = runTest {
        val viewModel = ProfileScreenViewModel(navigationManager, interactor)
        testDispatcher.scheduler.advanceUntilIdle()

        val actionA = ProfileScreenAction.UsernameChanged("alex_a", "alex")
        val actionB = ProfileScreenAction.UsernameChanged("alex_ab", "alex")

        every { interactor.actionToResult(actionA) } returns flow {
            emit(ProfileScreenResult.EditUsernameUpdated("alex_a"))
            delay(100.milliseconds)
            emit(
                ProfileScreenResult.EditUsernameChecked(
                    checkedUsername = "alex_a",
                    validationResult = UsernameValidationResult.CORRECT,
                    isUnchanged = false
                )
            )
        }
        every { interactor.actionToResult(actionB) } returns flowOf(
            ProfileScreenResult.EditUsernameUpdated("alex_ab")
        )

        viewModel.processUiAction(actionA)
        viewModel.processUiAction(actionB)
        testDispatcher.scheduler.advanceUntilIdle()

        val state = viewModel.uiState.value
        assertEquals("alex_ab", state.editUsername)
        assertFalse(state.isUsernameAvailable)
    }

    @Test
    fun `SaveProfileClick success closes edit mode and emits ShowProfileUpdatedMessage effect`() =
        runTest {
            val viewModel = ProfileScreenViewModel(navigationManager, interactor)
            initFlow.emit(ProfileScreenResult.ProfileLoaded(profile = sampleProfile, age = 26))
            val saveAction = ProfileScreenAction.SaveProfileClick(
                oldUsername = "alex",
                newUsername = "alex_new",
                displayName = "Alex",
                bio = "New bio",
                country = "Romania"
            )

            every { interactor.actionToResult(ProfileScreenAction.EditClick) } returns
                    flowOf(ProfileScreenResult.EditModeStarted)
            every { interactor.actionToResult(saveAction) } returns flowOf(
                ProfileScreenResult.Saving,
                ProfileScreenResult.SaveSuccess
            )

            testDispatcher.scheduler.advanceUntilIdle()
            viewModel.processUiAction(ProfileScreenAction.EditClick)
            testDispatcher.scheduler.advanceUntilIdle()

            viewModel.uiEffect.test {
                viewModel.processUiAction(saveAction)
                testDispatcher.scheduler.advanceUntilIdle()

                assertEquals(ProfileScreenEffect.ShowProfileUpdatedMessage, awaitItem())
            }

            val finalState = viewModel.uiState.value
            assertFalse(finalState.isSaving)
            assertFalse(finalState.isEditing)
            assertNull(finalState.selectedPhotoUri)
            assertFalse(finalState.isPhotoRemoved)
            assertNull(finalState.saveError)
        }

    @Test
    fun `matching EditUsernameChecked with CORRECT and isUnchanged false marks username available`() =
        runTest {
            val viewModel = ProfileScreenViewModel(navigationManager, interactor)
            testDispatcher.scheduler.advanceUntilIdle()

            val action = ProfileScreenAction.UsernameChanged("alex_new", "alex")
            every { interactor.actionToResult(action) } returns flowOf(
                ProfileScreenResult.EditUsernameUpdated("alex_new"),
                ProfileScreenResult.EditUsernameChecked(
                    checkedUsername = "alex_new",
                    validationResult = UsernameValidationResult.CORRECT,
                    isUnchanged = false
                )
            )

            viewModel.processUiAction(action)
            testDispatcher.scheduler.advanceUntilIdle()

            val state = viewModel.uiState.value
            assertEquals("alex_new", state.editUsername)
            assertNull(state.usernameError)
            assertTrue(state.isUsernameAvailable)
        }

    @Test
    fun `matching EditUsernameChecked with isUnchanged true clears error and sets isUsernameAvailable false`() =
        runTest {
            val viewModel = ProfileScreenViewModel(navigationManager, interactor)
            testDispatcher.scheduler.advanceUntilIdle()

            val action = ProfileScreenAction.UsernameChanged("alex", "alex")
            every { interactor.actionToResult(action) } returns flowOf(
                ProfileScreenResult.EditUsernameUpdated("alex"),
                ProfileScreenResult.EditUsernameChecked(
                    checkedUsername = "alex",
                    validationResult = UsernameValidationResult.CORRECT,
                    isUnchanged = true
                )
            )

            viewModel.processUiAction(action)
            testDispatcher.scheduler.advanceUntilIdle()

            val state = viewModel.uiState.value
            assertEquals("alex", state.editUsername)
            assertNull(state.usernameError)
            assertFalse(state.isUsernameAvailable)
        }

    @Test
    fun `matching EditUsernameChecked with error sets usernameError and marks unavailable`() =
        runTest {
            val viewModel = ProfileScreenViewModel(navigationManager, interactor)
            testDispatcher.scheduler.advanceUntilIdle()

            val action = ProfileScreenAction.UsernameChanged("taken_name", "alex")
            val expectedError = UsernameValidationResult.ALREADY_TAKEN
            every { interactor.actionToResult(action) } returns flowOf(
                ProfileScreenResult.EditUsernameUpdated("taken_name"),
                ProfileScreenResult.EditUsernameChecked(
                    checkedUsername = "taken_name",
                    validationResult = expectedError,
                    isUnchanged = false
                )
            )
            viewModel.processUiAction(action)
            testDispatcher.scheduler.advanceUntilIdle()
            val state = viewModel.uiState.value
            assertEquals("taken_name", state.editUsername)
            assertEquals(expectedError, state.usernameError)
            assertFalse(state.isUsernameAvailable)
        }

    @Test
    fun `initResults ProfileLoaded updates profile and age and clears loading`() = runTest {
        val mockProfile = UserProfile(
            username = "alex",
            displayName = "Alex",
            bio = "Bio",
            country = "RO"
        )
        every { interactor.initResults() } returns flowOf(
            ProfileScreenResult.Loading,
            ProfileScreenResult.ProfileLoaded(profile = mockProfile, age = 28)
        )
        val viewModel = ProfileScreenViewModel(navigationManager, interactor)
        testDispatcher.scheduler.advanceUntilIdle()
        val state = viewModel.uiState.value
        assertFalse(state.isLoading)
        assertNull(state.loadError)
        assertEquals(mockProfile, state.profile)
        assertEquals(28, state.age)
    }

    @Test
    fun `initResults LoadError sets loadError and stops loading`() = runTest {
        every { interactor.initResults() } returns flowOf(
            ProfileScreenResult.Loading,
            ProfileScreenResult.LoadError("Network error")
        )
        val viewModel = ProfileScreenViewModel(navigationManager, interactor)
        testDispatcher.scheduler.advanceUntilIdle()
        val state = viewModel.uiState.value
        assertFalse(state.isLoading)
        assertEquals("Network error", state.loadError)
    }

    @Test
    fun `EditClick does nothing when profile is null`() = runTest {
        val viewModel = ProfileScreenViewModel(navigationManager, interactor)
        testDispatcher.scheduler.advanceUntilIdle()
        every { interactor.actionToResult(ProfileScreenAction.EditClick) } returns flowOf(
            ProfileScreenResult.EditModeStarted
        )
        viewModel.processUiAction(ProfileScreenAction.EditClick)
        testDispatcher.scheduler.advanceUntilIdle()
        assertFalse(viewModel.uiState.value.isEditing)
    }

    @Test
    fun `EditClick populates edit fields from loaded profile and resets errors`() = runTest {
        val mockProfile = UserProfile(
            username = "alex",
            displayName = "Alex D",
            bio = "Hello",
            country = "RO"
        )
        every { interactor.initResults() } returns flowOf(
            ProfileScreenResult.ProfileLoaded(profile = mockProfile, age = 28)
        )
        val viewModel = ProfileScreenViewModel(navigationManager, interactor)
        testDispatcher.scheduler.advanceUntilIdle()
        every { interactor.actionToResult(ProfileScreenAction.EditClick) } returns flowOf(
            ProfileScreenResult.EditModeStarted
        )
        viewModel.processUiAction(ProfileScreenAction.EditClick)
        testDispatcher.scheduler.advanceUntilIdle()
        val state = viewModel.uiState.value
        assertTrue(state.isEditing)
        assertEquals("alex", state.editUsername)
        assertEquals("Alex D", state.editDisplayName)
        assertEquals("Hello", state.editBio)
        assertEquals("RO", state.editCountry)
        assertNull(state.selectedPhotoUri)
        assertFalse(state.isPhotoRemoved)
        assertFalse(state.isUsernameAvailable)
        assertNull(state.usernameError)
        assertFalse(state.countryError)
        assertNull(state.saveError)
    }

    @Test
    fun `CancelEditClick exits edit mode and clears errors`() = runTest {
        val viewModel = ProfileScreenViewModel(navigationManager, interactor)
        testDispatcher.scheduler.advanceUntilIdle()
        every { interactor.actionToResult(ProfileScreenAction.CancelEditClick) } returns flowOf(
            ProfileScreenResult.EditModeCancelled
        )
        viewModel.processUiAction(ProfileScreenAction.CancelEditClick)
        testDispatcher.scheduler.advanceUntilIdle()
        val state = viewModel.uiState.value
        assertFalse(state.isEditing)
        assertNull(state.selectedPhotoUri)
        assertFalse(state.isPhotoRemoved)
        assertNull(state.usernameError)
        assertFalse(state.countryError)
        assertNull(state.saveError)
    }

    @Test
    fun `PhotoSelected and RemovePhotoClick update photo edit state cleanly`() = runTest {
        val viewModel = ProfileScreenViewModel(navigationManager, interactor)
        testDispatcher.scheduler.advanceUntilIdle()
        val photoUri = Uri.parse("content://media/external/images/media/10")
        val selectAction = ProfileScreenAction.PhotoSelected(photoUri)
        val removeAction = ProfileScreenAction.RemovePhotoClick
        every { interactor.actionToResult(removeAction) } returns flowOf(
            ProfileScreenResult.EditPhotoRemoved
        )
        every { interactor.actionToResult(selectAction) } returns flowOf(
            ProfileScreenResult.EditPhotoUpdated(photoUri)
        )
        viewModel.processUiAction(removeAction)
        testDispatcher.scheduler.advanceUntilIdle()
        val removedState = viewModel.uiState.value
        assertNull(removedState.selectedPhotoUri)
        assertTrue(removedState.isPhotoRemoved)
        assertNull(removedState.saveError)
        viewModel.processUiAction(selectAction)
        testDispatcher.scheduler.advanceUntilIdle()
        val selectedState = viewModel.uiState.value
        assertEquals(photoUri, selectedState.selectedPhotoUri)
        assertFalse(selectedState.isPhotoRemoved)
        assertNull(selectedState.saveError)
    }

    @Test
    fun `SaveSuccess exits editing clears saving and emits ShowProfileUpdatedMessage effect`() =
        runTest {
            val viewModel = ProfileScreenViewModel(navigationManager, interactor)
            testDispatcher.scheduler.advanceUntilIdle()
            val effects = mutableListOf<ProfileScreenEffect>()
            val collectJob = launch(UnconfinedTestDispatcher(testScheduler)) {
                viewModel.uiEffect.toList(effects)
            }
            val saveAction = ProfileScreenAction.SaveProfileClick("", "", "", "", "")
            every { interactor.actionToResult(saveAction) } returns flowOf(
                ProfileScreenResult.Saving,
                ProfileScreenResult.SaveSuccess
            )
            viewModel.processUiAction(saveAction)
            testDispatcher.scheduler.advanceUntilIdle()
            val state = viewModel.uiState.value
            assertFalse(state.isSaving)
            assertFalse(state.isEditing)
            assertNull(state.selectedPhotoUri)
            assertFalse(state.isPhotoRemoved)
            assertNull(state.usernameError)
            assertFalse(state.countryError)
            assertNull(state.saveError)
            assertEquals(listOf(ProfileScreenEffect.ShowProfileUpdatedMessage), effects)
            collectJob.cancel()
        }

    @Test
    fun `SaveCountryError stops saving and sets countryError true`() = runTest {
        val viewModel = ProfileScreenViewModel(navigationManager, interactor)
        testDispatcher.scheduler.advanceUntilIdle()
        val saveAction = ProfileScreenAction.SaveProfileClick("", "", "", "", "")
        every { interactor.actionToResult(saveAction) } returns flowOf(
            ProfileScreenResult.Saving,
            ProfileScreenResult.SaveCountryError
        )
        viewModel.processUiAction(saveAction)
        testDispatcher.scheduler.advanceUntilIdle()
        val state = viewModel.uiState.value
        assertFalse(state.isSaving)
        assertTrue(state.countryError)
    }

    @Test
    fun `SaveError stops saving and sets saveError message`() = runTest {
        val viewModel = ProfileScreenViewModel(navigationManager, interactor)
        testDispatcher.scheduler.advanceUntilIdle()
        val saveAction = ProfileScreenAction.SaveProfileClick("", "", "", "", "")
        every { interactor.actionToResult(saveAction) } returns flowOf(
            ProfileScreenResult.Saving,
            ProfileScreenResult.SaveError("Failed to save profile")
        )
        viewModel.processUiAction(saveAction)
        testDispatcher.scheduler.advanceUntilIdle()
        val state = viewModel.uiState.value
        assertFalse(state.isSaving)
        assertEquals("Failed to save profile", state.saveError)
    }

    @Test
    fun `DisplayNameChanged updates editDisplayName and clears saveError`() = runTest {
        val viewModel = ProfileScreenViewModel(navigationManager, interactor)
        testDispatcher.scheduler.advanceUntilIdle()
        val action = ProfileScreenAction.DisplayNameChanged("Alex Popescu")
        every { interactor.actionToResult(action) } returns flowOf(
            ProfileScreenResult.EditDisplayNameUpdated("Alex Popescu")
        )
        viewModel.processUiAction(action)
        testDispatcher.scheduler.advanceUntilIdle()
        val state = viewModel.uiState.value
        assertEquals("Alex Popescu", state.editDisplayName)
        assertNull(state.saveError)
    }

    @Test
    fun `BioChanged updates editBio and clears saveError`() = runTest {
        val viewModel = ProfileScreenViewModel(navigationManager, interactor)
        testDispatcher.scheduler.advanceUntilIdle()
        val action = ProfileScreenAction.BioChanged("Android Developer")
        every { interactor.actionToResult(action) } returns flowOf(
            ProfileScreenResult.EditBioUpdated("Android Developer")
        )
        viewModel.processUiAction(action)
        testDispatcher.scheduler.advanceUntilIdle()
        val state = viewModel.uiState.value
        assertEquals("Android Developer", state.editBio)
        assertNull(state.saveError)
    }

    @Test
    fun `CountrySelected updates editCountry and clears countryError and saveError`() = runTest {
        val viewModel = ProfileScreenViewModel(navigationManager, interactor)
        testDispatcher.scheduler.advanceUntilIdle()
        val action = ProfileScreenAction.CountrySelected("RO")
        every { interactor.actionToResult(action) } returns flowOf(
            ProfileScreenResult.EditCountryUpdated("RO")
        )
        viewModel.processUiAction(action)
        testDispatcher.scheduler.advanceUntilIdle()
        val state = viewModel.uiState.value
        assertEquals("RO", state.editCountry)
        assertFalse(state.countryError)
        assertNull(state.saveError)
    }

    @Test
    fun `SaveUsernameError stops saving sets usernameError and marks unavailable`() = runTest {
        val viewModel = ProfileScreenViewModel(navigationManager, interactor)
        testDispatcher.scheduler.advanceUntilIdle()
        val saveAction = ProfileScreenAction.SaveProfileClick("", "", "", "", "")
        val expectedError = UsernameValidationResult.ALREADY_TAKEN
        every { interactor.actionToResult(saveAction) } returns flowOf(
            ProfileScreenResult.Saving,
            ProfileScreenResult.SaveUsernameError(expectedError)
        )
        viewModel.processUiAction(saveAction)
        testDispatcher.scheduler.advanceUntilIdle()
        val state = viewModel.uiState.value
        assertFalse(state.isSaving)
        assertEquals(expectedError, state.usernameError)
        assertFalse(state.isUsernameAvailable)
    }

    @Test
    fun `navigation results call NavigationManager with expected destinations`() = runTest {
        every {
            interactor.actionToResult(ProfileScreenAction.SettingsClick)
        } returns flowOf(ProfileScreenResult.NavigateToSettings)

        val viewModel = ProfileScreenViewModel(navigationManager, interactor)
        testDispatcher.scheduler.advanceUntilIdle()

        viewModel.processUiAction(ProfileScreenAction.SettingsClick)
        testDispatcher.scheduler.advanceUntilIdle()

        verify(exactly = 1) { navigationManager.navigate(LogeOnDestinations.Settings) }
    }
}