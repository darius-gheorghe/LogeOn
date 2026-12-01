package com.sapphyx.logeon.test

import coil.annotation.ExperimentalCoilApi
import coil.decode.VideoFrameDecoder
import com.sapphyx.logeon.MainApplication
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = MainApplication::class)
class MainApplicationTest {

    @OptIn(ExperimentalCoilApi::class)
    @Test
    fun `newImageLoader builds ImageLoader with VideoFrameDecoder, memory cache, and 100MB disk cache`() {
        val app = RuntimeEnvironment.getApplication() as MainApplication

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
}