package com.sapphyx.logeon.test.viewModelImpl.settings

import android.content.Context
import app.cash.turbine.test
import com.sapphyx.logeon.data.model.UserProfile
import com.sapphyx.logeon.data.repository.AccountSecurityResponse
import com.sapphyx.logeon.data.repository.AppThemeMode
import com.sapphyx.logeon.data.repository.AuthenticationRepository
import com.sapphyx.logeon.data.repository.NightLifeRepository
import com.sapphyx.logeon.data.repository.ThemeRepository
import com.sapphyx.logeon.data.repository.UserProfileState
import com.sapphyx.logeon.data.repository.UserRepository
import com.sapphyx.logeon.data.repository.VideoRepository
import com.sapphyx.logeon.data.repository.util.authentication.PasswordValidationResult
import com.sapphyx.logeon.viewModelImpl.settings.SettingsScreenAction
import com.sapphyx.logeon.viewModelImpl.settings.SettingsScreenInteractor
import com.sapphyx.logeon.viewModelImpl.settings.SettingsScreenResult
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.runs
import io.mockk.slot
import io.mockk.verify
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

class SettingsScreenInteractorTest {

    private lateinit var themeRepository: ThemeRepository
    private lateinit var authRepository: AuthenticationRepository
    private lateinit var userRepository: UserRepository
    private lateinit var videoRepository: VideoRepository
    private lateinit var nightlifeRepository: NightLifeRepository
    private lateinit var interactor: SettingsScreenInteractor

    @Before
    fun setUp() {
        themeRepository = mockk(relaxed = true)
        authRepository = mockk(relaxed = true)
        userRepository = mockk(relaxed = true)
        videoRepository = mockk(relaxed = true)
        nightlifeRepository = mockk(relaxed = true)
        every { userRepository.getCachedUserProfile(any()) } returns null
        interactor = SettingsScreenInteractor(
            themeRepository = themeRepository,
            authRepository = authRepository,
            userRepository = userRepository,
            videoRepository = videoRepository,
            nightlifeRepository = nightlifeRepository
        )
    }

    @Test
    fun `initResults emits ProviderInfoLoaded and maps themeMode flow to ThemeUpdated`() = runTest {
        val themeModeFlow = MutableStateFlow(AppThemeMode.SYSTEM)
        every { authRepository.hasPasswordProvider } returns false
        every { themeRepository.themeMode } returns themeModeFlow

        interactor.initResults().test {
            val initialItems = listOf(awaitItem(), awaitItem()).toSet()
            assertEquals(
                setOf(
                    SettingsScreenResult.ProviderInfoLoaded(hasPasswordProvider = false),
                    SettingsScreenResult.ThemeUpdated(AppThemeMode.SYSTEM)
                ),
                initialItems
            )

            themeModeFlow.value = AppThemeMode.DARK
            assertEquals(SettingsScreenResult.ThemeUpdated(AppThemeMode.DARK), awaitItem())
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `BackClick emits SettingsScreenResult NavigateBack`() = runTest {
        interactor.actionToResult(SettingsScreenAction.BackClick).test {
            assertEquals(SettingsScreenResult.NavigateBack, awaitItem())
            awaitComplete()
        }
    }

    @Test
    fun `SelectTheme updates themeRepository and emits ThemeUpdated`() = runTest {
        interactor.actionToResult(SettingsScreenAction.SelectTheme(AppThemeMode.LIGHT)).test {
            assertEquals(SettingsScreenResult.ThemeUpdated(AppThemeMode.LIGHT), awaitItem())
            awaitComplete()
        }

        verify(exactly = 1) { themeRepository.setThemeMode(AppThemeMode.LIGHT) }
    }

    @Test
    fun `simple dialog and input actions map to expected results`() = runTest {
        interactor.actionToResult(SettingsScreenAction.OpenChangePasswordDialog).test {
            assertEquals(SettingsScreenResult.ChangePasswordDialogOpened, awaitItem())
            awaitComplete()
        }

        interactor.actionToResult(SettingsScreenAction.DismissChangePasswordDialog).test {
            assertEquals(SettingsScreenResult.ChangePasswordDialogDismissed, awaitItem())
            awaitComplete()
        }

        interactor.actionToResult(SettingsScreenAction.CurrentPasswordChanged("old")).test {
            assertEquals(SettingsScreenResult.CurrentPasswordUpdated("old"), awaitItem())
            awaitComplete()
        }

        interactor.actionToResult(SettingsScreenAction.NewPasswordChanged("new")).test {
            assertEquals(SettingsScreenResult.NewPasswordUpdated("new"), awaitItem())
            awaitComplete()
        }

        interactor.actionToResult(SettingsScreenAction.ConfirmNewPasswordChanged("confirm")).test {
            assertEquals(SettingsScreenResult.ConfirmNewPasswordUpdated("confirm"), awaitItem())
            awaitComplete()
        }

        interactor.actionToResult(SettingsScreenAction.OpenDeleteAccountDialog).test {
            assertEquals(SettingsScreenResult.DeleteAccountDialogOpened, awaitItem())
            awaitComplete()
        }

        interactor.actionToResult(SettingsScreenAction.DismissDeleteAccountDialog).test {
            assertEquals(SettingsScreenResult.DeleteAccountDialogDismissed, awaitItem())
            awaitComplete()
        }

        interactor.actionToResult(SettingsScreenAction.DeletePasswordChanged("del")).test {
            assertEquals(SettingsScreenResult.DeletePasswordUpdated("del"), awaitItem())
            awaitComplete()
        }
    }

    @Test
    fun `ConfirmChangePasswordClick maps all AccountSecurityResponse states`() = runTest {
        val action = SettingsScreenAction.ConfirmChangePasswordClick(
            currentPassword = "old",
            newPassword = "new",
            confirmNewPassword = "confirm"
        )
        every {
            authRepository.changePassword(
                currentPassword = "old",
                newPassword = "new",
                confirmNewPassword = "confirm"
            )
        } returns flowOf(
            AccountSecurityResponse.Loading,
            AccountSecurityResponse.CurrentPasswordEmpty,
            AccountSecurityResponse.NewPasswordError(PasswordValidationResult.TOO_SHORT),
            AccountSecurityResponse.PasswordsDoNotMatch,
            AccountSecurityResponse.Cancelled,
            AccountSecurityResponse.Error("Wrong password"),
            AccountSecurityResponse.Success
        )

        interactor.actionToResult(action).test {
            assertEquals(SettingsScreenResult.SecurityOperationLoading, awaitItem())
            assertEquals(SettingsScreenResult.CurrentPasswordEmptyError, awaitItem())
            assertEquals(
                SettingsScreenResult.NewPasswordError(PasswordValidationResult.TOO_SHORT),
                awaitItem()
            )
            assertEquals(SettingsScreenResult.PasswordsMismatchError, awaitItem())
            assertEquals(SettingsScreenResult.SecurityOperationCancelled, awaitItem())
            assertEquals(SettingsScreenResult.SecurityOperationError("Wrong password"), awaitItem())
            assertEquals(SettingsScreenResult.PasswordChangeSuccess, awaitItem())
            awaitComplete()
        }
    }

    @Test
    fun `ConfirmDeleteAccountClick maps responses and deletes user data with resolved username`() =
        runTest {
            val beforeDeleteSlot = slot<suspend (String) -> Unit>()
            val profile = UserProfile(
                uid = "uid-1",
                username = "alex",
                displayName = "Alex",
                bio = "Bio",
                country = "Romania",
                dateOfBirthMillis = 0L
            )
            every { userRepository.observeUserProfile("uid-1") } returns flowOf(
                UserProfileState.Loading,
                UserProfileState.Success(profile)
            )
            coEvery { userRepository.deleteUserData(uid = "uid-1", username = "alex") } just runs
            coEvery { videoRepository.deleteAllUserShorts(uid = "uid-1") } just runs

            every {
                authRepository.deleteAccount(
                    currentPassword = "secret",
                    onBeforeAuthDelete = capture(beforeDeleteSlot)
                )
            } returns flowOf(
                AccountSecurityResponse.Loading,
                AccountSecurityResponse.CurrentPasswordEmpty,
                AccountSecurityResponse.Cancelled,
                AccountSecurityResponse.Error("Invalid password"),
                AccountSecurityResponse.PasswordsDoNotMatch,
                AccountSecurityResponse.Success
            )

            interactor.actionToResult(SettingsScreenAction.ConfirmDeleteAccountClick("secret"))
                .test {
                    assertEquals(SettingsScreenResult.SecurityOperationLoading, awaitItem())
                    assertEquals(SettingsScreenResult.CurrentPasswordEmptyError, awaitItem())
                    assertEquals(SettingsScreenResult.SecurityOperationCancelled, awaitItem())
                    assertEquals(
                        SettingsScreenResult.SecurityOperationError("Invalid password"),
                        awaitItem()
                    )
                    assertEquals(
                        SettingsScreenResult.SecurityOperationError("Unexpected error"),
                        awaitItem()
                    )
                    assertEquals(SettingsScreenResult.AccountDeleted, awaitItem())
                    awaitComplete()
                }

            beforeDeleteSlot.captured.invoke("uid-1")
            coVerify(exactly = 1) {
                userRepository.deleteUserData(
                    uid = "uid-1",
                    username = "alex"
                )
            }
            coVerify(exactly = 1) {
                videoRepository.deleteAllUserShorts(uid = "uid-1")
            }
            verify(exactly = 1) { nightlifeRepository.clearNightlifeCaches() }
            verify(exactly = 1) { videoRepository.clearSessionCaches() }
            verify(exactly = 1) { userRepository.clearUserCaches() }
        }

    @Test
    fun `ConfirmDeleteAccountClick passes empty username when profile is NotFound`() = runTest {
        val beforeDeleteSlot = slot<suspend (String) -> Unit>()
        every { userRepository.observeUserProfile("uid-1") } returns flowOf(
            UserProfileState.Loading,
            UserProfileState.NotFound
        )
        coEvery { userRepository.deleteUserData(uid = "uid-1", username = "") } just runs
        coEvery { videoRepository.deleteAllUserShorts(uid = "uid-1") } just runs
        every {
            authRepository.deleteAccount(
                currentPassword = "secret",
                onBeforeAuthDelete = capture(beforeDeleteSlot)
            )
        } returns flowOf(AccountSecurityResponse.Success)
        interactor.actionToResult(SettingsScreenAction.ConfirmDeleteAccountClick("secret")).test {
            assertEquals(SettingsScreenResult.AccountDeleted, awaitItem())
            awaitComplete()
        }
        beforeDeleteSlot.captured.invoke("uid-1")
        coVerify(exactly = 1) { userRepository.deleteUserData(uid = "uid-1", username = "") }
        coVerify(exactly = 1) {
            videoRepository.deleteAllUserShorts(uid = "uid-1")
        }
        verify(exactly = 1) { nightlifeRepository.clearNightlifeCaches() }
        verify(exactly = 1) { videoRepository.clearSessionCaches() }
        verify(exactly = 1) { userRepository.clearUserCaches() }
    }

    @Test
    fun `ConfirmDeleteAccountWithGoogleClick maps responses and deletes user data`() = runTest {
        val mockContext: Context = mockk(relaxed = true)
        val beforeDeleteSlot = slot<suspend (String) -> Unit>()
        val profile = UserProfile(
            uid = "uid-google-1",
            username = "alex_g",
            displayName = "Alex G",
            bio = "Bio",
            country = "Romania",
            dateOfBirthMillis = 0L
        )
        every { userRepository.observeUserProfile("uid-google-1") } returns flowOf(
            UserProfileState.Loading,
            UserProfileState.Success(profile)
        )
        coEvery {
            userRepository.deleteUserData(
                uid = "uid-google-1",
                username = "alex_g"
            )
        } just runs
        coEvery { videoRepository.deleteAllUserShorts(uid = "uid-google-1") } just runs
        every {
            authRepository.deleteAccountWithGoogle(
                context = mockContext,
                onBeforeAuthDelete = capture(beforeDeleteSlot)
            )
        } returns flowOf(
            AccountSecurityResponse.Loading,
            AccountSecurityResponse.Cancelled,
            AccountSecurityResponse.Error("Google reauth failed"),
            AccountSecurityResponse.Success
        )
        interactor.actionToResult(
            SettingsScreenAction.ConfirmDeleteAccountWithGoogleClick(mockContext)
        ).test {
            assertEquals(SettingsScreenResult.SecurityOperationLoading, awaitItem())
            assertEquals(SettingsScreenResult.SecurityOperationCancelled, awaitItem())
            assertEquals(
                SettingsScreenResult.SecurityOperationError("Google reauth failed"),
                awaitItem()
            )
            assertEquals(SettingsScreenResult.AccountDeleted, awaitItem())
            awaitComplete()
        }
        beforeDeleteSlot.captured.invoke("uid-google-1")
        coVerify(exactly = 1) {
            userRepository.deleteUserData(
                uid = "uid-google-1",
                username = "alex_g"
            )
        }
        coVerify(exactly = 1) {
            videoRepository.deleteAllUserShorts(uid = "uid-google-1")
        }
        verify(exactly = 1) { nightlifeRepository.clearNightlifeCaches() }
        verify(exactly = 1) { videoRepository.clearSessionCaches() }
        verify(exactly = 1) { userRepository.clearUserCaches() }
    }

    @Test
    fun `SignOutClick clears caches, signs out, and emits SignedOut`() = runTest {
        interactor.actionToResult(SettingsScreenAction.SignOutClick).test {
            assertEquals(SettingsScreenResult.SignedOut, awaitItem())
            awaitComplete()
        }
        verify(exactly = 1) { nightlifeRepository.clearNightlifeCaches() }
        verify(exactly = 1) { videoRepository.clearSessionCaches() }
        verify(exactly = 1) { userRepository.clearUserCaches() }
        verify(exactly = 1) { authRepository.signOut() }
    }
}