package com.sapphyx.logeon.test.viewModelImpl.settings

import android.content.Context
import com.sapphyx.logeon.data.repository.AppThemeMode
import com.sapphyx.logeon.data.repository.util.authentication.PasswordValidationResult
import com.sapphyx.logeon.navigation.NavigationManager
import com.sapphyx.logeon.viewModelImpl.settings.SettingsScreenAction
import com.sapphyx.logeon.viewModelImpl.settings.SettingsScreenEffect
import com.sapphyx.logeon.viewModelImpl.settings.SettingsScreenInteractor
import com.sapphyx.logeon.viewModelImpl.settings.SettingsScreenResult
import com.sapphyx.logeon.viewModelImpl.settings.SettingsScreenViewModel
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.emptyFlow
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

@OptIn(ExperimentalCoroutinesApi::class)
class SettingsScreenViewModelTest {

    private val testDispatcher = StandardTestDispatcher()
    private lateinit var navigationManager: NavigationManager
    private lateinit var interactor: SettingsScreenInteractor

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        navigationManager = mockk(relaxed = true)
        interactor = mockk {
            every { initResults() } returns emptyFlow()
        }
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `ProviderInfoLoaded updates hasPasswordProvider in state`() = runTest {
        every { interactor.initResults() } returns flowOf(
            SettingsScreenResult.ProviderInfoLoaded(hasPasswordProvider = false)
        )

        val viewModel = SettingsScreenViewModel(navigationManager, interactor)
        testDispatcher.scheduler.advanceUntilIdle()

        assertFalse(viewModel.uiState.value.hasPasswordProvider)
    }

    @Test
    fun `ThemeUpdated updates themeMode in state`() = runTest {
        val viewModel = SettingsScreenViewModel(navigationManager, interactor)
        testDispatcher.scheduler.advanceUntilIdle()

        val action = SettingsScreenAction.SelectTheme(AppThemeMode.DARK)
        every { interactor.actionToResult(action) } returns flowOf(
            SettingsScreenResult.ThemeUpdated(AppThemeMode.DARK)
        )

        viewModel.processUiAction(action)
        testDispatcher.scheduler.advanceUntilIdle()

        assertEquals(AppThemeMode.DARK, viewModel.uiState.value.themeMode)
    }

    @Test
    fun `OpenChangePasswordDialog shows dialog and resets fields and errors`() = runTest {
        val viewModel = SettingsScreenViewModel(navigationManager, interactor)
        testDispatcher.scheduler.advanceUntilIdle()

        // Dirty fields and errors first
        val dirtyAction = SettingsScreenAction.ConfirmChangePasswordClick("old", "weak", "mismatch")
        every { interactor.actionToResult(dirtyAction) } returns flowOf(
            SettingsScreenResult.CurrentPasswordUpdated("old"),
            SettingsScreenResult.NewPasswordUpdated("weak"),
            SettingsScreenResult.ConfirmNewPasswordUpdated("mismatch"),
            SettingsScreenResult.CurrentPasswordEmptyError,
            SettingsScreenResult.NewPasswordError(PasswordValidationResult.TOO_SHORT),
            SettingsScreenResult.PasswordsMismatchError,
            SettingsScreenResult.SecurityOperationError("Previous error")
        )
        viewModel.processUiAction(dirtyAction)
        testDispatcher.scheduler.advanceUntilIdle()

        // Now open dialog cleanly
        every { interactor.actionToResult(SettingsScreenAction.OpenChangePasswordDialog) } returns flowOf(
            SettingsScreenResult.ChangePasswordDialogOpened
        )
        viewModel.processUiAction(SettingsScreenAction.OpenChangePasswordDialog)
        testDispatcher.scheduler.advanceUntilIdle()

        val state = viewModel.uiState.value
        assertTrue(state.showChangePasswordDialog)
        assertEquals("", state.currentPassword)
        assertEquals("", state.newPassword)
        assertEquals("", state.confirmNewPassword)
        assertFalse(state.currentPasswordEmptyError)
        assertNull(state.newPasswordError)
        assertFalse(state.passwordsMismatchError)
        assertNull(state.dialogError)
        assertFalse(state.isProcessing)
    }

    @Test
    fun `DismissChangePasswordDialog hides dialog and clears processing and dialogError`() =
        runTest {
            val viewModel = SettingsScreenViewModel(navigationManager, interactor)
            testDispatcher.scheduler.advanceUntilIdle()

            every { interactor.actionToResult(SettingsScreenAction.OpenChangePasswordDialog) } returns flowOf(
                SettingsScreenResult.ChangePasswordDialogOpened,
                SettingsScreenResult.SecurityOperationError("Error")
            )
            every { interactor.actionToResult(SettingsScreenAction.DismissChangePasswordDialog) } returns flowOf(
                SettingsScreenResult.ChangePasswordDialogDismissed
            )

            viewModel.processUiAction(SettingsScreenAction.OpenChangePasswordDialog)
            testDispatcher.scheduler.advanceUntilIdle()

            viewModel.processUiAction(SettingsScreenAction.DismissChangePasswordDialog)
            testDispatcher.scheduler.advanceUntilIdle()

            val state = viewModel.uiState.value
            assertFalse(state.showChangePasswordDialog)
            assertFalse(state.isProcessing)
            assertNull(state.dialogError)
        }

    @Test
    fun `password field changes update values and clear corresponding errors`() = runTest {
        val viewModel = SettingsScreenViewModel(navigationManager, interactor)
        testDispatcher.scheduler.advanceUntilIdle()

        // Seed errors
        val triggerErrors = SettingsScreenAction.ConfirmChangePasswordClick("", "short", "other")
        every { interactor.actionToResult(triggerErrors) } returns flowOf(
            SettingsScreenResult.CurrentPasswordEmptyError,
            SettingsScreenResult.NewPasswordError(PasswordValidationResult.TOO_SHORT),
            SettingsScreenResult.PasswordsMismatchError,
            SettingsScreenResult.SecurityOperationError("Server error")
        )
        viewModel.processUiAction(triggerErrors)
        testDispatcher.scheduler.advanceUntilIdle()

        // CurrentPasswordChanged clears currentPasswordEmptyError and dialogError
        val currentAction = SettingsScreenAction.CurrentPasswordChanged("pass123")
        every { interactor.actionToResult(currentAction) } returns flowOf(
            SettingsScreenResult.CurrentPasswordUpdated("pass123")
        )
        viewModel.processUiAction(currentAction)
        testDispatcher.scheduler.advanceUntilIdle()

        assertEquals("pass123", viewModel.uiState.value.currentPassword)
        assertFalse(viewModel.uiState.value.currentPasswordEmptyError)
        assertNull(viewModel.uiState.value.dialogError)

        // NewPasswordChanged clears newPasswordError, passwordsMismatchError, and dialogError
        val newAction = SettingsScreenAction.NewPasswordChanged("StrongPass1!")
        every { interactor.actionToResult(newAction) } returns flowOf(
            SettingsScreenResult.NewPasswordUpdated("StrongPass1!")
        )
        viewModel.processUiAction(newAction)
        testDispatcher.scheduler.advanceUntilIdle()

        assertEquals("StrongPass1!", viewModel.uiState.value.newPassword)
        assertNull(viewModel.uiState.value.newPasswordError)
        assertFalse(viewModel.uiState.value.passwordsMismatchError)
        assertNull(viewModel.uiState.value.dialogError)

        // ConfirmNewPasswordChanged clears passwordsMismatchError and dialogError
        val confirmAction = SettingsScreenAction.ConfirmNewPasswordChanged("StrongPass1!")
        every { interactor.actionToResult(confirmAction) } returns flowOf(
            SettingsScreenResult.ConfirmNewPasswordUpdated("StrongPass1!")
        )
        viewModel.processUiAction(confirmAction)
        testDispatcher.scheduler.advanceUntilIdle()

        assertEquals("StrongPass1!", viewModel.uiState.value.confirmNewPassword)
        assertFalse(viewModel.uiState.value.passwordsMismatchError)
        assertNull(viewModel.uiState.value.dialogError)
    }

    @Test
    fun `PasswordChangeSuccess closes dialog clears passwords and emits ShowPasswordUpdatedMessage`() =
        runTest {
            val viewModel = SettingsScreenViewModel(navigationManager, interactor)
            testDispatcher.scheduler.advanceUntilIdle()

            val effects = mutableListOf<SettingsScreenEffect>()
            val collectJob = launch(UnconfinedTestDispatcher(testScheduler)) {
                viewModel.uiEffect.toList(effects)
            }

            val action =
                SettingsScreenAction.ConfirmChangePasswordClick("old", "NewPass1!", "NewPass1!")
            every { interactor.actionToResult(action) } returns flowOf(
                SettingsScreenResult.ChangePasswordDialogOpened,
                SettingsScreenResult.CurrentPasswordUpdated("old"),
                SettingsScreenResult.NewPasswordUpdated("NewPass1!"),
                SettingsScreenResult.ConfirmNewPasswordUpdated("NewPass1!"),
                SettingsScreenResult.SecurityOperationLoading,
                SettingsScreenResult.PasswordChangeSuccess
            )

            viewModel.processUiAction(action)
            testDispatcher.scheduler.advanceUntilIdle()

            val state = viewModel.uiState.value
            assertFalse(state.isProcessing)
            assertFalse(state.showChangePasswordDialog)
            assertEquals("", state.currentPassword)
            assertEquals("", state.newPassword)
            assertEquals("", state.confirmNewPassword)
            assertEquals(listOf(SettingsScreenEffect.ShowPasswordUpdatedMessage), effects)
            collectJob.cancel()
        }

    @Test
    fun `delete account dialog lifecycle and password update reset errors properly`() = runTest {
        val viewModel = SettingsScreenViewModel(navigationManager, interactor)
        testDispatcher.scheduler.advanceUntilIdle()
        every { interactor.actionToResult(SettingsScreenAction.OpenDeleteAccountDialog) } returns flowOf(
            SettingsScreenResult.DeleteAccountDialogOpened
        )
        viewModel.processUiAction(SettingsScreenAction.OpenDeleteAccountDialog)
        testDispatcher.scheduler.advanceUntilIdle()
        assertTrue(viewModel.uiState.value.showDeleteAccountDialog)
        assertEquals("", viewModel.uiState.value.deletePassword)
        assertFalse(viewModel.uiState.value.currentPasswordEmptyError)
        assertNull(viewModel.uiState.value.dialogError)
        assertFalse(viewModel.uiState.value.isProcessing)
        val typeDeletePass = SettingsScreenAction.DeletePasswordChanged("secret")
        every { interactor.actionToResult(typeDeletePass) } returns flowOf(
            SettingsScreenResult.CurrentPasswordEmptyError,
            SettingsScreenResult.SecurityOperationError("Wrong password"),
            SettingsScreenResult.DeletePasswordUpdated("secret")
        )
        viewModel.processUiAction(typeDeletePass)
        testDispatcher.scheduler.advanceUntilIdle()
        assertEquals("secret", viewModel.uiState.value.deletePassword)
        assertFalse(viewModel.uiState.value.currentPasswordEmptyError)
        assertNull(viewModel.uiState.value.dialogError)
        every { interactor.actionToResult(SettingsScreenAction.DismissDeleteAccountDialog) } returns flowOf(
            SettingsScreenResult.DeleteAccountDialogDismissed
        )
        viewModel.processUiAction(SettingsScreenAction.DismissDeleteAccountDialog)
        testDispatcher.scheduler.advanceUntilIdle()
        assertFalse(viewModel.uiState.value.showDeleteAccountDialog)
        assertFalse(viewModel.uiState.value.isProcessing)
        assertNull(viewModel.uiState.value.dialogError)
    }

    @Test
    fun `SecurityOperationCancelled stops processing without closing delete dialog or setting error`() =
        runTest {
            val viewModel = SettingsScreenViewModel(navigationManager, interactor)
            testDispatcher.scheduler.advanceUntilIdle()
            val mockContext: Context = mockk(relaxed = true)
            val googleDeleteAction =
                SettingsScreenAction.ConfirmDeleteAccountWithGoogleClick(mockContext)
            every { interactor.actionToResult(googleDeleteAction) } returns flowOf(
                SettingsScreenResult.DeleteAccountDialogOpened,
                SettingsScreenResult.SecurityOperationLoading,
                SettingsScreenResult.SecurityOperationCancelled
            )
            viewModel.processUiAction(googleDeleteAction)
            testDispatcher.scheduler.advanceUntilIdle()
            val state = viewModel.uiState.value
            assertTrue(state.showDeleteAccountDialog)
            assertFalse(state.isProcessing)
            assertNull(state.dialogError)
        }

    @Test
    fun `AccountDeleted and SignedOut stop processing and close delete dialog`() = runTest {
        val viewModel = SettingsScreenViewModel(navigationManager, interactor)
        testDispatcher.scheduler.advanceUntilIdle()
        val deleteAction = SettingsScreenAction.ConfirmDeleteAccountClick("secret")
        every { interactor.actionToResult(deleteAction) } returns flowOf(
            SettingsScreenResult.DeleteAccountDialogOpened,
            SettingsScreenResult.SecurityOperationLoading,
            SettingsScreenResult.AccountDeleted
        )
        viewModel.processUiAction(deleteAction)
        testDispatcher.scheduler.advanceUntilIdle()
        assertFalse(viewModel.uiState.value.isProcessing)
        assertFalse(viewModel.uiState.value.showDeleteAccountDialog)
        every { interactor.actionToResult(SettingsScreenAction.SignOutClick) } returns flowOf(
            SettingsScreenResult.DeleteAccountDialogOpened,
            SettingsScreenResult.SecurityOperationLoading,
            SettingsScreenResult.SignedOut
        )
        viewModel.processUiAction(SettingsScreenAction.SignOutClick)
        testDispatcher.scheduler.advanceUntilIdle()
        assertFalse(viewModel.uiState.value.isProcessing)
        assertFalse(viewModel.uiState.value.showDeleteAccountDialog)
    }

    @Test
    fun `navigation results call NavigationManager with expected destinations`() = runTest {
        every {
            interactor.actionToResult(SettingsScreenAction.BackClick)
        } returns flowOf(SettingsScreenResult.NavigateBack)

        val viewModel = SettingsScreenViewModel(navigationManager, interactor)
        testDispatcher.scheduler.advanceUntilIdle()

        viewModel.processUiAction(SettingsScreenAction.BackClick)
        testDispatcher.scheduler.advanceUntilIdle()

        verify(exactly = 1) { navigationManager.navigateBack() }
    }
}