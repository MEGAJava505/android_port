package io.github.megajava505.androidport.runtimewine

import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class WineBundleAccessLockTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test
    fun independentInstancesSerializeSameProcessAccess() {
        val root = temporary.newFolder().toPath().resolve("wine-runtime")
        val firstEntered = CountDownLatch(1)
        val releaseFirst = CountDownLatch(1)
        val secondEntered = CountDownLatch(1)
        val failure = AtomicReference<Throwable?>()
        val first = Thread {
            runCatching {
                WineBundleAccessLock(root).withExclusive {
                    firstEntered.countDown()
                    releaseFirst.await(2, TimeUnit.SECONDS)
                }
            }.exceptionOrNull()?.let(failure::set)
        }
        val second = Thread {
            runCatching {
                WineBundleAccessLock(root).withExclusive { secondEntered.countDown() }
            }.exceptionOrNull()?.let(failure::set)
        }

        first.start()
        assertTrue(firstEntered.await(1, TimeUnit.SECONDS))
        second.start()
        assertFalse("second lock entered before the first was released", secondEntered.await(100, TimeUnit.MILLISECONDS))
        releaseFirst.countDown()
        assertTrue(secondEntered.await(1, TimeUnit.SECONDS))
        first.join(1_000)
        second.join(1_000)
        assertNull(failure.get())
    }
}
