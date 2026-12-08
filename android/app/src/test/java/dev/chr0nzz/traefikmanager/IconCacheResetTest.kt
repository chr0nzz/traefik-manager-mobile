package dev.chr0nzz.traefikmanager

import android.content.Context
import android.graphics.Bitmap
import androidx.test.core.app.ApplicationProvider
import coil3.ImageLoader
import coil3.asImage
import coil3.disk.DiskCache
import coil3.memory.MemoryCache
import dev.chr0nzz.traefikmanager.data.api.ApiState
import dev.chr0nzz.traefikmanager.data.api.DemoApi
import dev.chr0nzz.traefikmanager.data.api.IconCacheReset
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import okio.Path.Companion.toOkioPath
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class IconCacheResetTest {

    private lateinit var dir: File
    private lateinit var loader: ImageLoader
    private val key = MemoryCache.Key("https://tm.example/api/dashboard/icon/a")

    private fun ready(base: String, apiKey: String?) = ApiState.Ready(DemoApi(), base, false, null, apiKey)

    @Before
    fun setUp() {
        dir = Files.createTempDirectory("icons").toFile()
        val context = ApplicationProvider.getApplicationContext<Context>()
        loader = ImageLoader.Builder(context)
            .diskCache { DiskCache.Builder().directory(dir.toOkioPath()).build() }
            .build()
    }

    @After
    fun tearDown() {
        loader.shutdown()
        dir.deleteRecursively()
    }

    private fun fill() {
        val bitmap = Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888)
        loader.memoryCache!![key] = MemoryCache.Value(bitmap.asImage())
        loader.diskCache!!.openEditor(key.key)!!.commitAndOpenSnapshot()!!.close()
    }

    private fun cached(): Pair<Boolean, Boolean> =
        Pair(loader.memoryCache!![key] != null, loader.diskCache!!.openSnapshot(key.key)?.also { it.close() } != null)

    @Test
    fun `changes fire only when the server or key changes`() = runBlocking {
        val states = flowOf(
            ApiState.Loading,
            ready("https://a.example", "k1"),
            ready("https://a.example", "k1"),
            ready("https://a.example", "k2"),
            ready("https://b.example", "k2"),
            ApiState.Disconnected,
        )
        assertEquals(3, IconCacheReset.changes(states).toList().size)
    }

    @Test
    fun `switching server clears memory and disk icon caches`() {
        val states = MutableStateFlow<ApiState>(ApiState.Loading)
        val job = IconCacheReset.watch(CoroutineScope(Dispatchers.Unconfined), states, { loader }, Dispatchers.Unconfined)
        states.value = ready("https://a.example", "secret")
        fill()
        states.value = ready("https://a.example", "secret")
        assertEquals(Pair(true, true), cached())
        states.value = ready("https://b.example", "other")
        assertEquals(Pair(false, false), cached())
        job.cancel()
    }

    @Test
    fun `first connection keeps existing cache`() {
        fill()
        val states = MutableStateFlow<ApiState>(ApiState.Loading)
        val job = IconCacheReset.watch(CoroutineScope(Dispatchers.Unconfined), states, { loader }, Dispatchers.Unconfined)
        states.value = ready("https://a.example", "secret")
        assertEquals(Pair(true, true), cached())
        job.cancel()
    }
}
