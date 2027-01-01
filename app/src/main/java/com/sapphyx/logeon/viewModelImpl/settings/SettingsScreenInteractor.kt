package com.sapphyx.logeon.viewModelImpl.settings

import com.sapphyx.logeon.data.repository.AccountSecurityResponse
import com.sapphyx.logeon.data.repository.AuthenticationRepository
import com.sapphyx.logeon.data.repository.NightLifeRepository
import com.sapphyx.logeon.data.repository.ThemeRepository
import com.sapphyx.logeon.data.repository.UserProfileState
import com.sapphyx.logeon.data.repository.UserRepository
import com.sapphyx.logeon.data.repository.VideoRepository
import com.sapphyx.logeon.viewModel.BaseInteractor
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import javax.inject.Inject

class SettingsScreenInteractor @Inject constructor(
    private val themeRepository: ThemeRepository,
    private val authRepository: AuthenticationRepository,
    private val userRepository: UserRepository,
    private val videoRepository: VideoRepository,
    private val nightlifeRepository: NightLifeRepository,
) : BaseInteractor<SettingsScreenAction, SettingsScreenResult> {

    override fun initResults(): Flow<SettingsScreenResult> = merge(
        flowOf(
            SettingsScreenResult.ProviderInfoLoaded(
                hasPasswordProvider = authRepository.hasPasswordProvider
            )
        ),
        themeRepository.themeMode.map { mode ->
            SettingsScreenResult.ThemeUpdated(mode)
        }
    )

    override fun actionToResult(action: SettingsScreenAction): Flow<SettingsScreenResult> =
        when (action) {
            is SettingsScreenAction.BackClick -> flowOf(SettingsScreenResult.NavigateBack)

            is SettingsScreenAction.SelectTheme -> {
                themeRepository.setThemeMode(action.mode)
                flowOf(SettingsScreenResult.ThemeUpdated(action.mode))
            }

            is SettingsScreenAction.OpenChangePasswordDialog ->
                flowOf(SettingsScreenResult.ChangePasswordDialogOpened)

            is SettingsScreenAction.DismissChangePasswordDialog ->
                flowOf(SettingsScreenResult.ChangePasswordDialogDismissed)

            is SettingsScreenAction.CurrentPasswordChanged ->
                flowOf(SettingsScreenResult.CurrentPasswordUpdated(action.password))

            is SettingsScreenAction.NewPasswordChanged ->
                flowOf(SettingsScreenResult.NewPasswordUpdated(action.password))

            is SettingsScreenAction.ConfirmNewPasswordChanged ->
                flowOf(SettingsScreenResult.ConfirmNewPasswordUpdated(action.password))

            is SettingsScreenAction.ConfirmChangePasswordClick ->
                confirmChangePassword(action)

            is SettingsScreenAction.OpenDeleteAccountDialog ->
                flowOf(SettingsScreenResult.DeleteAccountDialogOpened)

            is SettingsScreenAction.DismissDeleteAccountDialog ->
                flowOf(SettingsScreenResult.DeleteAccountDialogDismissed)

            is SettingsScreenAction.DeletePasswordChanged ->
                flowOf(SettingsScreenResult.DeletePasswordUpdated(action.password))

            is SettingsScreenAction.ConfirmDeleteAccountClick ->
                confirmDeleteAccount(action)

            is SettingsScreenAction.ConfirmDeleteAccountWithGoogleClick ->
                confirmDeleteAccountWithGoogle(action)

            is SettingsScreenAction.SignOutClick -> {
                nightlifeRepository.clearNightlifeCaches()
                videoRepository.clearSessionCaches()
                userRepository.clearUserCaches()
                authRepository.signOut()
                flowOf(SettingsScreenResult.SignedOut)
            }
        }

    private fun confirmChangePassword(
        action: SettingsScreenAction.ConfirmChangePasswordClick
    ): Flow<SettingsScreenResult> =
        authRepository.changePassword(
            currentPassword = action.currentPassword,
            newPassword = action.newPassword,
            confirmNewPassword = action.confirmNewPassword
        ).map { response ->
            when (response) {
                is AccountSecurityResponse.Loading ->
                    SettingsScreenResult.SecurityOperationLoading

                is AccountSecurityResponse.Success ->
                    SettingsScreenResult.PasswordChangeSuccess

                is AccountSecurityResponse.CurrentPasswordEmpty ->
                    SettingsScreenResult.CurrentPasswordEmptyError

                is AccountSecurityResponse.NewPasswordError ->
                    SettingsScreenResult.NewPasswordError(response.error)

                is AccountSecurityResponse.PasswordsDoNotMatch ->
                    SettingsScreenResult.PasswordsMismatchError

                is AccountSecurityResponse.Error ->
                    SettingsScreenResult.SecurityOperationError(response.message)

                is AccountSecurityResponse.Cancelled ->
                    SettingsScreenResult.SecurityOperationCancelled
            }
        }

    private fun confirmDeleteAccount(
        action: SettingsScreenAction.ConfirmDeleteAccountClick
    ): Flow<SettingsScreenResult> =
        authRepository.deleteAccount(
            currentPassword = action.currentPassword,
            onBeforeAuthDelete = ::deleteUserProfileData
        ).map(::mapDeleteResponse)

    private fun confirmDeleteAccountWithGoogle(
        action: SettingsScreenAction.ConfirmDeleteAccountWithGoogleClick
    ): Flow<SettingsScreenResult> =
        authRepository.deleteAccountWithGoogle(
            context = action.context,
            onBeforeAuthDelete = ::deleteUserProfileData
        ).map(::mapDeleteResponse)

    private suspend fun deleteUserProfileData(uid: String) {
        val username = userRepository.getCachedUserProfile(uid)?.username
            ?: (userRepository.observeUserProfile(uid)
                .firstOrNull { it !is UserProfileState.Loading } as? UserProfileState.Success)
                ?.profile
                ?.username
                .orEmpty()
        videoRepository.deleteAllUserShorts(uid = uid)
        userRepository.deleteUserData(uid = uid, username = username)
        nightlifeRepository.clearNightlifeCaches()
        videoRepository.clearSessionCaches()
        userRepository.clearUserCaches()
    }

    private fun mapDeleteResponse(response: AccountSecurityResponse): SettingsScreenResult =
        when (response) {
            is AccountSecurityResponse.Loading ->
                SettingsScreenResult.SecurityOperationLoading

            is AccountSecurityResponse.Success ->
                SettingsScreenResult.AccountDeleted

            is AccountSecurityResponse.CurrentPasswordEmpty ->
                SettingsScreenResult.CurrentPasswordEmptyError

            is AccountSecurityResponse.Cancelled ->
                SettingsScreenResult.SecurityOperationCancelled

            is AccountSecurityResponse.Error ->
                SettingsScreenResult.SecurityOperationError(response.message)

            else -> SettingsScreenResult.SecurityOperationError(UNEXPECTED_ERROR_MESSAGE)
        }

    private companion object {
        const val UNEXPECTED_ERROR_MESSAGE = "Unexpected error"
    }
}