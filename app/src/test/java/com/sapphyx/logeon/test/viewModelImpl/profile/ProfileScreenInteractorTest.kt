package com.sapphyx.logeon.test.viewModelImpl.profile

import app.cash.turbine.test
import com.google.firebase.auth.FirebaseUser
import com.sapphyx.logeon.data.model.UserProfile
import com.sapphyx.logeon.data.repository.AuthenticationRepository
import com.sapphyx.logeon.data.repository.UpdateProfileResponse
import com.sapphyx.logeon.data.repository.UserProfileState
import com.sapphyx.logeon.data.repository.UserRepository
import com.sapphyx.logeon.data.repository.util.user.UsernameValidationResult
import com.sapphyx.logeon.navigation.LogeOnDestinations
import com.sapphyx.logeon.navigation.NavigationManager
import com.sapphyx.logeon.viewModelImpl.profile.ProfileScreenAction
import com.sapphyx.logeon.viewModelImpl.profile.ProfileScreenInteractor
import com.sapphyx.logeon.viewModelImpl.profile.ProfileScreenResult
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import java.util.Calendar
import java.util.TimeZone
import kotlin.time.Duration.Companion.milliseconds

@OptIn(ExperimentalCoroutinesApi::class)
class ProfileScreenInteractorTest {

    private lateinit var authRepository: AuthenticationRepository
    private lateinit var userRepository: UserRepository
    private lateinit var navigationManager: NavigationManager
    private lateinit var interactor: ProfileScreenInteractor

    @Before
    fun setUp() {
        authRepository = mockk()
        userRepository = mockk()
        navigationManager = mockk(relaxed = true)
        interactor = ProfileScreenInteractor(authRepository, userRepository, navigationManager)
    }

    private fun utcMillis(year: Int, monthZeroBased: Int, day: Int): Long =
        Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply {
            clear()
            set(year, monthZeroBased, day)
        }.timeInMillis

    @Test
    fun `initResults emits LoadError when currentUser is null`() = runTest {
        every { authRepository.currentUser } returns null

        interactor.initResults().test {
            assertEquals(ProfileScreenResult.LoadError("User session expired."), awaitItem())
            awaitComplete()
        }
    }

    @Test
    fun `initResults maps UserProfileState and calculates exact age before and after birthday`() = runTest {
        val mockUser: FirebaseUser = mockk { every { uid } returns "uid-1" }
        val birthMillis = utcMillis(2000, Calendar.JUNE, 15)
        val profile = UserProfile(
            uid = "uid-1",
            username = "alex",
            displayName = "Alex",
            bio = "Bio",
            country = "Romania",
            dateOfBirthMillis = birthMillis
        )

        every { authRepository.currentUser } returns mockUser
        every { userRepository.observeUserProfile("uid-1") } returns flowOf(
            UserProfileState.Loading,
            UserProfileState.Success(profile)
        )

        // One month before 26th birthday -> should still be 25
        interactor.currentTimeMillisProvider = { utcMillis(2026, Calendar.MAY, 15) }
        interactor.initResults().test {
            assertEquals(ProfileScreenResult.Loading, awaitItem())
            assertEquals(ProfileScreenResult.ProfileLoaded(profile = profile, age = 25), awaitItem())
            awaitComplete()
        }

        // One day before 26th birthday -> should still be 25
        interactor.currentTimeMillisProvider = { utcMillis(2026, Calendar.JUNE, 14) }
        interactor.initResults().test {
            assertEquals(ProfileScreenResult.Loading, awaitItem())
            assertEquals(ProfileScreenResult.ProfileLoaded(profile = profile, age = 25), awaitItem())
            awaitComplete()
        }

        // On 26th birthday -> should be 26
        interactor.currentTimeMillisProvider = { utcMillis(2026, Calendar.JUNE, 15) }
        interactor.initResults().test {
            assertEquals(ProfileScreenResult.Loading, awaitItem())
            assertEquals(ProfileScreenResult.ProfileLoaded(profile = profile, age = 26), awaitItem())
            awaitComplete()
        }
    }

    @Test
    fun `initResults maps NotFound and Error states properly`() = runTest {
        val mockUser: FirebaseUser = mockk { every { uid } returns "uid-1" }
        every { authRepository.currentUser } returns mockUser
        every { userRepository.observeUserProfile("uid-1") } returns flowOf(
            UserProfileState.NotFound,
            UserProfileState.Error("Network error")
        )

        interactor.initResults().test {
            assertEquals(ProfileScreenResult.LoadError("Profile not found."), awaitItem())
            assertEquals(ProfileScreenResult.LoadError("Network error"), awaitItem())
            awaitComplete()
        }
    }

    @Test
    fun `UsernameChanged marks unchanged username without calling checkUsernameAvailable`() = runTest {
        interactor.actionToResult(
            ProfileScreenAction.UsernameChanged(username = "Alex", currentUsername = "alex")
        ).test {
            assertEquals(ProfileScreenResult.EditUsernameUpdated("alex"), awaitItem())
            assertEquals(
                ProfileScreenResult.EditUsernameChecked(
                    checkedUsername = "alex",
                    validationResult = UsernameValidationResult.CORRECT,
                    isUnchanged = true
                ),
                awaitItem()
            )
            awaitComplete()
        }

        coVerify(exactly = 0) { userRepository.checkUsernameAvailable(any()) }
    }

    @Test
    fun `UsernameChanged debounces and checks availability when username differs`() = runTest {
        coEvery { userRepository.checkUsernameAvailable("alex_new") } returns UsernameValidationResult.CORRECT

        interactor.actionToResult(
            ProfileScreenAction.UsernameChanged(username = "Alex_New", currentUsername = "alex")
        ).test {
            assertEquals(ProfileScreenResult.EditUsernameUpdated("alex_new"), awaitItem())
            expectNoEvents()
            advanceTimeBy(400L.milliseconds)
            assertEquals(
                ProfileScreenResult.EditUsernameChecked(
                    checkedUsername = "alex_new",
                    validationResult = UsernameValidationResult.CORRECT,
                    isUnchanged = false
                ),
                awaitItem()
            )
            awaitComplete()
        }
    }

    @Test
    fun `SaveProfileClick maps repository UpdateProfileResponse states`() = runTest {
        val mockUser: FirebaseUser = mockk { every { uid } returns "uid-1" }
        every { authRepository.currentUser } returns mockUser
        every {
            userRepository.updateUserProfile(
                uid = "uid-1",
                oldUsername = "alex",
                newUsername = "alex_new",
                displayName = "Alex",
                bio = "Hello",
                country = "Romania"
            )
        } returns flowOf(
            UpdateProfileResponse.Loading,
            UpdateProfileResponse.UsernameError(UsernameValidationResult.ALREADY_TAKEN),
            UpdateProfileResponse.CountryRequired,
            UpdateProfileResponse.Error("Save failed"),
            UpdateProfileResponse.Success
        )

        interactor.actionToResult(
            ProfileScreenAction.SaveProfileClick(
                oldUsername = "alex",
                newUsername = "alex_new",
                displayName = "Alex",
                bio = "Hello",
                country = "Romania"
            )
        ).test {
            assertEquals(ProfileScreenResult.Saving, awaitItem())
            assertEquals(
                ProfileScreenResult.SaveUsernameError(UsernameValidationResult.ALREADY_TAKEN),
                awaitItem()
            )
            assertEquals(ProfileScreenResult.SaveCountryError, awaitItem())
            assertEquals(ProfileScreenResult.SaveError("Save failed"), awaitItem())
            assertEquals(ProfileScreenResult.SaveSuccess, awaitItem())
            awaitComplete()
        }
    }

    @Test
    fun `SettingsClick navigates to Settings destination`() = runTest {
        interactor.actionToResult(ProfileScreenAction.SettingsClick).test {
            awaitComplete()
        }

        coVerify(exactly = 1) { navigationManager.navigate(LogeOnDestinations.Settings) }
    }
}