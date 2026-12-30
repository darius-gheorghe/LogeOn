package com.sapphyx.logeon.test

import android.app.Application
import android.content.Context
import android.content.ContextWrapper
import coil.annotation.ExperimentalCoilApi
import coil.decode.VideoFrameDecoder
import com.sapphyx.logeon.MainApplication
import com.sapphyx.logeon.util.CountryProvider
import kotlinx.coroutines.Job
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class MainApplicationTest {

    @Before
    fun setUp() {
        CountryProvider.clearCache()
    }

    @Test
    fun `onCreate prewarms CountryProvider cache`() = runTest {
        val app = createMainApplication().apply {
            applicationScope = this@runTest.backgroundScope
        }

        app.onCreate()
        app.applicationScope.coroutineContext[Job]?.children?.forEach { it.join() }

        val cached = CountryProvider.getCachedCountries()
        assertNotNull(cached)
        assertTrue(cached!!.isNotEmpty())
    }

    @OptIn(ExperimentalCoilApi::class)
    @Test
    fun `newImageLoader builds ImageLoader with VideoFrameDecoder, memory cache, and 100MB disk cache`() {
        val app = createMainApplication()

        val imageLoader = app.newImageLoader()

        try {
            assertNotNull(imageLoader)

            val hasVideoFrameDecoder = imageLoader.components.decoderFactories.any {
                it is VideoFrameDecoder.Factory
            }
            assertTrue(hasVideoFrameDecoder)

            val memoryCache = imageLoader.memoryCache
            assertNotNull(memoryCache)
            assertTrue(memoryCache!!.maxSize > 0)

            val diskCache = imageLoader.diskCache
            assertNotNull(diskCache)
            assertEquals(app.cacheDir.resolve("coil_media_cache"), diskCache!!.directory.toFile())
            assertEquals(100L * 1024L * 1024L, diskCache.maxSize)
        } finally {
            imageLoader.shutdown()
        }
    }

    private fun createMainApplication(): MainApplication {
        val context = RuntimeEnvironment.getApplication()
        return MainApplication().also { app ->
            val attachMethod = ContextWrapper::class.java
                .getDeclaredMethod("attachBaseContext", Context::class.java)
                .apply { isAccessible = true }
            attachMethod.invoke(app, context)
        }
    }
}