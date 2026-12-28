package com.sapphyx.logeon.ui.composable.components.exoPlayer

import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory

@OptIn(UnstableApi::class)
object LogeOnExoPlayerFactory {

    /**
     * Builds an [ExoPlayer] for local device URIs (e.g. camera capture or gallery preview
     * in [com.sapphyx.logeon.ui.composable.screens.add.AddScreen]) where network caching and progressive range buffering are unnecessary.
     */
    fun createLocalPlayer(context: Context): ExoPlayer {
        return ExoPlayer.Builder(context).build()
    }

    /**
     * Builds an [ExoPlayer] configured for progressive ~5-second chunked streaming
     * over [cacheDataSourceFactory] to minimize Firebase Storage egress while keeping
     * first-frame startup near-instant.
     */
    fun createStreamingPlayer(
        context: Context,
        cacheDataSourceFactory: CacheDataSource.Factory?
    ): ExoPlayer {
        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(
                /* minBufferMs = */ 5_000,
                /* maxBufferMs = */ 10_000,
                /* bufferForPlaybackMs = */ 250,
                /* bufferForPlaybackAfterRebufferMs = */ 750
            )
            .setPrioritizeTimeOverSizeThresholds(true)
            .build()

        val builder = ExoPlayer.Builder(context)
            .setLoadControl(loadControl)

        if (cacheDataSourceFactory != null) {
            builder.setMediaSourceFactory(DefaultMediaSourceFactory(cacheDataSourceFactory))
        }

        return builder.build()
    }
}