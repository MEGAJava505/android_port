package io.github.megajava505.androidport.runtimemkxp

import java.util.concurrent.atomic.AtomicReference

/** SDLActivity and mkxp-z keep process-wide native state, so only one engine loop may run at a time. */
internal class MkxpRuntimeLaunchGate {
    private val owner = AtomicReference<String?>(null)

    fun tryAcquire(sessionId: String): Boolean =
        owner.compareAndSet(null, sessionId) || owner.get() == sessionId

    fun release(sessionId: String) {
        owner.compareAndSet(sessionId, null)
    }
}
