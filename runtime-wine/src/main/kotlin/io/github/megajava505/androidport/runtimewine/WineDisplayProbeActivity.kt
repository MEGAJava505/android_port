package io.github.megajava505.androidport.runtimewine

import android.app.Activity
import android.graphics.Color
import android.os.Bundle
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/** Explicit, non-exported diagnostic host for the real Android Surface/Vulkan gate. */
class WineDisplayProbeActivity : Activity(), SurfaceHolder.Callback {
    private val executor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "wine-display-probe").apply { isDaemon = true }
    }
    private val started = AtomicBoolean(false)
    private val completed = CountDownLatch(1)
    @Volatile private var result: WineDisplayProbeResult? = null
    @Volatile private var vortekHostResult: WineVortekHostResult? = null
    @Volatile private var vortekServerState: WineVortekDiagnosticState? = null
    @Volatile private var vortekGuestResult: WineVortekGuestProbeResult? = null
    @Volatile private var presenterResult: WineAhbPresenterResult? = null
    @Volatile private var surfaceWidth = 0
    @Volatile private var surfaceHeight = 0
    private val lifecycleLock = Any()
    private var destroyed = false
    private var vortekServer: WineVortekDiagnosticServer? = null
    private var presenter: WineAhbPresenter? = null
    private lateinit var statusView: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        title = "Wine display probe"
        statusView = TextView(this).apply {
            setTextColor(Color.WHITE)
            setBackgroundColor(Color.BLACK)
            text = "Waiting for Android surface"
            setPadding(24, 16, 24, 16)
        }
        val surfaceView = SurfaceView(this).apply {
            holder.addCallback(this@WineDisplayProbeActivity)
            contentDescription = "Wine Vulkan diagnostic surface"
        }
        setContentView(
            LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setBackgroundColor(Color.BLACK)
                addView(
                    surfaceView,
                    LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        0,
                        1f,
                    ),
                )
                addView(
                    statusView,
                    LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                    ),
                )
            },
        )
    }

    override fun surfaceCreated(holder: SurfaceHolder) {
        if (!started.compareAndSet(false, true)) return
        surfaceWidth = holder.surfaceFrame.width()
        surfaceHeight = holder.surfaceFrame.height()
        executor.execute {
            val probeResult = WineDisplayProbeBridge.probe(holder.surface)
            val hostResult = WineVortekHostBridge.initializeSystemVulkan()
            val createdPresenter = if (probeResult.surfaceVulkanReady && hostResult.ready) {
                WineAhbPresenter.create(holder.surface)
            } else {
                null
            }
            val server = if (probeResult.surfaceVulkanReady && hostResult.ready) {
                WineVortekDiagnosticServer.start(
                    File(noBackupFilesDir, "vt"),
                    object : WineVortekDiagnosticServer.Callbacks {
                        override fun getWindowWidth(windowId: Int): Int =
                            if (windowId == DIAGNOSTIC_WINDOW_ID) surfaceWidth else 0

                        override fun getWindowHeight(windowId: Int): Int =
                            if (windowId == DIAGNOSTIC_WINDOW_ID) surfaceHeight else 0

                        override fun getWindowHardwareBuffer(
                            windowId: Int,
                            useBgra8888: Boolean,
                        ): Long = if (windowId == DIAGNOSTIC_WINDOW_ID) {
                            createdPresenter?.getHardwareBuffer(
                                surfaceWidth,
                                surfaceHeight,
                                useBgra8888,
                            ) ?: 0L
                        } else {
                            0L
                        }

                        override fun updateWindowContent(windowId: Int) {
                            if (windowId == DIAGNOSTIC_WINDOW_ID) {
                                presenterResult = createdPresenter?.present()
                            }
                        }
                    },
                )
            } else {
                null
            }
            if (server == null) createdPresenter?.close()
            val listenerState = server?.state() ?: WineVortekDiagnosticState.START_FAILED
            val installed = synchronized(lifecycleLock) {
                if (destroyed) {
                    server?.close()
                    createdPresenter?.close()
                    false
                } else {
                    vortekServer = server
                    presenter = createdPresenter
                    server != null
                }
            }
            val guestResult = if (
                installed &&
                server != null &&
                listenerState == WineVortekDiagnosticState.LISTENING
            ) {
                WineVortekGuestProbe.execute(this, server)
            } else {
                WineVortekGuestProbeResult(
                    WineVortekGuestProbeStatus.LISTENER_NOT_READY,
                    "diagnostic listener did not reach LISTENING",
                )
            }
            val serverState = server?.state() ?: WineVortekDiagnosticState.START_FAILED
            val frameResult = createdPresenter?.snapshot()
            result = probeResult
            vortekHostResult = hostResult
            vortekServerState = serverState
            vortekGuestResult = guestResult
            presenterResult = presenterResult ?: frameResult
            completed.countDown()
            runOnUiThread {
                statusView.text = buildString {
                    append(probeResult.status.name)
                    append("\n")
                    append(probeResult.surfaceWidth)
                    append("x")
                    append(probeResult.surfaceHeight)
                    append(" ")
                    append(probeResult.detail)
                    append("\nVortek host: ")
                    append(hostResult.status.name)
                    append(" api=0x")
                    append(hostResult.loaderApiVersion.toString(16))
                    append("\nVortek server: ")
                    append(serverState.name)
                    append("\nVortek guest: ")
                    append(guestResult.status.name)
                    append("\nAHardwareBuffer frame: ")
                    append(presenterResult?.status?.name ?: "UNAVAILABLE")
                }
            }
        }
    }

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
        surfaceWidth = width
        surfaceHeight = height
    }

    override fun surfaceDestroyed(holder: SurfaceHolder) {
        surfaceWidth = 0
        surfaceHeight = 0
    }

    fun awaitProbe(timeout: Long, unit: TimeUnit): WineDisplayProbeResult? {
        if (!completed.await(timeout, unit)) return null
        return result
    }

    fun awaitVortekHost(timeout: Long, unit: TimeUnit): WineVortekHostResult? {
        if (!completed.await(timeout, unit)) return null
        return vortekHostResult
    }

    fun awaitVortekServer(timeout: Long, unit: TimeUnit): WineVortekDiagnosticState? {
        if (!completed.await(timeout, unit)) return null
        return vortekServerState
    }

    fun awaitVortekGuest(timeout: Long, unit: TimeUnit): WineVortekGuestProbeResult? {
        if (!completed.await(timeout, unit)) return null
        return vortekGuestResult
    }

    fun awaitPresenter(timeout: Long, unit: TimeUnit): WineAhbPresenterResult? {
        if (!completed.await(timeout, unit)) return null
        return presenterResult
    }

    override fun onDestroy() {
        val resources = synchronized(lifecycleLock) {
            destroyed = true
            Pair(
                vortekServer.also { vortekServer = null },
                presenter.also { presenter = null },
            )
        }
        resources.first?.close()
        resources.second?.close()
        executor.shutdownNow()
        completed.countDown()
        super.onDestroy()
    }

    private companion object {
        const val DIAGNOSTIC_WINDOW_ID = 1
    }
}
