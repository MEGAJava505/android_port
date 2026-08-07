package io.github.megajava505.androidport

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.webkit.PermissionRequest
import android.webkit.RenderProcessGoneDetail
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.webkit.WebViewAssetLoader
import androidx.webkit.WebViewClientCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import io.github.megajava505.androidport.detection.EngineKind
import io.github.megajava505.androidport.detection.FingerprintComputer
import io.github.megajava505.androidport.detection.PathResult
import io.github.megajava505.androidport.detection.SafeRelativePath
import io.github.megajava505.androidport.input.DefaultInputProfiles
import io.github.megajava505.androidport.input.InputProfile
import io.github.megajava505.androidport.storage.ManagedPayloadInstaller
import java.io.ByteArrayInputStream
import java.net.URLConnection
import java.nio.file.Files
import java.nio.file.Path
import java.util.Locale

class WebRuntimeActivity : ComponentActivity() {
    private var webView: WebView? = null
    private var runtimeView: View? = null
    private var fullscreenView: View? = null
    private var fullscreenCallback: WebChromeClient.CustomViewCallback? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val launch = WebLaunchRequest.from(intent) ?: return fail(R.string.web_runtime_invalid_launch)
        val payload = runCatching {
            ManagedPayloadInstaller(filesDir.toPath().resolve(PAYLOAD_DIRECTORY))
                .find(launch.gameId, launch.versionId)
        }.getOrNull() ?: return fail(R.string.web_runtime_payload_missing)

        val entryPoint = when (val result = SafeRelativePath.normalize(launch.entryPoint)) {
            is PathResult.Valid -> result.path
            is PathResult.Invalid -> return fail(R.string.web_runtime_invalid_launch)
        }
        if (!Files.isRegularFile(payload.resolve(entryPoint).normalize())) {
            return fail(R.string.web_runtime_entry_missing)
        }
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)) {
            return fail(R.string.web_runtime_profile_unsupported)
        }

        val gameWebView = WebView(this)
        WebViewCompat.setProfile(gameWebView, "game-${launch.gameId}")
        configure(gameWebView, payload)
        webView = gameWebView
        val launchView = inputProfile(launch.inputProfileId)?.let { profile ->
            WebInputOverlayLayout(this, gameWebView, profile)
        } ?: gameWebView
        runtimeView = launchView
        setContentView(launchView)
        gameWebView.loadUrl("$ORIGIN$GAME_PATH${encodePath(entryPoint)}")

        onBackPressedDispatcher.addCallback(
            this,
            object : OnBackPressedCallback(true) {
                override fun handleOnBackPressed() {
                    when {
                        fullscreenView != null -> leaveFullscreen()
                        gameWebView.canGoBack() -> gameWebView.goBack()
                        else -> finish()
                    }
                }
            },
        )
    }

    override fun onPause() {
        (runtimeView as? WebInputOverlayLayout)?.releasePressedControls()
        webView?.onPause()
        super.onPause()
    }

    override fun onResume() {
        super.onResume()
        webView?.onResume()
    }

    override fun onDestroy() {
        leaveFullscreen()
        webView?.apply {
            stopLoading()
            loadUrl("about:blank")
            clearHistory()
            removeAllViews()
            destroy()
        }
        webView = null
        runtimeView = null
        super.onDestroy()
    }

    @Suppress("SetJavaScriptEnabled", "DEPRECATION")
    private fun configure(target: WebView, payload: Path) {
        val assetLoader = WebViewAssetLoader.Builder()
            .addPathHandler(GAME_PATH, LocalGamePathHandler(payload))
            .build()

        target.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            databaseEnabled = true
            allowFileAccess = false
            allowContentAccess = false
            allowFileAccessFromFileURLs = false
            allowUniversalAccessFromFileURLs = false
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            javaScriptCanOpenWindowsAutomatically = false
            setSupportMultipleWindows(false)
            mediaPlaybackRequiresUserGesture = false
            blockNetworkLoads = true
        }
        target.webViewClient = IsolatedGameClient(assetLoader) { fail(R.string.web_runtime_renderer_failed) }
        target.webChromeClient = object : WebChromeClient() {
            override fun onPermissionRequest(request: PermissionRequest) = request.deny()

            override fun onGeolocationPermissionsShowPrompt(
                origin: String?,
                callback: android.webkit.GeolocationPermissions.Callback?,
            ) {
                callback?.invoke(origin, false, false)
            }

            override fun onShowFileChooser(
                webView: WebView?,
                filePathCallback: ValueCallback<Array<Uri>>?,
                fileChooserParams: FileChooserParams?,
            ): Boolean {
                filePathCallback?.onReceiveValue(null)
                return true
            }

            override fun onShowCustomView(view: View, callback: CustomViewCallback) {
                if (fullscreenView != null) {
                    callback.onCustomViewHidden()
                    return
                }
                fullscreenView = view
                fullscreenCallback = callback
                setContentView(view)
            }

            override fun onHideCustomView() = leaveFullscreen()
        }
    }

    private fun leaveFullscreen() {
        val currentRuntimeView = runtimeView ?: return
        if (fullscreenView == null) return
        fullscreenView = null
        fullscreenCallback?.onCustomViewHidden()
        fullscreenCallback = null
        setContentView(currentRuntimeView)
    }

    private fun fail(message: Int) {
        webView?.destroy()
        webView = null
        setContentView(TextView(this).apply {
            setText(message)
            textSize = 18f
            setPadding(32, 48, 32, 32)
        })
    }

    private class IsolatedGameClient(
        private val assetLoader: WebViewAssetLoader,
        private val rendererFailed: () -> Unit,
    ) : WebViewClientCompat() {
        override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? =
            if (isGameUrl(request.url)) {
                assetLoader.shouldInterceptRequest(request.url)
            } else {
                blockedResponse()
            }

        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
            !isGameUrl(request.url)

        @SuppressLint("UseKtx")
        override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
            if (!isGameUrl(Uri.parse(url)) && url != "about:blank") view.stopLoading()
        }

        override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
            rendererFailed()
            return true
        }

        private fun isGameUrl(uri: Uri): Boolean =
            uri.scheme == "https" && uri.host == DOMAIN && uri.path?.startsWith(GAME_PATH) == true

        private fun blockedResponse() = WebResourceResponse(
            "text/plain",
            "utf-8",
            403,
            "Blocked",
            mapOf("Cache-Control" to "no-store"),
            ByteArrayInputStream("External network access is disabled".toByteArray()),
        )
    }

    private class LocalGamePathHandler(root: Path) : WebViewAssetLoader.PathHandler {
        private val root = root.toAbsolutePath().normalize()

        override fun handle(path: String): WebResourceResponse? {
            val relative = when (val result = SafeRelativePath.normalize(path)) {
                is PathResult.Valid -> result.path
                is PathResult.Invalid -> return null
            }
            val target = root.resolve(relative).normalize()
            if (!target.startsWith(root) || !Files.isRegularFile(target) || Files.isSymbolicLink(target)) return null
            val mime = mimeType(relative)
            val encoding = if (mime.startsWith("text/") || mime in UTF8_MIME_TYPES) "utf-8" else null
            return WebResourceResponse(
                mime,
                encoding,
                200,
                "OK",
                mapOf("X-Content-Type-Options" to "nosniff"),
                Files.newInputStream(target),
            )
        }

        private fun mimeType(path: String): String = when (path.substringAfterLast('.', "").lowercase(Locale.ROOT)) {
            "js", "mjs" -> "application/javascript"
            "json" -> "application/json"
            "wasm" -> "application/wasm"
            "svg" -> "image/svg+xml"
            "webmanifest" -> "application/manifest+json"
            else -> URLConnection.guessContentTypeFromName(path) ?: "application/octet-stream"
        }
    }

    private data class WebLaunchRequest(
        val gameId: String,
        val versionId: String,
        val entryPoint: String,
        val inputProfileId: String?,
    ) {
        companion object {
            fun from(intent: Intent): WebLaunchRequest? {
                val gameId = intent.getStringExtra(EXTRA_GAME_ID) ?: return null
                val versionId = intent.getStringExtra(EXTRA_VERSION_ID) ?: return null
                val entryPoint = intent.getStringExtra(EXTRA_ENTRY_POINT) ?: return null
                val inputProfileId = intent.getStringExtra(EXTRA_INPUT_PROFILE_ID)
                return WebLaunchRequest(gameId, versionId, entryPoint, inputProfileId)
            }
        }
    }

    companion object {
        private const val PAYLOAD_DIRECTORY = "game-payloads"
        private const val EXTRA_GAME_ID = "game-id"
        private const val EXTRA_VERSION_ID = "version-id"
        private const val EXTRA_ENTRY_POINT = "entry-point"
        private const val EXTRA_INPUT_PROFILE_ID = "input-profile-id"
        private const val DOMAIN = "appassets.androidplatform.net"
        private const val ORIGIN = "https://$DOMAIN"
        private const val GAME_PATH = "/game/"
        private val UTF8_MIME_TYPES = setOf("application/javascript", "application/json", "image/svg+xml")

        fun intent(context: Context, game: ImportedGame): Intent? {
            val versionId = FingerprintComputer.contentVersionId(game.fingerprint)
            val entryPoint = game.detection.primary.entryPoint ?: return null
            val launchIntent = Intent(context, WebRuntimeActivity::class.java)
                .putExtra(EXTRA_GAME_ID, game.id)
                .putExtra(EXTRA_VERSION_ID, versionId)
                .putExtra(EXTRA_ENTRY_POINT, entryPoint)
            if (game.detection.primary.engine in RPG_MAKER_WEB_ENGINES) {
                launchIntent.putExtra(EXTRA_INPUT_PROFILE_ID, DefaultInputProfiles.rpgMaker.profileId)
            }
            return launchIntent
        }

        private fun inputProfile(profileId: String?): InputProfile? = when (profileId) {
            DefaultInputProfiles.rpgMaker.profileId -> DefaultInputProfiles.rpgMaker
            DefaultInputProfiles.visualNovel.profileId -> DefaultInputProfiles.visualNovel
            else -> null
        }

        private fun encodePath(path: String): String =
            path.split('/').joinToString("/") { segment -> Uri.encode(segment) }

        private val RPG_MAKER_WEB_ENGINES = setOf(EngineKind.RPG_MAKER_MV, EngineKind.RPG_MAKER_MZ)
    }
}
