package com.sapphyx.logeon.test.ui.components

import android.content.Context
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import com.sapphyx.logeon.ui.composable.components.exoPlayer.LogeOnExoPlayerFactory
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkConstructor
import io.mockk.unmockkAll
import io.mockk.verify
import org.junit.After
import org.junit.Assert.assertSame
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@UnstableApi
@RunWith(RobolectricTestRunner::class)
class LogeOnExoPlayerFactoryTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
    }

    @After
    fun tearDown() {
        unmockkAll()
    }

    @Test
    fun `createLocalPlayer builds ExoPlayer with default builder configuration`() {
        val expectedPlayer: ExoPlayer = mockk(relaxed = true)
        mockkConstructor(ExoPlayer.Builder::class)
        every { anyConstructed<ExoPlayer.Builder>().build() } returns expectedPlayer

        val player = LogeOnExoPlayerFactory.createLocalPlayer(context)

        assertSame(expectedPlayer, player)
        verify(exactly = 0) { anyConstructed<ExoPlayer.Builder>().setLoadControl(any()) }
        verify(exactly = 0) { anyConstructed<ExoPlayer.Builder>().setMediaSourceFactory(any()) }
        verify(exactly = 1) { anyConstructed<ExoPlayer.Builder>().build() }
    }

    @Test
    fun `createStreamingPlayer configures DefaultLoadControl and DefaultMediaSourceFactory when cache factory is provided`() {
        val expectedPlayer: ExoPlayer = mockk(relaxed = true)
        val cacheFactory: CacheDataSource.Factory = mockk(relaxed = true)

        mockkConstructor(DefaultLoadControl.Builder::class)
        every {
            anyConstructed<DefaultLoadControl.Builder>().setBufferDurationsMs(
                any(),
                any(),
                any(),
                any()
            )
        } answers { self as DefaultLoadControl.Builder }
        every {
            anyConstructed<DefaultLoadControl.Builder>().setPrioritizeTimeOverSizeThresholds(any())
        } answers { self as DefaultLoadControl.Builder }

        mockkConstructor(DefaultMediaSourceFactory::class)
        mockkConstructor(ExoPlayer.Builder::class)
        every {
            anyConstructed<ExoPlayer.Builder>().setLoadControl(any())
        } answers { self as ExoPlayer.Builder }
        every {
            anyConstructed<ExoPlayer.Builder>().setMediaSourceFactory(any())
        } answers { self as ExoPlayer.Builder }
        every { anyConstructed<ExoPlayer.Builder>().build() } returns expectedPlayer

        val player = LogeOnExoPlayerFactory.createStreamingPlayer(context, cacheFactory)

        assertSame(expectedPlayer, player)
        verify(exactly = 1) {
            anyConstructed<DefaultLoadControl.Builder>().setBufferDurationsMs(
                5_000,
                10_000,
                250,
                750
            )
        }
        verify(exactly = 1) {
            anyConstructed<DefaultLoadControl.Builder>().setPrioritizeTimeOverSizeThresholds(true)
        }
        verify(exactly = 1) { anyConstructed<ExoPlayer.Builder>().setLoadControl(any()) }
        verify(exactly = 1) { anyConstructed<ExoPlayer.Builder>().setMediaSourceFactory(any()) }
        verify(exactly = 1) { anyConstructed<ExoPlayer.Builder>().build() }
    }

    @Test
    fun `createStreamingPlayer configures DefaultLoadControl without overriding MediaSourceFactory when cache factory is null`() {
        val expectedPlayer: ExoPlayer = mockk(relaxed = true)

        mockkConstructor(ExoPlayer.Builder::class)
        every {
            anyConstructed<ExoPlayer.Builder>().setLoadControl(any())
        } answers { self as ExoPlayer.Builder }
        every { anyConstructed<ExoPlayer.Builder>().build() } returns expectedPlayer

        val player = LogeOnExoPlayerFactory.createStreamingPlayer(
            context = context,
            cacheDataSourceFactory = null
        )

        assertSame(expectedPlayer, player)
        verify(exactly = 1) { anyConstructed<ExoPlayer.Builder>().setLoadControl(any()) }
        verify(exactly = 0) { anyConstructed<ExoPlayer.Builder>().setMediaSourceFactory(any()) }
        verify(exactly = 1) { anyConstructed<ExoPlayer.Builder>().build() }
    }
}