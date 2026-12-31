package com.musicplayer.android.core.audio

import androidx.media3.datasource.DataSource
import java.lang.reflect.Proxy
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.*
import org.junit.Test

class DeferredAudioSourceTest {
    @Test fun serviceSetupDoesNotEnterCacheAndLoadersShareOnlyTheFactory() {
        val main = Thread.currentThread()
        val builds = AtomicInteger()
        val factory = deferredAudioSource {
            assertNotSame(main,Thread.currentThread())
            builds.incrementAndGet()
            DataSource.Factory {
                Proxy.newProxyInstance(DataSource::class.java.classLoader,arrayOf(DataSource::class.java)) { _,_,_ ->
                    error("No media access expected")
                } as DataSource
            }
        }
        assertEquals(0,builds.get())
        val pool = Executors.newFixedThreadPool(2)
        try {
            val requests = List(2) { pool.submit<DataSource> { factory.createDataSource() } }
            assertNotSame(requests[0].get(5,TimeUnit.SECONDS),requests[1].get(5,TimeUnit.SECONDS))
            assertEquals(1,builds.get())
        } finally { pool.shutdownNow() }
    }
}
