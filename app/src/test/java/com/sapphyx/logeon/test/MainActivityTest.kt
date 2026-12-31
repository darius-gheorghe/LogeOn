package com.sapphyx.logeon.test

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.core.splashscreen.SplashScreen
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelLazy
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewmodel.CreationExtras
import com.sapphyx.logeon.MainActivity
import com.sapphyx.logeon.MainActivity_GeneratedInjector
import com.sapphyx.logeon.data.repository.AppThemeMode
import com.sapphyx.logeon.data.repository.ThemeRepository
import com.sapphyx.logeon.viewModelImpl.main.MainScreenState
import com.sapphyx.logeon.viewModelImpl.main.MainScreenViewModel
import dagger.hilt.android.internal.managers.ActivityComponentManager
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.mockkConstructor
import io.mockk.mockkObject
import io.mockk.mockkStatic
import io.mockk.runs
import io.mockk.slot
import io.mockk.unmockkAll
import io.mockk.verify
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class MainActivityTest {

    private lateinit var themeModeFlow: MutableStateFlow<AppThemeMode>
    private lateinit var uiStateFlow: MutableStateFlow<MainScreenState>
    private lateinit var themeRepository: ThemeRepository
    private lateinit var viewModel: MainScreenViewModel
    private lateinit var splashScreen: SplashScreen

    @Before
    fun setUp() {
        themeModeFlow = MutableStateFlow(AppThemeMode.SYSTEM)
        uiStateFlow = MutableStateFlow(MainScreenState.Loading)

        themeRepository = mockk {
            every { themeMode } returns themeModeFlow
        }
        viewModel = mockk(relaxed = true) {
            every { uiState } returns uiStateFlow
        }
        splashScreen = mockk(relaxed = true)

        mockkConstructor(ActivityComponentManager::class)
        every {
            anyConstructed<ActivityComponentManager>().generatedComponent()
        } returns mockk<MainActivity_GeneratedInjector>(relaxed = true)
        every {
            anyConstructed<ActivityComponentManager>().initSavedStateHandleHolders()
        } just runs

        mockkObject(SplashScreen.Companion)
        every {
            with(SplashScreen.Companion) { any<ComponentActivity>().installSplashScreen() }
        } returns splashScreen

        mockkStatic("androidx.activity.compose.ComponentActivityKt")
        every {
            any<ComponentActivity>().setContent(
                parent = any(),
                content = any()
            )
        } just runs
    }

    @After
    fun tearDown() {
        unmockkAll()
    }

    @Test
    fun `onCreate installs splash screen, keeps it while Loading, and dismisses when state changes`() {
        val keepConditionSlot = slot<SplashScreen.KeepOnScreenCondition>()
        every { splashScreen.setKeepOnScreenCondition(capture(keepConditionSlot)) } just runs

        val controller = Robolectric.buildActivity(MainActivity::class.java)
        val activity = controller.get()
        injectActivityDependencies(activity)
        controller.create()

        verify(exactly = 1) {
            with(SplashScreen.Companion) { activity.installSplashScreen() }
        }
        verify(exactly = 1) {
            activity.setContent(
                parent = any(),
                content = any()
            )
        }

        assertTrue(keepConditionSlot.isCaptured)
        assertTrue(keepConditionSlot.captured.shouldKeepOnScreen())

        uiStateFlow.value = MainScreenState.NotLoggedIn
        assertFalse(keepConditionSlot.captured.shouldKeepOnScreen())
    }

    private fun injectActivityDependencies(activity: MainActivity) {
        activity.themeRepository = themeRepository

        val viewModelField = MainActivity::class.java.getDeclaredField($$"viewModel$delegate")
        viewModelField.isAccessible = true
        viewModelField.set(
            activity,
            ViewModelLazy(
                viewModelClass = MainScreenViewModel::class,
                storeProducer = { activity.viewModelStore },
                factoryProducer = {
                    object : ViewModelProvider.Factory {
                        @Suppress("UNCHECKED_CAST")
                        override fun <T : ViewModel> create(modelClass: Class<T>): T {
                            return viewModel as T
                        }
                    }
                },
                extrasProducer = { CreationExtras.Empty }
            )
        )
    }
}