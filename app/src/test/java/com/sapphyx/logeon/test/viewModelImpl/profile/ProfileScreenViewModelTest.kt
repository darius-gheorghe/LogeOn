package com.sapphyx.logeon.test.viewModelImpl.profile

import android.net.Uri
import androidx.media3.datasource.cache.CacheDataSource
import app.cash.turbine.test
import com.sapphyx.logeon.data.model.CommentSortOption
import com.sapphyx.logeon.data.model.ShortComment
import com.sapphyx.logeon.data.model.ShortVideo
import com.sapphyx.logeon.data.model.UserProfile
import com.sapphyx.logeon.data.repository.VideoRepository
import com.sapphyx.logeon.data.repository.util.user.BioValidationResult
import com.sapphyx.logeon.data.repository.util.user.UsernameValidationResult
import com.sapphyx.logeon.navigation.LogeOnDestinations
import com.sapphyx.logeon.navigation.NavigationManager
import com.sapphyx.logeon.navigation.ParameterizedDestination
import com.sapphyx.logeon.ui.composable.components.ProfileMediaTab
import com.sapphyx.logeon.ui.model.ProfileShortItem
import com.sapphyx.logeon.viewModelImpl.profile.ProfileScreenAction
import com.sapphyx.logeon.viewModelImpl.profile.ProfileScreenEffect
import com.sapphyx.logeon.viewModelImpl.profile.ProfileScreenInteractor
import com.sapphyx.logeon.viewModelImpl.profile.ProfileScreenResult
import com.sapphyx.logeon.viewModelImpl.profile.ProfileScreenState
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
import org.junit.Assert.assertSame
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
            every { createInitialState() } returns ProfileScreenState()
            every { initResults() } returns initFlow
        }
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `initResults loads profile, age, cache factory, currentUid, user shorts, and reposts into state`() =
        runTest {
            val cacheFactory: CacheDataSource.Factory = mockk(relaxed = true)
            val short1 = ShortVideo(shortId = "s1", authorUid = "uid-1", durationMs = 12_000L)
            val repost1 = ShortVideo(shortId = "r1", authorUid = "uid-2", durationMs = 18_000L)
            val shortItems =
                listOf(ProfileShortItem(shortVideo = short1, formattedDuration = "0:12"))
            val repostItems =
                listOf(ProfileShortItem(shortVideo = repost1, formattedDuration = "0:18"))

            every { interactor.initResults() } returns flowOf(
                ProfileScreenResult.VideoCacheReady(cacheFactory),
                ProfileScreenResult.CurrentUserReady("uid-1"),
                ProfileScreenResult.ShortsLoading,
                ProfileScreenResult.RepostsLoading,
                ProfileScreenResult.ProfileLoaded(profile = sampleProfile, age = 26),
                ProfileScreenResult.ShortsLoaded(
                    shortItems = shortItems,
                    likedShortIds = setOf("s1"),
                    repostedShortIds = setOf("s1")
                ),
                ProfileScreenResult.RepostsLoaded(
                    repostItems = repostItems,
                    likedShortIds = emptySet(),
                    repostedShortIds = setOf("r1")
                )
            )

            val viewModel = ProfileScreenViewModel(navigationManager, interactor)
            testDispatcher.scheduler.advanceUntilIdle()

            val state = viewModel.uiState.value
            assertSame(cacheFactory, state.cacheDataSourceFactory)
            assertEquals("uid-1", state.currentUid)
            assertFalse(state.isLoading)
            assertEquals(sampleProfile, state.profile)
            assertEquals(26, state.age)
            assertNull(state.loadError)
            assertFalse(state.isShortsLoading)
            assertNull(state.shortsLoadError)
            assertEquals(shortItems, state.userShorts)
            assertFalse(state.isRepostsLoading)
            assertNull(state.repostsLoadError)
            assertEquals(repostItems, state.repostedShorts)
            assertEquals(setOf("s1"), state.likedShortIds)
            assertEquals(setOf("s1", "r1"), state.repostedShortIds)
        }

    @Test
    fun `initResults ShortsLoadError and RepostsLoadError set error states and stop loading`() =
        runTest {
            val viewModel = ProfileScreenViewModel(navigationManager, interactor)
            initFlow.emit(ProfileScreenResult.ShortsLoading)
            initFlow.emit(ProfileScreenResult.ShortsLoadError("Failed to load shorts"))
            initFlow.emit(ProfileScreenResult.RepostsLoading)
            initFlow.emit(ProfileScreenResult.RepostsLoadError("Failed to load reposts"))
            testDispatcher.scheduler.advanceUntilIdle()

            val state = viewModel.uiState.value
            assertFalse(state.isShortsLoading)
            assertEquals("Failed to load shorts", state.shortsLoadError)
            assertFalse(state.isRepostsLoading)
            assertEquals("Failed to load reposts", state.repostsLoadError)
        }

    @Test
    fun `ShortClicked opens player, ShortsLoaded syncs activeShort, and CloseShortPlayerClick closes player`() =
        runTest {
            val short1 = ShortVideo(shortId = "s1", authorUid = "uid-1", caption = "First")
            val updatedShort1 = ShortVideo(shortId = "s1", authorUid = "uid-1", caption = "Updated")

            val viewModel = ProfileScreenViewModel(navigationManager, interactor)
            testDispatcher.scheduler.advanceUntilIdle()

            every { interactor.actionToResult(ProfileScreenAction.ShortClicked(short1)) } returns
                    flowOf(ProfileScreenResult.OpenShortPlayer(short1))
            every { interactor.actionToResult(ProfileScreenAction.CloseShortPlayerClick) } returns
                    flowOf(ProfileScreenResult.CloseShortPlayer)

            viewModel.processUiAction(ProfileScreenAction.ShortClicked(short1))
            testDispatcher.scheduler.advanceUntilIdle()
            assertEquals(short1, viewModel.uiState.value.activeShort)

            initFlow.emit(
                ProfileScreenResult.ShortsLoaded(
                    listOf(ProfileShortItem(shortVideo = updatedShort1, formattedDuration = "0:10"))
                )
            )
            testDispatcher.scheduler.advanceUntilIdle()
            assertEquals(updatedShort1, viewModel.uiState.value.activeShort)

            initFlow.emit(ProfileScreenResult.ShortsLoaded(emptyList()))
            testDispatcher.scheduler.advanceUntilIdle()
            assertNull(viewModel.uiState.value.activeShort)

            viewModel.processUiAction(ProfileScreenAction.ShortClicked(short1))
            testDispatcher.scheduler.advanceUntilIdle()
            assertEquals(short1, viewModel.uiState.value.activeShort)

            viewModel.processUiAction(ProfileScreenAction.CloseShortPlayerClick)
            testDispatcher.scheduler.advanceUntilIdle()
            assertNull(viewModel.uiState.value.activeShort)
            assertFalse(viewModel.uiState.value.isDeletingShort)
        }

    @Test
    fun `SelectMediaTab, ShortLongClicked, and DismissShortPreviewClick update tab and preview state`() =
        runTest {
            val short1 = ShortVideo(shortId = "s1", authorUid = "uid-1")
            val viewModel = ProfileScreenViewModel(navigationManager, interactor)
            testDispatcher.scheduler.advanceUntilIdle()

            every {
                interactor.actionToResult(ProfileScreenAction.SelectMediaTab(ProfileMediaTab.REPOSTS))
            } returns flowOf(ProfileScreenResult.MediaTabSelected(ProfileMediaTab.REPOSTS))
            every { interactor.actionToResult(ProfileScreenAction.ShortLongClicked(short1)) } returns
                    flowOf(ProfileScreenResult.OpenShortPreview(short1))
            every { interactor.actionToResult(ProfileScreenAction.DismissShortPreviewClick) } returns
                    flowOf(ProfileScreenResult.CloseShortPreview)

            viewModel.processUiAction(ProfileScreenAction.SelectMediaTab(ProfileMediaTab.REPOSTS))
            testDispatcher.scheduler.advanceUntilIdle()
            assertEquals(ProfileMediaTab.REPOSTS, viewModel.uiState.value.selectedMediaTab)

            viewModel.processUiAction(ProfileScreenAction.ShortLongClicked(short1))
            testDispatcher.scheduler.advanceUntilIdle()
            assertEquals(short1, viewModel.uiState.value.previewShort)

            viewModel.processUiAction(ProfileScreenAction.DismissShortPreviewClick)
            testDispatcher.scheduler.advanceUntilIdle()
            assertNull(viewModel.uiState.value.previewShort)
        }

    @Test
    fun `DeleteShortClick success closes player and emits ShowShortDeletedMessage effect`() =
        runTest {
            val short1 = ShortVideo(shortId = "s1", authorUid = "uid-1")
            val viewModel = ProfileScreenViewModel(navigationManager, interactor)
            testDispatcher.scheduler.advanceUntilIdle()
            every { interactor.actionToResult(ProfileScreenAction.ShortClicked(short1)) } returns
                    flowOf(ProfileScreenResult.OpenShortPlayer(short1))
            every { interactor.actionToResult(ProfileScreenAction.DeleteShortClick("s1")) } returns
                    flowOf(
                        ProfileScreenResult.DeletingShort,
                        ProfileScreenResult.DeleteShortSuccess
                    )
            viewModel.processUiAction(ProfileScreenAction.ShortClicked(short1))
            testDispatcher.scheduler.advanceUntilIdle()
            viewModel.uiEffect.test {
                viewModel.processUiAction(ProfileScreenAction.DeleteShortClick("s1"))
                testDispatcher.scheduler.advanceUntilIdle()
                assertEquals(ProfileScreenEffect.ShowShortDeletedMessage, awaitItem())
            }
            assertFalse(viewModel.uiState.value.isDeletingShort)
            assertNull(viewModel.uiState.value.activeShort)
        }

    @Test
    fun `DeleteShortClick error resets isDeletingShort and emits ShowErrorMessage effect`() =
        runTest {
            val short1 = ShortVideo(shortId = "s1", authorUid = "uid-1")
            val viewModel = ProfileScreenViewModel(navigationManager, interactor)
            testDispatcher.scheduler.advanceUntilIdle()
            every { interactor.actionToResult(ProfileScreenAction.ShortClicked(short1)) } returns
                    flowOf(ProfileScreenResult.OpenShortPlayer(short1))
            every { interactor.actionToResult(ProfileScreenAction.DeleteShortClick("s1")) } returns
                    flowOf(
                        ProfileScreenResult.DeletingShort,
                        ProfileScreenResult.DeleteShortError("Permission denied")
                    )
            viewModel.processUiAction(ProfileScreenAction.ShortClicked(short1))
            testDispatcher.scheduler.advanceUntilIdle()
            viewModel.uiEffect.test {
                viewModel.processUiAction(ProfileScreenAction.DeleteShortClick("s1"))
                testDispatcher.scheduler.advanceUntilIdle()
                assertEquals(
                    ProfileScreenEffect.ShowErrorMessage("Permission denied"),
                    awaitItem()
                )
            }
            assertFalse(viewModel.uiState.value.isDeletingShort)
            assertEquals(short1, viewModel.uiState.value.activeShort)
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
    fun `EditClick uses empty strings when profile displayName and bio are null`() = runTest {
        val nullFieldsProfile = UserProfile(
            uid = "uid-1",
            username = "alex",
            displayName = null,
            bio = null,
            country = "Romania"
        )
        every { interactor.initResults() } returns flowOf(
            ProfileScreenResult.ProfileLoaded(profile = nullFieldsProfile, age = null)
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
        assertEquals("", state.editDisplayName)
        assertEquals("", state.editBio)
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
    fun `SaveProfileClick error variants update state without emitting effect`() = runTest {
        val viewModel = ProfileScreenViewModel(navigationManager, interactor)
        testDispatcher.scheduler.advanceUntilIdle()
        val effects = mutableListOf<ProfileScreenEffect>()
        val collectJob = launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.uiEffect.toList(effects)
        }
        val saveAction = ProfileScreenAction.SaveProfileClick(
            oldUsername = "alex",
            newUsername = "taken",
            displayName = "Alex",
            bio = "Too long",
            country = ""
        )
        every { interactor.actionToResult(saveAction) } returns flowOf(
            ProfileScreenResult.Saving,
            ProfileScreenResult.SaveUsernameError(UsernameValidationResult.ALREADY_TAKEN),
            ProfileScreenResult.SaveBioError(BioValidationResult.TOO_LONG),
            ProfileScreenResult.SaveCountryError,
            ProfileScreenResult.SaveError("Network down")
        )
        viewModel.processUiAction(saveAction)
        testDispatcher.scheduler.advanceUntilIdle()
        val state = viewModel.uiState.value
        assertFalse(state.isSaving)
        assertEquals(UsernameValidationResult.ALREADY_TAKEN, state.usernameError)
        assertFalse(state.isUsernameAvailable)
        assertEquals(BioValidationResult.TOO_LONG, state.bioError)
        assertTrue(state.countryError)
        assertEquals("Network down", state.saveError)
        assertTrue(effects.isEmpty())
        collectJob.cancel()
    }

    @Test
    fun `DisplayNameChanged BioChanged and CountrySelected update edit fields`() = runTest {
        val viewModel = ProfileScreenViewModel(navigationManager, interactor)
        testDispatcher.scheduler.advanceUntilIdle()
        every { interactor.actionToResult(ProfileScreenAction.DisplayNameChanged("Alex2")) } returns flowOf(
            ProfileScreenResult.EditDisplayNameUpdated("Alex2")
        )
        every { interactor.actionToResult(ProfileScreenAction.BioChanged("New Bio")) } returns flowOf(
            ProfileScreenResult.EditBioUpdated("New Bio", bioError = BioValidationResult.TOO_LONG)
        )
        every { interactor.actionToResult(ProfileScreenAction.CountrySelected("France")) } returns flowOf(
            ProfileScreenResult.EditCountryUpdated("France")
        )
        viewModel.processUiAction(ProfileScreenAction.DisplayNameChanged("Alex2"))
        viewModel.processUiAction(ProfileScreenAction.BioChanged("New Bio"))
        viewModel.processUiAction(ProfileScreenAction.CountrySelected("France"))
        testDispatcher.scheduler.advanceUntilIdle()
        val state = viewModel.uiState.value
        assertEquals("Alex2", state.editDisplayName)
        assertEquals("New Bio", state.editBio)
        assertEquals(BioValidationResult.TOO_LONG, state.bioError)
        assertEquals("France", state.editCountry)
        assertFalse(state.countryError)
    }

    @Test
    fun `SettingsClick navigates to Settings destination`() = runTest {
        val viewModel = ProfileScreenViewModel(navigationManager, interactor)
        testDispatcher.scheduler.advanceUntilIdle()
        every { interactor.actionToResult(ProfileScreenAction.SettingsClick) } returns flowOf(
            ProfileScreenResult.NavigateToSettings
        )
        viewModel.processUiAction(ProfileScreenAction.SettingsClick)
        testDispatcher.scheduler.advanceUntilIdle()
        verify(exactly = 1) { navigationManager.navigate(LogeOnDestinations.Settings) }
    }

    @Test
    fun `ToggleLikeClick and ToggleRepostClick update sets and clamp counts across shorts, reposts, activeShort, and previewShort`() =
        runTest {
            val short1 =
                ShortVideo(shortId = "s1", authorUid = "uid-1", likeCount = 0L, repostCount = 2L)
            val short2 =
                ShortVideo(shortId = "s2", authorUid = "uid-1", likeCount = 5L, repostCount = 1L)
            val items = listOf(
                ProfileShortItem(short1, "0:10"),
                ProfileShortItem(short2, "0:15")
            )
            every { interactor.initResults() } returns flowOf(
                ProfileScreenResult.ShortsLoaded(
                    shortItems = items,
                    likedShortIds = setOf("s2"),
                    repostedShortIds = setOf("s1")
                ),
                ProfileScreenResult.RepostsLoaded(
                    repostItems = listOf(ProfileShortItem(short1, "0:10")),
                    likedShortIds = setOf("s2"),
                    repostedShortIds = setOf("s1")
                )
            )
            val viewModel = ProfileScreenViewModel(navigationManager, interactor)
            testDispatcher.scheduler.advanceUntilIdle()

            every { interactor.actionToResult(ProfileScreenAction.ShortClicked(short1)) } returns
                    flowOf(ProfileScreenResult.OpenShortPlayer(short1))
            every { interactor.actionToResult(ProfileScreenAction.ShortLongClicked(short1)) } returns
                    flowOf(ProfileScreenResult.OpenShortPreview(short1))

            val likeAction = ProfileScreenAction.ToggleLikeClick(short1, currentlyLiked = false)
            every { interactor.actionToResult(likeAction) } returns flowOf(
                ProfileScreenResult.LikeUpdated(shortId = "s1", isLiked = true, deltaCount = 1L)
            )
            val unlikeAction = ProfileScreenAction.ToggleLikeClick(short1, currentlyLiked = true)
            every { interactor.actionToResult(unlikeAction) } returns flowOf(
                ProfileScreenResult.LikeUpdated(shortId = "s1", isLiked = false, deltaCount = -10L)
            )

            val unrepostAction =
                ProfileScreenAction.ToggleRepostClick(short1, currentlyReposted = true)
            every { interactor.actionToResult(unrepostAction) } returns flowOf(
                ProfileScreenResult.RepostUpdated(
                    shortId = "s1",
                    isReposted = false,
                    deltaCount = -5L
                )
            )

            viewModel.processUiAction(ProfileScreenAction.ShortClicked(short1))
            viewModel.processUiAction(ProfileScreenAction.ShortLongClicked(short1))
            testDispatcher.scheduler.advanceUntilIdle()

            viewModel.processUiAction(likeAction)
            testDispatcher.scheduler.advanceUntilIdle()
            assertEquals(setOf("s2", "s1"), viewModel.uiState.value.likedShortIds)
            assertEquals(1L, viewModel.uiState.value.userShorts[0].shortVideo.likeCount)
            assertEquals(1L, viewModel.uiState.value.repostedShorts[0].shortVideo.likeCount)
            assertEquals(1L, viewModel.uiState.value.activeShort?.likeCount)
            assertEquals(1L, viewModel.uiState.value.previewShort?.likeCount)

            viewModel.processUiAction(unlikeAction)
            testDispatcher.scheduler.advanceUntilIdle()
            assertEquals(setOf("s2"), viewModel.uiState.value.likedShortIds)
            assertEquals(0L, viewModel.uiState.value.userShorts[0].shortVideo.likeCount)
            assertEquals(0L, viewModel.uiState.value.activeShort?.likeCount)

            viewModel.processUiAction(unrepostAction)
            testDispatcher.scheduler.advanceUntilIdle()
            assertFalse("s1" in viewModel.uiState.value.repostedShortIds)
            assertEquals(0L, viewModel.uiState.value.userShorts[0].shortVideo.repostCount)
            assertEquals(0L, viewModel.uiState.value.repostedShorts[0].shortVideo.repostCount)
            assertEquals(0L, viewModel.uiState.value.activeShort?.repostCount)
            assertEquals(0L, viewModel.uiState.value.previewShort?.repostCount)
        }

    @Test
    fun `LoadMoreShorts and LoadMoreReposts append deduplicated items and update pagination flags`() =
        runTest {
            val s1 = ShortVideo(shortId = "s1", authorUid = "uid-1", createdAt = 1_000L)
            val s2 = ShortVideo(shortId = "s2", authorUid = "uid-1", createdAt = 900L)
            val r1 = ShortVideo(shortId = "r1", authorUid = "uid-2", createdAt = 800L)
            val r2 = ShortVideo(shortId = "r2", authorUid = "uid-2", createdAt = 700L)

            val viewModel = ProfileScreenViewModel(navigationManager, interactor)
            initFlow.emit(ProfileScreenResult.ShortsLoaded(listOf(ProfileShortItem(s1, "0:10"))))
            initFlow.emit(ProfileScreenResult.RepostsLoaded(listOf(ProfileShortItem(r1, "0:12"))))
            testDispatcher.scheduler.advanceUntilIdle()

            val loadMoreShortsAction = ProfileScreenAction.LoadMoreShorts(lastCreatedAt = 1_000L)
            every { interactor.actionToResult(loadMoreShortsAction) } returns flowOf(
                ProfileScreenResult.ShortsLoadingMore,
                ProfileScreenResult.ShortsPageLoaded(
                    newShortItems = listOf(
                        ProfileShortItem(s1, "0:10"),
                        ProfileShortItem(s2, "0:15")
                    ),
                    likedShortIds = setOf("s2"),
                    repostedShortIds = emptySet(),
                    hasMore = false
                )
            )
            viewModel.processUiAction(loadMoreShortsAction)
            testDispatcher.scheduler.advanceUntilIdle()
            assertFalse(viewModel.uiState.value.isLoadingMoreShorts)
            assertFalse(viewModel.uiState.value.hasMoreShorts)
            assertEquals(
                listOf("s1", "s2"),
                viewModel.uiState.value.userShorts.map { it.shortVideo.shortId }
            )
            assertTrue("s2" in viewModel.uiState.value.likedShortIds)

            val loadMoreRepostsAction = ProfileScreenAction.LoadMoreReposts(lastRepostedAt = 800L)
            every { interactor.actionToResult(loadMoreRepostsAction) } returns flowOf(
                ProfileScreenResult.RepostsLoadingMore,
                ProfileScreenResult.RepostsPageLoaded(
                    newRepostItems = listOf(
                        ProfileShortItem(r1, "0:12"),
                        ProfileShortItem(r2, "0:20")
                    ),
                    likedShortIds = emptySet(),
                    repostedShortIds = setOf("r2"),
                    lastRepostedAt = 700L,
                    hasMore = false
                )
            )
            viewModel.processUiAction(loadMoreRepostsAction)
            testDispatcher.scheduler.advanceUntilIdle()
            assertFalse(viewModel.uiState.value.isLoadingMoreReposts)
            assertFalse(viewModel.uiState.value.hasMoreReposts)
            assertEquals(
                listOf("r1", "r2"),
                viewModel.uiState.value.repostedShorts.map { it.shortVideo.shortId }
            )
            assertTrue("r2" in viewModel.uiState.value.repostedShortIds)
        }

    @Test
    fun `Comments flow updates sheet state, sort options, resets input on submit, and emits error effect`() =
        runTest {
            val short1 = ShortVideo(shortId = "s1", authorUid = "uid-1", commentCount = 2L)
            val short2 = ShortVideo(shortId = "s2", authorUid = "uid-1", commentCount = 1L)
            val items = listOf(
                ProfileShortItem(short1, "0:10"),
                ProfileShortItem(short2, "0:15")
            )
            val olderPopular = ShortComment(
                commentId = "c1",
                shortId = "s1",
                text = "Nice!",
                likeCount = 10L,
                createdAt = 1_000L
            )
            val newerLessPopular = ShortComment(
                commentId = "c3",
                shortId = "s1",
                text = "Fresh!",
                likeCount = 1L,
                createdAt = 5_000L
            )
            val createdTop = ShortComment(commentId = "c2", shortId = "s1", text = "Great!")
            val viewModel = ProfileScreenViewModel(navigationManager, interactor)
            initFlow.emit(ProfileScreenResult.ShortsLoaded(items))
            testDispatcher.scheduler.advanceUntilIdle()
            every { interactor.actionToResult(ProfileScreenAction.ShortClicked(short1)) } returns
                    flowOf(ProfileScreenResult.OpenShortPlayer(short1))
            every { interactor.actionToResult(ProfileScreenAction.OpenCommentsClick(short1)) } returns
                    flowOf(ProfileScreenResult.CommentsSheetOpened(short1))
            every {
                interactor.actionToResult(
                    ProfileScreenAction.ChangeCommentSortOption(CommentSortOption.NEWEST)
                )
            } returns flowOf(ProfileScreenResult.CommentSortOptionChanged(CommentSortOption.NEWEST))
            every { interactor.actionToResult(ProfileScreenAction.CommentInputChanged("Great!")) } returns
                    flowOf(ProfileScreenResult.CommentInputUpdated("Great!"))
            val submitSuccess = ProfileScreenAction.SubmitCommentClick(short1, "Great!")
            every { interactor.actionToResult(submitSuccess) } returns flowOf(
                ProfileScreenResult.CommentSubmitting,
                ProfileScreenResult.CommentSubmitted("s1", createdTop)
            )
            val submitFail = ProfileScreenAction.SubmitCommentClick(short1, "Fail")
            every { interactor.actionToResult(submitFail) } returns flowOf(
                ProfileScreenResult.CommentSubmitting,
                ProfileScreenResult.CommentSubmitError("Unable to post comment.")
            )
            every { interactor.actionToResult(ProfileScreenAction.DismissCommentsClick) } returns
                    flowOf(ProfileScreenResult.CommentsSheetDismissed)
            viewModel.processUiAction(ProfileScreenAction.ShortClicked(short1))
            viewModel.processUiAction(ProfileScreenAction.OpenCommentsClick(short1))
            testDispatcher.scheduler.advanceUntilIdle()
            assertTrue(viewModel.uiState.value.isCommentsSheetOpen)
            assertTrue(viewModel.uiState.value.isCommentsLoading)
            assertEquals(2L, viewModel.uiState.value.commentsSheetBaseCount)
            assertEquals(CommentSortOption.MOST_POPULAR, viewModel.uiState.value.commentSortOption)
            initFlow.emit(
                ProfileScreenResult.CommentsUpdated(
                    comments = listOf(olderPopular, newerLessPopular),
                    likedCommentIds = setOf("c1")
                )
            )
            testDispatcher.scheduler.advanceUntilIdle()
            assertFalse(viewModel.uiState.value.isCommentsLoading)
            assertEquals(listOf(olderPopular, newerLessPopular), viewModel.uiState.value.comments)
            assertEquals(setOf("c1"), viewModel.uiState.value.likedCommentIds)
            // Sort change pre-sorts existing comments without entering loading state
            viewModel.processUiAction(
                ProfileScreenAction.ChangeCommentSortOption(CommentSortOption.NEWEST)
            )
            testDispatcher.scheduler.advanceUntilIdle()
            assertEquals(CommentSortOption.NEWEST, viewModel.uiState.value.commentSortOption)
            assertFalse(viewModel.uiState.value.isCommentsLoading)
            assertEquals(listOf(newerLessPopular, olderPopular), viewModel.uiState.value.comments)
            viewModel.processUiAction(ProfileScreenAction.CommentInputChanged("Great!"))
            viewModel.processUiAction(submitSuccess)
            testDispatcher.scheduler.advanceUntilIdle()
            assertFalse(viewModel.uiState.value.isSubmittingComment)
            assertEquals("", viewModel.uiState.value.commentInput)
            assertEquals(3L, viewModel.uiState.value.commentsSheetBaseCount)
            assertEquals(3L, viewModel.uiState.value.userShorts[0].shortVideo.commentCount)
            assertEquals(1L, viewModel.uiState.value.userShorts[1].shortVideo.commentCount)
            assertEquals(3L, viewModel.uiState.value.activeShort?.commentCount)
            viewModel.uiEffect.test {
                viewModel.processUiAction(submitFail)
                testDispatcher.scheduler.advanceUntilIdle()
                assertEquals(
                    ProfileScreenEffect.ShowErrorMessage("Unable to post comment."),
                    awaitItem()
                )
            }
            assertFalse(viewModel.uiState.value.isSubmittingComment)
            viewModel.processUiAction(ProfileScreenAction.DismissCommentsClick)
            testDispatcher.scheduler.advanceUntilIdle()
            assertFalse(viewModel.uiState.value.isCommentsSheetOpen)
            assertEquals(emptyList<ShortComment>(), viewModel.uiState.value.comments)
            assertEquals(emptySet<String>(), viewModel.uiState.value.likedCommentIds)
        }

    @Test
    fun `Comment likes, replies expansion, load more replies, reply submission, and comment deletion update state cleanly`() =
        runTest {
            val short1 = ShortVideo(shortId = "s1", authorUid = "uid-1", commentCount = 5L)
            val parentComment = ShortComment(
                commentId = "c1",
                shortId = "s1",
                likeCount = 2L,
                replyCount = 2L
            )
            val replyComment = ShortComment(
                commentId = "r1",
                shortId = "s1",
                parentCommentId = "c1",
                likeCount = 0L,
                createdAt = 100L
            )
            val pagedReply = ShortComment(
                commentId = "r_page",
                shortId = "s1",
                parentCommentId = "c1",
                likeCount = 0L,
                createdAt = 200L
            )
            val newReply = ShortComment(
                commentId = "r2",
                shortId = "s1",
                parentCommentId = "c1",
                text = "New reply"
            )
            val viewModel = ProfileScreenViewModel(navigationManager, interactor)
            initFlow.emit(
                ProfileScreenResult.ShortsLoaded(listOf(ProfileShortItem(short1, "0:10")))
            )
            testDispatcher.scheduler.advanceUntilIdle()
            every { interactor.actionToResult(ProfileScreenAction.ShortClicked(short1)) } returns
                    flowOf(ProfileScreenResult.OpenShortPlayer(short1))
            every { interactor.actionToResult(ProfileScreenAction.OpenCommentsClick(short1)) } returns
                    flowOf(ProfileScreenResult.CommentsSheetOpened(short1))
            every {
                interactor.actionToResult(
                    ProfileScreenAction.ToggleCommentLikeClick("s1", parentComment, false)
                )
            } returns flowOf(
                ProfileScreenResult.CommentLikeUpdated(
                    commentId = "c1",
                    parentCommentId = null,
                    isLiked = true,
                    deltaCount = 1L
                )
            )
            every {
                interactor.actionToResult(
                    ProfileScreenAction.ToggleRepliesExpandedClick("s1", "c1", false)
                )
            } returns flowOf(
                ProfileScreenResult.CommentRepliesLoading("c1"),
                ProfileScreenResult.CommentRepliesLoaded(
                    parentCommentId = "c1",
                    replies = listOf(replyComment),
                    likedCommentIds = setOf("r1"),
                    hasMore = true
                )
            )
            every {
                interactor.actionToResult(
                    ProfileScreenAction.LoadMoreRepliesClick("s1", "c1", 100L)
                )
            } returns flowOf(
                ProfileScreenResult.CommentRepliesLoadingMore("c1"),
                ProfileScreenResult.CommentRepliesPageLoaded(
                    parentCommentId = "c1",
                    newReplies = listOf(replyComment, pagedReply),
                    likedCommentIds = setOf("r_page"),
                    hasMore = false
                )
            )
            every {
                interactor.actionToResult(ProfileScreenAction.ReplyToCommentClick(parentComment))
            } returns flowOf(ProfileScreenResult.ReplyingToCommentChanged(parentComment))
            every {
                interactor.actionToResult(
                    ProfileScreenAction.SubmitCommentClick(short1, "New reply", parentComment)
                )
            } returns flowOf(
                ProfileScreenResult.CommentSubmitting,
                ProfileScreenResult.CommentSubmitted("s1", newReply)
            )
            every {
                interactor.actionToResult(ProfileScreenAction.RequestDeleteCommentClick(newReply))
            } returns flowOf(ProfileScreenResult.DeleteCommentConfirmationRequested(newReply))
            every {
                interactor.actionToResult(
                    ProfileScreenAction.ConfirmDeleteCommentClick("s1", newReply)
                )
            } returns flowOf(
                ProfileScreenResult.CommentDeleting("r2"),
                ProfileScreenResult.CommentDeleted("s1", newReply, deletedCount = 1)
            )
            viewModel.processUiAction(ProfileScreenAction.ShortClicked(short1))
            viewModel.processUiAction(ProfileScreenAction.OpenCommentsClick(short1))
            testDispatcher.scheduler.advanceUntilIdle()
            initFlow.emit(ProfileScreenResult.CommentsUpdated(listOf(parentComment)))
            testDispatcher.scheduler.advanceUntilIdle()
            // 1. Like parent comment
            viewModel.processUiAction(
                ProfileScreenAction.ToggleCommentLikeClick("s1", parentComment, false)
            )
            testDispatcher.scheduler.advanceUntilIdle()
            assertEquals(setOf("c1"), viewModel.uiState.value.likedCommentIds)
            assertEquals(3L, viewModel.uiState.value.comments.first().likeCount)
            // 2. Expand replies
            viewModel.processUiAction(
                ProfileScreenAction.ToggleRepliesExpandedClick("s1", "c1", false)
            )
            testDispatcher.scheduler.advanceUntilIdle()
            assertTrue("c1" in viewModel.uiState.value.expandedReplyParentIds)
            assertTrue("c1" in viewModel.uiState.value.hasMoreRepliesByParentId)
            assertEquals(listOf(replyComment), viewModel.uiState.value.repliesByParentId["c1"])
            assertEquals(setOf("c1", "r1"), viewModel.uiState.value.likedCommentIds)
            // 3. Load more replies (deduplicates r1, adds r_page, clears hasMore)
            viewModel.processUiAction(
                ProfileScreenAction.LoadMoreRepliesClick("s1", "c1", 100L)
            )
            testDispatcher.scheduler.advanceUntilIdle()
            assertFalse("c1" in viewModel.uiState.value.loadingMoreRepliesParentIds)
            assertFalse("c1" in viewModel.uiState.value.hasMoreRepliesByParentId)
            assertEquals(
                listOf("r1", "r_page"),
                viewModel.uiState.value.repliesByParentId["c1"]?.map { it.commentId }
            )
            assertTrue("r_page" in viewModel.uiState.value.likedCommentIds)
            // 4. Submit reply
            viewModel.processUiAction(ProfileScreenAction.ReplyToCommentClick(parentComment))
            viewModel.processUiAction(
                ProfileScreenAction.SubmitCommentClick(short1, "New reply", parentComment)
            )
            testDispatcher.scheduler.advanceUntilIdle()
            assertNull(viewModel.uiState.value.replyingToComment)
            assertEquals(3, viewModel.uiState.value.repliesByParentId["c1"]?.size)
            // 5. Delete reply
            viewModel.processUiAction(ProfileScreenAction.RequestDeleteCommentClick(newReply))
            testDispatcher.scheduler.advanceUntilIdle()
            assertEquals(newReply, viewModel.uiState.value.commentPendingDeletion)
            viewModel.processUiAction(
                ProfileScreenAction.ConfirmDeleteCommentClick("s1", newReply)
            )
            testDispatcher.scheduler.advanceUntilIdle()
            assertNull(viewModel.uiState.value.commentPendingDeletion)
            assertFalse("r2" in viewModel.uiState.value.deletingCommentIds)
            assertEquals(2, viewModel.uiState.value.repliesByParentId["c1"]?.size)
            assertEquals(2L, viewModel.uiState.value.comments.first().replyCount)
        }

    @Test
    fun `LoadMoreComments appends deduplicated comments and preserves pages on live updates`() =
        runTest {
            val short1 = ShortVideo(shortId = "s1", authorUid = "uid-1", commentCount = 25L)
            val page1 = List(VideoRepository.COMMENTS_PAGE_SIZE.toInt()) { index ->
                ShortComment(
                    commentId = "c$index",
                    text = "Comment $index",
                    createdAt = 1_000L + index
                )
            }
            val lastPage1Comment = page1.last()
            val page2 = listOf(
                ShortComment(commentId = "c19", text = "Duplicate overlap", createdAt = 1_019L),
                ShortComment(commentId = "c20", text = "Page 2 comment", createdAt = 2_000L)
            )
            val viewModel = ProfileScreenViewModel(navigationManager, interactor)
            testDispatcher.scheduler.advanceUntilIdle()
            every { interactor.actionToResult(ProfileScreenAction.OpenCommentsClick(short1)) } returns
                    flowOf(ProfileScreenResult.CommentsSheetOpened(short1))
            every {
                interactor.actionToResult(
                    ProfileScreenAction.LoadMoreComments(
                        shortId = "s1",
                        sortOption = CommentSortOption.MOST_POPULAR,
                        lastComment = lastPage1Comment
                    )
                )
            } returns flowOf(
                ProfileScreenResult.CommentsLoadingMore,
                ProfileScreenResult.CommentsPageLoaded(
                    newComments = page2,
                    likedCommentIds = setOf("c20"),
                    hasMore = false
                )
            )
            every { interactor.actionToResult(ProfileScreenAction.DismissCommentsClick) } returns
                    flowOf(ProfileScreenResult.CommentsSheetDismissed)
            // 1. Open sheet first, then emit initial full page -> hasMoreComments = true
            viewModel.processUiAction(ProfileScreenAction.OpenCommentsClick(short1))
            testDispatcher.scheduler.advanceUntilIdle()
            initFlow.emit(ProfileScreenResult.CommentsUpdated(page1))
            testDispatcher.scheduler.advanceUntilIdle()
            assertEquals(page1.size, viewModel.uiState.value.comments.size)
            assertTrue(viewModel.uiState.value.hasMoreComments)
            assertFalse(viewModel.uiState.value.isLoadingMoreComments)
            // 2. Load next page -> deduplicates c19 and sets hasMoreComments = false
            viewModel.processUiAction(
                ProfileScreenAction.LoadMoreComments(
                    shortId = "s1",
                    sortOption = CommentSortOption.MOST_POPULAR,
                    lastComment = lastPage1Comment
                )
            )
            testDispatcher.scheduler.advanceUntilIdle()
            assertEquals(page1.size + 1, viewModel.uiState.value.comments.size)
            assertEquals("c20", viewModel.uiState.value.comments.last().commentId)
            assertTrue("c20" in viewModel.uiState.value.likedCommentIds)
            assertFalse(viewModel.uiState.value.hasMoreComments)
            assertFalse(viewModel.uiState.value.isLoadingMoreComments)
            // 3. Subsequent live CommentsUpdated preserves loaded page 2
            initFlow.emit(ProfileScreenResult.CommentsUpdated(page1))
            testDispatcher.scheduler.advanceUntilIdle()
            assertEquals(page1.size + 1, viewModel.uiState.value.comments.size)
            // 4. Dismiss resets pagination flags
            viewModel.processUiAction(ProfileScreenAction.DismissCommentsClick)
            testDispatcher.scheduler.advanceUntilIdle()
            assertFalse(viewModel.uiState.value.hasMoreComments)
            assertFalse(viewModel.uiState.value.isLoadingMoreComments)
            assertTrue(viewModel.uiState.value.comments.isEmpty())
        }

    @Test
    fun `ShortViewRecorded increments viewCount on matching short and activeShort`() = runTest {
        val short1 = ShortVideo(shortId = "s1", authorUid = "uid-1", viewCount = 4L)
        val short2 = ShortVideo(shortId = "s2", authorUid = "uid-1", viewCount = 9L)
        val items = listOf(
            ProfileShortItem(shortVideo = short1, formattedDuration = "0:10"),
            ProfileShortItem(shortVideo = short2, formattedDuration = "0:15")
        )
        val viewModel = ProfileScreenViewModel(navigationManager, interactor)
        initFlow.emit(ProfileScreenResult.ShortsLoaded(items))
        testDispatcher.scheduler.advanceUntilIdle()
        every { interactor.actionToResult(ProfileScreenAction.ShortClicked(short1)) } returns
                flowOf(ProfileScreenResult.OpenShortPlayer(short1))
        val viewAction = ProfileScreenAction.ShortViewed(short1, watchedMs = 2_500L)
        every { interactor.actionToResult(viewAction) } returns
                flowOf(ProfileScreenResult.ShortViewRecorded("s1"))
        viewModel.processUiAction(ProfileScreenAction.ShortClicked(short1))
        viewModel.processUiAction(viewAction)
        testDispatcher.scheduler.advanceUntilIdle()
        val state = viewModel.uiState.value
        assertEquals(
            5L,
            state.userShorts.first { it.shortVideo.shortId == "s1" }.shortVideo.viewCount
        )
        assertEquals(
            9L,
            state.userShorts.first { it.shortVideo.shortId == "s2" }.shortVideo.viewCount
        )
        assertEquals(5L, state.activeShort?.viewCount)
    }

    @Test
    fun `FollowingClick and FollowersClick navigate to FollowList with expected tab`() = runTest {
        val viewModel = ProfileScreenViewModel(navigationManager, interactor)
        testDispatcher.scheduler.advanceUntilIdle()
        every { interactor.actionToResult(ProfileScreenAction.FollowingClick) } returns
                flowOf(ProfileScreenResult.NavigateToFollowingList(uid = "uid-1"))
        every { interactor.actionToResult(ProfileScreenAction.FollowersClick) } returns
                flowOf(ProfileScreenResult.NavigateToFollowerList(uid = "uid-1"))
        viewModel.processUiAction(ProfileScreenAction.FollowingClick)
        testDispatcher.scheduler.advanceUntilIdle()
        verify(exactly = 1) {
            navigationManager.navigate(
                ParameterizedDestination.FollowList(
                    uid = "uid-1",
                    initialTab = ParameterizedDestination.FollowList.TAB_FOLLOWING
                )
            )
        }
        viewModel.processUiAction(ProfileScreenAction.FollowersClick)
        testDispatcher.scheduler.advanceUntilIdle()
        verify(exactly = 1) {
            navigationManager.navigate(
                ParameterizedDestination.FollowList(
                    uid = "uid-1",
                    initialTab = ParameterizedDestination.FollowList.TAB_FOLLOWERS
                )
            )
        }
    }

    @Test
    fun `CommentSortOptionChanged pre-sorts existing comments without triggering loading state`() =
        runTest {
            val viewModel = ProfileScreenViewModel(navigationManager, interactor)
            val olderPopular = ShortComment(
                commentId = "c1",
                text = "Popular",
                likeCount = 25L,
                createdAt = 1_000L
            )
            val newerLessPopular = ShortComment(
                commentId = "c2",
                text = "Newest",
                likeCount = 2L,
                createdAt = 5_000L
            )
            every {
                interactor.actionToResult(
                    ProfileScreenAction.ChangeCommentSortOption(CommentSortOption.NEWEST)
                )
            } returns flowOf(ProfileScreenResult.CommentSortOptionChanged(CommentSortOption.NEWEST))
            every {
                interactor.actionToResult(
                    ProfileScreenAction.ChangeCommentSortOption(CommentSortOption.MOST_POPULAR)
                )
            } returns flowOf(
                ProfileScreenResult.CommentSortOptionChanged(CommentSortOption.MOST_POPULAR)
            )
            initFlow.emit(
                ProfileScreenResult.CommentsUpdated(
                    comments = listOf(olderPopular, newerLessPopular)
                )
            )
            testDispatcher.scheduler.advanceUntilIdle()
            viewModel.processUiAction(
                ProfileScreenAction.ChangeCommentSortOption(CommentSortOption.NEWEST)
            )
            testDispatcher.scheduler.advanceUntilIdle()
            assertEquals(CommentSortOption.NEWEST, viewModel.uiState.value.commentSortOption)
            assertEquals(listOf("c2", "c1"), viewModel.uiState.value.comments.map { it.commentId })
            assertFalse(viewModel.uiState.value.isCommentsLoading)
            viewModel.processUiAction(
                ProfileScreenAction.ChangeCommentSortOption(CommentSortOption.MOST_POPULAR)
            )
            testDispatcher.scheduler.advanceUntilIdle()
            assertEquals(CommentSortOption.MOST_POPULAR, viewModel.uiState.value.commentSortOption)
            assertEquals(listOf("c1", "c2"), viewModel.uiState.value.comments.map { it.commentId })
            assertFalse(viewModel.uiState.value.isCommentsLoading)
        }

    @Test
    fun `CommentSortOptionChanged keeps isCommentsLoading true when comments list is empty`() =
        runTest {
            val viewModel = ProfileScreenViewModel(navigationManager, interactor)
            every {
                interactor.actionToResult(
                    ProfileScreenAction.ChangeCommentSortOption(CommentSortOption.NEWEST)
                )
            } returns flowOf(ProfileScreenResult.CommentSortOptionChanged(CommentSortOption.NEWEST))
            viewModel.processUiAction(
                ProfileScreenAction.ChangeCommentSortOption(CommentSortOption.NEWEST)
            )
            testDispatcher.scheduler.advanceUntilIdle()
            val next = viewModel.uiState.value
            assertTrue(next.comments.isEmpty())
            assertTrue(next.isCommentsLoading)
            assertFalse(next.hasMoreComments)
        }

    @Test
    fun `TogglePinCommentClick pins comment to top across sorts, unpins previous, and emits ShowErrorMessage on failure`() =
        runTest {
            val s1 = ShortVideo(shortId = "s1", authorUid = "uid-1", commentCount = 2L)
            val c1Popular = ShortComment(
                commentId = "c1",
                shortId = "s1",
                likeCount = 50L,
                createdAt = 1_000L,
                isPinned = true
            )
            val c2LessPopular = ShortComment(
                commentId = "c2",
                shortId = "s1",
                likeCount = 2L,
                createdAt = 2_000L,
                isPinned = false
            )
            val viewModel = ProfileScreenViewModel(navigationManager, interactor)
            testDispatcher.scheduler.advanceUntilIdle()
            every { interactor.actionToResult(ProfileScreenAction.OpenCommentsClick(s1)) } returns
                    flowOf(
                        ProfileScreenResult.CommentsSheetOpened(
                            s1,
                            CommentSortOption.MOST_POPULAR
                        )
                    )
            viewModel.processUiAction(ProfileScreenAction.OpenCommentsClick(s1))
            testDispatcher.scheduler.advanceUntilIdle()
            initFlow.emit(ProfileScreenResult.CommentsUpdated(listOf(c1Popular, c2LessPopular)))
            testDispatcher.scheduler.advanceUntilIdle()
            assertEquals(listOf("c1", "c2"), viewModel.uiState.value.comments.map { it.commentId })
            // 1. Pin c2 -> c2 moves to top and c1 is unpinned
            val pinC2Action = ProfileScreenAction.TogglePinCommentClick(
                shortVideo = s1,
                comment = c2LessPopular,
                shouldPin = true
            )
            every { interactor.actionToResult(pinC2Action) } returns
                    flowOf(ProfileScreenResult.CommentPinUpdated(commentId = "c2", isPinned = true))
            viewModel.processUiAction(pinC2Action)
            testDispatcher.scheduler.advanceUntilIdle()
            assertEquals(listOf("c2", "c1"), viewModel.uiState.value.comments.map { it.commentId })
            assertTrue(viewModel.uiState.value.comments.first { it.commentId == "c2" }.isPinned)
            assertFalse(viewModel.uiState.value.comments.first { it.commentId == "c1" }.isPinned)
            // 2. Switching sort option keeps pinned c2 at the top
            every {
                interactor.actionToResult(
                    ProfileScreenAction.ChangeCommentSortOption(CommentSortOption.NEWEST)
                )
            } returns flowOf(ProfileScreenResult.CommentSortOptionChanged(CommentSortOption.NEWEST))
            viewModel.processUiAction(
                ProfileScreenAction.ChangeCommentSortOption(CommentSortOption.NEWEST)
            )
            testDispatcher.scheduler.advanceUntilIdle()
            assertEquals(listOf("c2", "c1"), viewModel.uiState.value.comments.map { it.commentId })
            // 3. Unpin c2 -> re-sorts normally
            every {
                interactor.actionToResult(
                    ProfileScreenAction.ChangeCommentSortOption(CommentSortOption.MOST_POPULAR)
                )
            } returns flowOf(
                ProfileScreenResult.CommentSortOptionChanged(CommentSortOption.MOST_POPULAR)
            )
            viewModel.processUiAction(
                ProfileScreenAction.ChangeCommentSortOption(CommentSortOption.MOST_POPULAR)
            )
            testDispatcher.scheduler.advanceUntilIdle()
            val unpinC2Action = ProfileScreenAction.TogglePinCommentClick(
                shortVideo = s1,
                comment = c2LessPopular.copy(isPinned = true),
                shouldPin = false
            )
            every { interactor.actionToResult(unpinC2Action) } returns
                    flowOf(
                        ProfileScreenResult.CommentPinUpdated(
                            commentId = "c2",
                            isPinned = false
                        )
                    )
            viewModel.processUiAction(unpinC2Action)
            testDispatcher.scheduler.advanceUntilIdle()
            assertFalse(viewModel.uiState.value.comments.first { it.commentId == "c2" }.isPinned)
            assertEquals(listOf("c1", "c2"), viewModel.uiState.value.comments.map { it.commentId })
            // 4. Error emits ShowErrorMessage effect
            val errorAction = ProfileScreenAction.TogglePinCommentClick(
                shortVideo = s1,
                comment = c1Popular,
                shouldPin = false
            )
            every { interactor.actionToResult(errorAction) } returns
                    flowOf(ProfileScreenResult.CommentPinError("Unable to update pinned comment."))
            viewModel.uiEffect.test {
                viewModel.processUiAction(errorAction)
                testDispatcher.scheduler.advanceUntilIdle()
                assertEquals(
                    ProfileScreenEffect.ShowErrorMessage("Unable to update pinned comment."),
                    awaitItem()
                )
            }
        }
}