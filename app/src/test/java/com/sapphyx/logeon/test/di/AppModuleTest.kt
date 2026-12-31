package com.sapphyx.logeon.test.di

import android.content.Context
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.SimpleCache
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.storage.FirebaseStorage
import com.sapphyx.logeon.di.AppModule
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkAll
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.io.File

@UnstableApi
@RunWith(RobolectricTestRunner::class)
class AppModuleTest {

    private lateinit var context: Context
    private lateinit var module: AppModule
    private var createdCache: SimpleCache? = null

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        module = AppModule()
    }

    @After
    fun tearDown() {
        createdCache?.release()
        createdCache = null
        unmockkAll()
        File(context.cacheDir, "media3_video_cache").deleteRecursively()
    }

    @Test
    fun `provideNavigationManager and validator providers return valid instances`() {
        assertNotNull(module.provideNavigationManager())
        assertNotNull(module.provideEmailValidator())
        assertNotNull(module.providePasswordValidator())
        assertNotNull(module.provideUsernameValidator())
        assertNotNull(module.provideBioValidator())
    }

    @Test
    fun `provideApplicationScope creates active scope backed by SupervisorJob`() {
        val scope = module.provideApplicationScope()
        assertTrue(scope.isActive)

        val parentJob = scope.coroutineContext[Job]
        assertNotNull(parentJob)

        // Child cancellation should not cancel the SupervisorJob parent scope
        val child = scope.launch {
            throw CancellationException("Child cancelled")
        }
        while (!child.isCompleted) {
            Thread.sleep(5)
        }
        assertTrue(scope.isActive)
    }

    @Test
    fun `Firebase providers delegate to singleton getInstance methods`() {
        val mockAuth: FirebaseAuth = mockk()
        val mockFirestore: FirebaseFirestore = mockk()
        val mockStorage: FirebaseStorage = mockk()

        mockkStatic(FirebaseAuth::class)
        mockkStatic(FirebaseFirestore::class)
        mockkStatic(FirebaseStorage::class)

        every { FirebaseAuth.getInstance() } returns mockAuth
        every { FirebaseFirestore.getInstance() } returns mockFirestore
        every { FirebaseStorage.getInstance() } returns mockStorage

        assertSame(mockAuth, module.provideFirebaseAuth())
        assertSame(mockFirestore, module.provideFirebaseFirestore())
        assertSame(mockStorage, module.provideFirebaseStorage())
    }

    @Test
    fun `provideVideoSimpleCache creates SimpleCache in media3_video_cache directory`() {
        val cache = module.provideVideoSimpleCache(context)
        createdCache = cache

        val expectedDir = File(context.cacheDir, "media3_video_cache")
        val deadline = System.currentTimeMillis() + 2_000L
        while (!expectedDir.exists() && System.currentTimeMillis() < deadline) {
            Thread.sleep(10L)
        }

        assertTrue(expectedDir.exists())
        assertTrue(expectedDir.isDirectory)
        assertEquals(0L, cache.cacheSpace)
    }

    @Test
    fun `provideCacheDataSourceFactory configures SimpleCache and FLAG_IGNORE_CACHE_ON_ERROR`() {
        val cache = module.provideVideoSimpleCache(context)
        createdCache = cache

        val factory = module.provideCacheDataSourceFactory(cache)

        val flagsField = CacheDataSource.Factory::class.java
            .getDeclaredField("flags")
            .apply { isAccessible = true }
        val upstreamField = CacheDataSource.Factory::class.java
            .getDeclaredField("upstreamDataSourceFactory")
            .apply { isAccessible = true }

        assertSame(cache, factory.cache)
        assertEquals(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR, flagsField.getInt(factory))
        assertNotNull(upstreamField.get(factory))
        assertNotNull(factory.createDataSource())
    }
}