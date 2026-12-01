package com.sapphyx.logeon.viewModelImpl.settings

import android.content.Context
import com.sapphyx.logeon.data.repository.AppThemeMode
import com.sapphyx.logeon.data.repository.util.authentication.PasswordValidationResult
import com.sapphyx.logeon.navigation.NavigationManager
import com.sapphyx.logeon.viewModel.BaseViewModel
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject

@HiltViewModel
class SettingsScreenViewModel @Inject constructor(
    private val navigationManager: NavigationManager,
    interactor: SettingsScreenInteractor
) : BaseViewModel<SettingsScreenState, SettingsScreenAction, SettingsScreenEffect, SettingsScreenResult>(
    initialUiState = SettingsScreenState(),
    interactor = interactor
) {

    override suspend fun handleResult(
        previousState: SettingsScreenState,
        result: SettingsScreenResult
    ): SettingsScreenState {
        return when (result) {
            is SettingsScreenResult.ProviderInfoLoaded -> previousState.copy(
                hasPasswordProvider = result.hasPasswordProvider
            )

            is SettingsScreenResult.ThemeUpdated -> previousState.copy(
                themeMode = result.mode
            )

            is SettingsScreenResult.ChangePasswordDialogOpened -> previousState.copy(
                showChangePasswordDialog = true,
                currentPassword = "",
                newPassword = "",
                confirmNewPassword = "",
                currentPasswordEmptyError = false,
                newPasswordError = null,
                passwordsMismatchError = false,
                dialogError = null,
                isProcessing = false
            )

            is SettingsScreenResult.ChangePasswordDialogDismissed -> previousState.copy(
                showChangePasswordDialog = false,
                isProcessing = false,
                dialogError = null
            )

            is SettingsScreenResult.CurrentPasswordUpdated -> previousState.copy(
                currentPassword = result.password,
                currentPasswordEmptyError = false,
                dialogError = null
            )

            is SettingsScreenResult.NewPasswordUpdated -> previousState.copy(
                newPassword = result.password,
                newPasswordError = null,
                passwordsMismatchError = false,
                dialogError = null
            )

            is SettingsScreenResult.ConfirmNewPasswordUpdated -> previousState.copy(
                confirmNewPassword = result.password,
                passwordsMismatchError = false,
                dialogError = null
            )

            is SettingsScreenResult.DeleteAccountDialogOpened -> previousState.copy(
                showDeleteAccountDialog = true,
                deletePassword = "",
                currentPasswordEmptyError = false,
                dialogError = null,
                isProcessing = false
            )

            is SettingsScreenResult.DeleteAccountDialogDismissed -> previousState.copy(
                showDeleteAccountDialog = false,
                isProcessing = false,
                dialogError = null
            )

            is SettingsScreenResult.DeletePasswordUpdated -> previousState.copy(
                deletePassword = result.password,
                currentPasswordEmptyError = false,
                dialogError = null
            )

            is SettingsScreenResult.SecurityOperationLoading -> previousState.copy(
                isProcessing = true,
                dialogError = null
            )

            is SettingsScreenResult.SecurityOperationCancelled -> previousState.copy(
                isProcessing = false
            )

            is SettingsScreenResult.PasswordChangeSuccess -> {
                emitEffect(SettingsScreenEffect.ShowPasswordUpdatedMessage)
                previousState.copy(
                    isProcessing = false,
                    showChangePasswordDialog = false,
                    currentPassword = "",
                    newPassword = "",
                    confirmNewPassword = ""
                )
            }

            is SettingsScreenResult.CurrentPasswordEmptyError -> previousState.copy(
                isProcessing = false,
                currentPasswordEmptyError = true
            )

            is SettingsScreenResult.NewPasswordError -> previousState.copy(
                isProcessing = false,
                newPasswordError = result.error
            )

            is SettingsScreenResult.PasswordsMismatchError -> previousState.copy(
                isProcessing = false,
                passwordsMismatchError = true
            )

            is SettingsScreenResult.SecurityOperationError -> previousState.copy(
                isProcessing = false,
                dialogError = result.message
            )

            is SettingsScreenResult.AccountDeleted,
            is SettingsScreenResult.SignedOut -> previousState.copy(
                isProcessing = false,
                showDeleteAccountDialog = false
            )

            is SettingsScreenResult.NavigateBack -> {
                navigationManager.navigateBack()
                previousState
            }
        }
    }
}

data class SettingsScreenState(
    val themeMode: AppThemeMode = AppThemeMode.SYSTEM,
    val hasPasswordProvider: Boolean = true,
    val showChangePasswordDialog: Boolean = false,
    val showDeleteAccountDialog: Boolean = false,
    val currentPassword: String = "",
    val newPassword: String = "",
    val confirmNewPassword: String = "",
    val deletePassword: String = "",
    val isProcessing: Boolean = false,
    val currentPasswordEmptyError: Boolean = false,
    val newPasswordError: PasswordValidationResult? = null,
    val passwordsMismatchError: Boolean = false,
    val dialogError: String? = null
)

sealed interface SettingsScreenAction {
    data object BackClick : SettingsScreenAction
    data class SelectTheme(val mode: AppThemeMode) : SettingsScreenAction
    data object OpenChangePasswordDialog : SettingsScreenAction
    data object DismissChangePasswordDialog : SettingsScreenAction
    data class CurrentPasswordChanged(val password: String) : SettingsScreenAction
    data class NewPasswordChanged(val password: String) : SettingsScreenAction
    data class ConfirmNewPasswordChanged(val password: String) : SettingsScreenAction
    data class ConfirmChangePasswordClick(
        val currentPassword: String,
        val newPassword: String,
        val confirmNewPassword: String
    ) : SettingsScreenAction

    data object OpenDeleteAccountDialog : SettingsScreenAction
    data object DismissDeleteAccountDialog : SettingsScreenAction
    data class DeletePasswordChanged(val password: String) : SettingsScreenAction
    data class ConfirmDeleteAccountClick(val currentPassword: String) : SettingsScreenAction
    data class ConfirmDeleteAccountWithGoogleClick(val context: Context) : SettingsScreenAction
    data object SignOutClick : SettingsScreenAction
}

sealed interface SettingsScreenEffect {
    data object ShowPasswordUpdatedMessage : SettingsScreenEffect
}

sealed interface SettingsScreenResult {
    data class ProviderInfoLoaded(val hasPasswordProvider: Boolean) : SettingsScreenResult
    data class ThemeUpdated(val mode: AppThemeMode) : SettingsScreenResult
    data object ChangePasswordDialogOpened : SettingsScreenResult
    data object ChangePasswordDialogDismissed : SettingsScreenResult
    data class CurrentPasswordUpdated(val password: String) : SettingsScreenResult
    data class NewPasswordUpdated(val password: String) : SettingsScreenResult
    data class ConfirmNewPasswordUpdated(val password: String) : SettingsScreenResult
    data object DeleteAccountDialogOpened : SettingsScreenResult
    data object DeleteAccountDialogDismissed : SettingsScreenResult
    data class DeletePasswordUpdated(val password: String) : SettingsScreenResult
    data object SecurityOperationLoading : SettingsScreenResult
    data object SecurityOperationCancelled : SettingsScreenResult
    data object PasswordChangeSuccess : SettingsScreenResult
    data object CurrentPasswordEmptyError : SettingsScreenResult
    data class NewPasswordError(val error: PasswordValidationResult) : SettingsScreenResult
    data object PasswordsMismatchError : SettingsScreenResult
    data class SecurityOperationError(val message: String) : SettingsScreenResult
    data object AccountDeleted : SettingsScreenResult
    data object SignedOut : SettingsScreenResult
    data object NavigateBack : SettingsScreenResult
}