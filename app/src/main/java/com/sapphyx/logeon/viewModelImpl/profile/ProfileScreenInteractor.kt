package com.sapphyx.logeon.viewModelImpl.profile

import com.sapphyx.logeon.data.repository.AuthenticationRepository
import com.sapphyx.logeon.data.repository.UpdateProfileResponse
import com.sapphyx.logeon.data.repository.UserProfileState
import com.sapphyx.logeon.data.repository.UserRepository
import com.sapphyx.logeon.data.repository.util.user.UsernameValidationResult
import com.sapphyx.logeon.navigation.LogeOnDestinations
import com.sapphyx.logeon.navigation.NavigationManager
import com.sapphyx.logeon.viewModel.BaseInteractor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import java.util.Calendar
import java.util.TimeZone
import javax.inject.Inject
import kotlin.time.Duration.Companion.milliseconds

class ProfileScreenInteractor @Inject constructor(
    private val authRepository: AuthenticationRepository,
    private val userRepository: UserRepository,
    private val navigationManager: NavigationManager
) : BaseInteractor<ProfileScreenAction, ProfileScreenResult> {

    internal var currentTimeMillisProvider: () -> Long = { System.currentTimeMillis() }

    override fun initResults(): Flow<ProfileScreenResult> {
        val uid = authRepository.currentUser?.uid
            ?: return flowOf(ProfileScreenResult.LoadError("User session expired."))

        return userRepository.observeUserProfile(uid).map { profileState ->
            when (profileState) {
                is UserProfileState.Loading -> ProfileScreenResult.Loading
                is UserProfileState.Success -> ProfileScreenResult.ProfileLoaded(
                    profile = profileState.profile,
                    age = profileState.profile.dateOfBirthMillis.takeIf { it > 0L }
                        ?.let(::calculateAge)
                )

                is UserProfileState.NotFound -> ProfileScreenResult.LoadError("Profile not found.")
                is UserProfileState.Error -> ProfileScreenResult.LoadError(profileState.message)
            }
        }
    }

    override fun actionToResult(action: ProfileScreenAction): Flow<ProfileScreenResult> =
        when (action) {
            is ProfileScreenAction.EditClick ->
                flowOf(ProfileScreenResult.EditModeStarted)

            is ProfileScreenAction.CancelEditClick ->
                flowOf(ProfileScreenResult.EditModeCancelled)

            is ProfileScreenAction.UsernameChanged -> usernameChanged(action)

            is ProfileScreenAction.DisplayNameChanged ->
                flowOf(ProfileScreenResult.EditDisplayNameUpdated(action.displayName))

            is ProfileScreenAction.BioChanged ->
                flowOf(ProfileScreenResult.EditBioUpdated(action.bio))

            is ProfileScreenAction.CountrySelected ->
                flowOf(ProfileScreenResult.EditCountryUpdated(action.country))

            is ProfileScreenAction.PhotoSelected ->
                action.uri?.let { flowOf(ProfileScreenResult.EditPhotoUpdated(it)) } ?: emptyFlow()

            is ProfileScreenAction.RemovePhotoClick ->
                flowOf(ProfileScreenResult.EditPhotoRemoved)

            is ProfileScreenAction.SaveProfileClick -> saveProfileClick(action)

            is ProfileScreenAction.SettingsClick -> flow {
                navigationManager.navigate(LogeOnDestinations.Settings)
            }
        }

    private fun usernameChanged(action: ProfileScreenAction.UsernameChanged) = flow {
        val normalized = action.username.lowercase()
        val trimmed = normalized.trim()
        emit(ProfileScreenResult.EditUsernameUpdated(normalized))
        if (trimmed == action.currentUsername.trim().lowercase()) {
            emit(
                ProfileScreenResult.EditUsernameChecked(
                    checkedUsername = normalized,
                    validationResult = UsernameValidationResult.CORRECT,
                    isUnchanged = true
                )
            )
        } else if (trimmed.isNotEmpty()) {
            delay(USERNAME_CHECK_DEBOUNCE_MS.milliseconds)
            val availability = userRepository.checkUsernameAvailable(trimmed)
            emit(
                ProfileScreenResult.EditUsernameChecked(
                    checkedUsername = normalized,
                    validationResult = availability,
                    isUnchanged = false
                )
            )
        }
    }

    private fun saveProfileClick(action: ProfileScreenAction.SaveProfileClick): Flow<ProfileScreenResult> =
        flow {
            val uid = authRepository.currentUser?.uid
            if (uid == null) {
                emit(ProfileScreenResult.SaveError("User session expired."))
                return@flow
            }

            emit(ProfileScreenResult.Saving)

            val resolvedPhotoUrl = try {
                when {
                    action.selectedPhotoUri != null ->
                        userRepository.uploadProfilePhoto(uid, action.selectedPhotoUri)

                    action.removePhoto -> {
                        userRepository.deleteProfilePhoto(uid)
                        null
                    }

                    else -> action.currentPhotoUrl
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                emit(ProfileScreenResult.SaveError(e.message ?: DEFAULT_PHOTO_UPLOAD_ERROR))
                return@flow
            }

            emitAll(
                userRepository.updateUserProfile(
                    uid = uid,
                    oldUsername = action.oldUsername,
                    newUsername = action.newUsername,
                    displayName = action.displayName,
                    bio = action.bio,
                    country = action.country,
                    photoUrl = resolvedPhotoUrl
                ).map { response ->
                    when (response) {
                        is UpdateProfileResponse.Loading -> ProfileScreenResult.Saving
                        is UpdateProfileResponse.Success -> ProfileScreenResult.SaveSuccess
                        is UpdateProfileResponse.UsernameError ->
                            ProfileScreenResult.SaveUsernameError(response.error)

                        is UpdateProfileResponse.CountryRequired ->
                            ProfileScreenResult.SaveCountryError

                        is UpdateProfileResponse.Error ->
                            ProfileScreenResult.SaveError(response.message)
                    }
                }
            )
        }

    private fun calculateAge(dateOfBirthMillis: Long): Int {
        val utc = TimeZone.getTimeZone("UTC")
        val birthCal = Calendar.getInstance(utc).apply {
            timeInMillis = dateOfBirthMillis
        }
        val todayCal = Calendar.getInstance(utc).apply {
            timeInMillis = currentTimeMillisProvider()
        }

        var age = todayCal.get(Calendar.YEAR) - birthCal.get(Calendar.YEAR)
        val todayMonth = todayCal.get(Calendar.MONTH)
        val birthMonth = birthCal.get(Calendar.MONTH)

        if (todayMonth < birthMonth ||
            (todayMonth == birthMonth && todayCal.get(Calendar.DAY_OF_MONTH) < birthCal.get(Calendar.DAY_OF_MONTH))
        ) {
            age--
        }

        return age.coerceAtLeast(0)
    }

    private companion object {
        const val USERNAME_CHECK_DEBOUNCE_MS = 400L
        const val DEFAULT_PHOTO_UPLOAD_ERROR = "Failed to update profile photo"
    }
}