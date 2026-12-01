package com.sapphyx.logeon.viewModelImpl.profile

import android.net.Uri
import com.sapphyx.logeon.data.model.UserProfile
import com.sapphyx.logeon.data.repository.util.user.UsernameValidationResult
import com.sapphyx.logeon.navigation.LogeOnDestinations
import com.sapphyx.logeon.navigation.NavigationManager
import com.sapphyx.logeon.viewModel.BaseViewModel
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject

@HiltViewModel
class ProfileScreenViewModel @Inject constructor(
    private val navigationManager: NavigationManager,
    interactor: ProfileScreenInteractor
) : BaseViewModel<ProfileScreenState, ProfileScreenAction, ProfileScreenEffect, ProfileScreenResult>(
    initialUiState = ProfileScreenState(),
    interactor = interactor
) {

    override suspend fun handleResult(
        previousState: ProfileScreenState,
        result: ProfileScreenResult
    ): ProfileScreenState {
        return when (result) {
            is ProfileScreenResult.Loading -> previousState.copy(
                isLoading = true,
                loadError = null
            )

            is ProfileScreenResult.ProfileLoaded -> previousState.copy(
                isLoading = false,
                loadError = null,
                profile = result.profile,
                age = result.age
            )

            is ProfileScreenResult.LoadError -> previousState.copy(
                isLoading = false,
                loadError = result.message
            )

            is ProfileScreenResult.EditModeStarted -> {
                val profile = previousState.profile ?: return previousState
                previousState.copy(
                    isEditing = true,
                    editUsername = profile.username,
                    editDisplayName = profile.displayName.orEmpty(),
                    editBio = profile.bio.orEmpty(),
                    editCountry = profile.country,
                    selectedPhotoUri = null,
                    isPhotoRemoved = false,
                    isUsernameAvailable = false,
                    usernameError = null,
                    countryError = false,
                    saveError = null
                )
            }

            is ProfileScreenResult.EditModeCancelled -> previousState.copy(
                isEditing = false,
                selectedPhotoUri = null,
                isPhotoRemoved = false,
                usernameError = null,
                countryError = false,
                saveError = null
            )

            is ProfileScreenResult.EditUsernameUpdated -> previousState.copy(
                editUsername = result.username,
                usernameError = null,
                isUsernameAvailable = false,
                saveError = null
            )

            is ProfileScreenResult.EditUsernameChecked -> {
                if (previousState.editUsername != result.checkedUsername) {
                    previousState
                } else if (result.validationResult == UsernameValidationResult.CORRECT) {
                    previousState.copy(
                        usernameError = null,
                        isUsernameAvailable = !result.isUnchanged
                    )
                } else {
                    previousState.copy(
                        usernameError = result.validationResult,
                        isUsernameAvailable = false
                    )
                }
            }

            is ProfileScreenResult.EditDisplayNameUpdated -> previousState.copy(
                editDisplayName = result.displayName,
                saveError = null
            )

            is ProfileScreenResult.EditBioUpdated -> previousState.copy(
                editBio = result.bio,
                saveError = null
            )

            is ProfileScreenResult.EditCountryUpdated -> previousState.copy(
                editCountry = result.country,
                countryError = false,
                saveError = null
            )

            is ProfileScreenResult.EditPhotoUpdated -> previousState.copy(
                selectedPhotoUri = result.uri,
                isPhotoRemoved = false,
                saveError = null
            )

            is ProfileScreenResult.EditPhotoRemoved -> previousState.copy(
                selectedPhotoUri = null,
                isPhotoRemoved = true,
                saveError = null
            )

            is ProfileScreenResult.Saving -> previousState.copy(
                isSaving = true,
                saveError = null
            )

            is ProfileScreenResult.SaveSuccess -> {
                emitEffect(ProfileScreenEffect.ShowProfileUpdatedMessage)
                previousState.copy(
                    isSaving = false,
                    isEditing = false,
                    selectedPhotoUri = null,
                    isPhotoRemoved = false,
                    usernameError = null,
                    countryError = false,
                    saveError = null
                )
            }

            is ProfileScreenResult.SaveUsernameError -> previousState.copy(
                isSaving = false,
                usernameError = result.error,
                isUsernameAvailable = false
            )

            is ProfileScreenResult.SaveCountryError -> previousState.copy(
                isSaving = false,
                countryError = true
            )

            is ProfileScreenResult.SaveError -> previousState.copy(
                isSaving = false,
                saveError = result.message
            )

            is ProfileScreenResult.NavigateToSettings -> {
                navigationManager.navigate(LogeOnDestinations.Settings)
                previousState
            }
        }
    }
}

data class ProfileScreenState(
    val isLoading: Boolean = true,
    val loadError: String? = null,
    val profile: UserProfile? = null,
    val age: Int? = null,
    val isEditing: Boolean = false,
    val isSaving: Boolean = false,
    val editUsername: String = "",
    val editDisplayName: String = "",
    val editBio: String = "",
    val editCountry: String = "",
    val selectedPhotoUri: Uri? = null,
    val isPhotoRemoved: Boolean = false,
    val isUsernameAvailable: Boolean = false,
    val usernameError: UsernameValidationResult? = null,
    val countryError: Boolean = false,
    val saveError: String? = null
)

sealed interface ProfileScreenAction {
    data object EditClick : ProfileScreenAction
    data object CancelEditClick : ProfileScreenAction
    data class UsernameChanged(val username: String, val currentUsername: String) :
        ProfileScreenAction

    data class DisplayNameChanged(val displayName: String) : ProfileScreenAction
    data class BioChanged(val bio: String) : ProfileScreenAction
    data class CountrySelected(val country: String) : ProfileScreenAction
    data class PhotoSelected(val uri: Uri?) : ProfileScreenAction
    data object RemovePhotoClick : ProfileScreenAction
    data class SaveProfileClick(
        val oldUsername: String,
        val newUsername: String,
        val displayName: String,
        val bio: String,
        val country: String,
        val currentPhotoUrl: String? = null,
        val selectedPhotoUri: Uri? = null,
        val removePhoto: Boolean = false
    ) : ProfileScreenAction

    data object SettingsClick : ProfileScreenAction
}

sealed interface ProfileScreenEffect {
    data object ShowProfileUpdatedMessage : ProfileScreenEffect
}

sealed interface ProfileScreenResult {
    data object Loading : ProfileScreenResult
    data class ProfileLoaded(val profile: UserProfile, val age: Int?) : ProfileScreenResult
    data class LoadError(val message: String) : ProfileScreenResult
    data object EditModeStarted : ProfileScreenResult
    data object EditModeCancelled : ProfileScreenResult
    data class EditUsernameUpdated(val username: String) : ProfileScreenResult
    data class EditUsernameChecked(
        val checkedUsername: String,
        val validationResult: UsernameValidationResult,
        val isUnchanged: Boolean
    ) : ProfileScreenResult

    data class EditDisplayNameUpdated(val displayName: String) : ProfileScreenResult
    data class EditBioUpdated(val bio: String) : ProfileScreenResult
    data class EditCountryUpdated(val country: String) : ProfileScreenResult
    data class EditPhotoUpdated(val uri: Uri) : ProfileScreenResult
    data object EditPhotoRemoved : ProfileScreenResult
    data object Saving : ProfileScreenResult
    data object SaveSuccess : ProfileScreenResult
    data class SaveUsernameError(val error: UsernameValidationResult) : ProfileScreenResult
    data object SaveCountryError : ProfileScreenResult
    data class SaveError(val message: String) : ProfileScreenResult
    data object NavigateToSettings : ProfileScreenResult
}