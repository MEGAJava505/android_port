package io.github.megajava505.androidport.runtimemkxp

import android.content.Context
import android.content.Intent
import android.os.Bundle
import org.libsdl.app.SDLActivity

internal fun mkxpSdlArguments(launch: MkxpActivityLaunch): Array<String> = arrayOf(
    launch.root,
    launch.generation.toString(),
    launch.encoding,
    *launch.arguments.toTypedArray(),
)

class MkxpRuntimeActivity : SDLActivity() {
    private var sessionId: String? = null
    private var launch: MkxpActivityLaunch? = null
    private var stopOnAttach = false
    private var nativeLifecycleStarted = false

    override fun getLibraries(): Array<String> = arrayOf("openal", "mkxp_runtime")

    override fun getMainFunction(): String = "AndroidPortMkxpMain"

    override fun getArguments(): Array<String> = launch?.let(::mkxpSdlArguments) ?: emptyArray()

    override fun onCreate(savedInstanceState: Bundle?) {
        sessionId = intent.getStringExtra(EXTRA_SESSION_ID)
        val attachment = sessionId?.let { MkxpRuntimeProcessSessions.attach(it, this) }
        launch = attachment?.launch
        stopOnAttach = attachment?.stopRequested == true
        super.onCreate(savedInstanceState)
        val id = sessionId ?: return finish()
        if (launch == null) {
            MkxpRuntimeProcessSessions.failed(id, "native-session-missing")
            finish()
            return
        }
        if (!MkxpNativeBridge.validation.launchable) {
            MkxpRuntimeProcessSessions.failed(id, MkxpNativeBridge.validation.code)
            finish()
            return
        }
        nativeLifecycleStarted = true
        MkxpRuntimeProcessSessions.started(id)
        if (stopOnAttach) finish()
    }

    override fun onPause() {
        super.onPause()
        sessionId?.let(MkxpRuntimeProcessSessions::paused)
    }

    override fun onResume() {
        super.onResume()
        sessionId?.let(MkxpRuntimeProcessSessions::resumed)
    }

    override fun onDestroy() {
        super.onDestroy()
        sessionId?.let { id ->
            if (nativeLifecycleStarted) {
                MkxpNativeBridge.consumeSdlExitCode()?.let { code ->
                    MkxpRuntimeProcessSessions.exited(id, code)
                } ?: MkxpRuntimeProcessSessions.failed(id, "native-engine-interrupted")
            }
            MkxpRuntimeProcessSessions.detached(id)
        }
    }

    companion object {
        private const val EXTRA_SESSION_ID = "sessionId"
        internal fun intent(context: Context, sessionId: String) =
            Intent(context, MkxpRuntimeActivity::class.java).putExtra(EXTRA_SESSION_ID, sessionId)
    }
}
