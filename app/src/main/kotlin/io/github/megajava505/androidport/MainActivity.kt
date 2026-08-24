package io.github.megajava505.androidport

import android.content.Intent
import android.content.ActivityNotFoundException
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.system.Os
import android.system.OsConstants
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.megajava505.androidport.detection.EngineKind
import io.github.megajava505.androidport.detection.FingerprintComputer
import io.github.megajava505.androidport.detection.RuntimeCandidate
import io.github.megajava505.androidport.input.DefaultInputProfiles
import io.github.megajava505.androidport.runtimeapi.InstalledRuntime
import io.github.megajava505.androidport.runtimeapi.RuntimeAbi
import io.github.megajava505.androidport.runtimeapi.RuntimeCatalog
import io.github.megajava505.androidport.runtimeapi.RuntimeCatalogEntry
import io.github.megajava505.androidport.runtimeapi.RuntimeCompatibilityOverlay
import io.github.megajava505.androidport.runtimeapi.RuntimeDeviceProfile
import io.github.megajava505.androidport.runtimeapi.RuntimeLaunchRequest
import io.github.megajava505.androidport.runtimeapi.RuntimeProbeRequest
import io.github.megajava505.androidport.runtimeapi.RuntimeRoutePlan
import io.github.megajava505.androidport.runtimeapi.RuntimeRoutePlanner
import io.github.megajava505.androidport.runtimeapi.RuntimeSessionState
import io.github.megajava505.androidport.runtimeapi.RUNTIME_SESSION_PROTOCOL_VERSION
import io.github.megajava505.androidport.trust.CompatibilityRecipeInstallResult
import io.github.megajava505.androidport.trust.InstalledCompatibilityRecipe
import io.github.megajava505.androidport.trust.InstalledRuntimeArtifact
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicReference

private enum class ImportMode {
    FOLDER,
    ARCHIVE,
    FILE,
}

private fun ImportSourceKind.importMode(): ImportMode = when (this) {
    ImportSourceKind.DOCUMENT_TREE -> ImportMode.FOLDER
    ImportSourceKind.ZIP_ARCHIVE,
    ImportSourceKind.SEVEN_Z_ARCHIVE,
    ImportSourceKind.TAR_ARCHIVE,
    -> ImportMode.ARCHIVE
    ImportSourceKind.SINGLE_FILE -> ImportMode.FILE
}

private fun RuntimeSessionState.isTerminal(): Boolean =
    this == RuntimeSessionState.STOPPED || this == RuntimeSessionState.FAILED

private fun runtimeCoordinateKey(runtimeId: String, runtimeVersion: String): String =
    runtimeId + "\u0000" + runtimeVersion

class MainActivity : ComponentActivity() {
    private val library = mutableStateListOf<ImportedGame>()
    private val preparedGameIds = mutableStateListOf<String>()
    private val lastWebSessions = mutableStateMapOf<String, WebRuntimeSessionSummary>()
    private val installedRuntimes = mutableStateListOf<InstalledRuntimeArtifact>()
    private val runtimeServiceResolutions = mutableStateMapOf<String, RuntimeServiceResolution>()
    private val runtimeRoutes = mutableStateMapOf<String, RuntimeRoutePlan>()
    private val preferredRuntimeIds = mutableStateMapOf<String, String>()
    private val runtimeVersionPins = mutableStateMapOf<String, String>()
    private val compatibilityRecipes = mutableStateListOf<InstalledCompatibilityRecipe>()
    private val compatibilityRecipeVersions = mutableStateMapOf<String, List<InstalledCompatibilityRecipe>>()
    private val compatibilityOverlays = mutableStateMapOf<String, AppliedCompatibilityRecipe>()
    private var installedCatalog by mutableStateOf<RuntimeCatalog?>(null)
    private val scanExecutor: ExecutorService = Executors.newSingleThreadExecutor()
    private lateinit var indexer: AndroidGameIndexer
    private lateinit var store: GameLibraryStore
    private lateinit var managedGameStore: ManagedGameStore
    private lateinit var loveGamePackager: LoveGamePackager
    private lateinit var runtimePackageManager: RuntimePackageManager
    private lateinit var runtimeCatalogManager: RuntimeCatalogManager
    private lateinit var runtimeProfileStore: RuntimeProfileStore
    private lateinit var runtimeVersionStore: RuntimeVersionStore
    private lateinit var runtimeServiceDiscovery: RuntimeServiceDiscovery
    private lateinit var runtimeSessionLauncher: RuntimeSessionLauncher
    private lateinit var compatibilityRecipeManager: CompatibilityRecipeManager
    private lateinit var mkxpRuntimeSaveStore: MkxpRuntimeSaveStore
    private val activeRuntimeSessions = mutableMapOf<String, ActiveRuntimeSession>()
    private var status by mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        indexer = AndroidGameIndexer(applicationContext)
        store = GameLibraryStore(applicationContext)
        managedGameStore = ManagedGameStore(applicationContext)
        loveGamePackager = LoveGamePackager(applicationContext)
        runtimePackageManager = RuntimePackageManager(applicationContext)
        runtimeCatalogManager = RuntimeCatalogManager(applicationContext)
        runtimeProfileStore = RuntimeProfileStore(applicationContext)
        runtimeVersionStore = RuntimeVersionStore(applicationContext)
        runtimeServiceDiscovery = RuntimeServiceDiscovery(applicationContext)
        runtimeSessionLauncher = RuntimeSessionLauncher(applicationContext)
        compatibilityRecipeManager = CompatibilityRecipeManager(applicationContext)
        mkxpRuntimeSaveStore = MkxpRuntimeSaveStore(applicationContext)
        library += store.load()
        preferredRuntimeIds.putAll(runtimeProfileStore.load())
        runtimeVersionPins.putAll(runtimeVersionStore.load())
        preparedGameIds += library.filter { managedGameStore.find(it) != null }.map(ImportedGame::id)
        refreshCompatibilityRecipes()
        refreshWebSessions()
        installedCatalog = runtimeCatalogManager.readVerified()
        setContent {
            AndroidPortTheme {
                LibraryScreen(
                    games = library,
                    preparedGameIds = preparedGameIds,
                    installedRuntimes = installedRuntimes,
                    runtimeServiceResolutions = runtimeServiceResolutions,
                    installedCatalog = installedCatalog,
                    runtimeVersionPins = runtimeVersionPins,
                    trustedReleaseKeysConfigured = runtimePackageManager.hasTrustedReleaseKeys,
                    compatibilityRecipes = compatibilityRecipes,
                    compatibilityRecipeVersions = compatibilityRecipeVersions,
                    trustedRecipeKeysConfigured = compatibilityRecipeManager.hasTrustedRecipeKeys,
                    runtimeRoutes = runtimeRoutes,
                    preferredRuntimeIds = preferredRuntimeIds,
                    lastWebSessions = lastWebSessions,
                    status = status,
                    onFolder = { import(it, ImportMode.FOLDER) },
                    onArchive = { import(it, ImportMode.ARCHIVE) },
                    onFile = { import(it, ImportMode.FILE) },
                    onPrepare = ::prepare,
                    onRescan = { game -> import(game.sourceUri, game.sourceKind.importMode()) },
                    onLoveLaunch = ::launchExternalLove,
                    onRuntimePackage = ::installRuntimePackage,
                    onRuntimeCatalog = ::installRuntimeCatalog,
                    onInstallCatalogRuntime = ::installCatalogRuntime,
                    onRuntimeVersion = ::setRuntimeVersion,
                    onRuntimeInstall = ::requestRuntimeInstall,
                    onCompatibilityRecipe = ::installCompatibilityRecipe,
                    onCompatibilityRollback = ::rollbackCompatibilityRecipe,
                    onPreferredRuntime = ::setPreferredRuntime,
                    onExportWebSave = ::exportWebSave,
                    onImportWebSave = ::importWebSave,
                    onExportMkxpSave = ::exportMkxpSave,
                    onImportMkxpSave = ::importMkxpSave,
                    onExportCompatibilityReport = ::exportCompatibilityReport,
                    onLaunch = ::launchSelectedRuntime,
                    onRuntimeLaunch = ::launchSelectedRuntime,
                )
            }
        }
    }

    override fun onDestroy() {
        val sessions = synchronized(activeRuntimeSessions) {
            activeRuntimeSessions.values.toList().also { activeRuntimeSessions.clear() }
        }
        sessions.forEach(ActiveRuntimeSession::close)
        scanExecutor.shutdownNow()
        super.onDestroy()
    }

    private fun import(uri: Uri, mode: ImportMode) {
        try {
            contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        } catch (_: SecurityException) {
            // Some providers grant access for the current session but do not support persistence.
        }

        val displayName = indexer.displayName(uri)
        status = getString(R.string.scanning, displayName)
        scanExecutor.execute {
            runCatching {
                when (mode) {
                    ImportMode.FOLDER -> indexer.indexTree(uri)
                    ImportMode.ARCHIVE -> indexer.indexArchive(uri)
                    ImportMode.FILE -> indexer.indexFile(uri)
                }
            }.onSuccess { game ->
                runOnUiThread {
                    val existing = library.firstOrNull { it.sourceUri == game.sourceUri }
                    val updatedGame = existing?.let { game.copy(id = it.id) } ?: game
                    library.filter { it.sourceUri == updatedGame.sourceUri }
                        .map(ImportedGame::id)
                        .forEach(preparedGameIds::remove)
                    library.removeAll { it.sourceUri == updatedGame.sourceUri }
                    library += updatedGame
                    store.save(library)
                    preferredRuntimeIds[updatedGame.id]?.let { preferred ->
                        if (updatedGame.detection.primary.runtimeCandidates.none { it.runtimeId == preferred }) {
                            runtimeProfileStore.setPreferredRuntime(updatedGame.id, null)
                            preferredRuntimeIds.remove(updatedGame.id)
                        }
                    }
                    refreshRuntimeRoutes()
                    status = null
                }
            }.onFailure { error ->
                runOnUiThread {
                    status = getString(R.string.scan_failed, displayName, error.message ?: error.javaClass.simpleName)
                }
            }
        }
    }

    private fun prepare(game: ImportedGame) {
        status = getString(R.string.preparing, game.title)
        scanExecutor.execute {
            runCatching { managedGameStore.prepare(game) }
                .onSuccess {
                    runOnUiThread {
                        preparedGameIds.remove(game.id)
                        preparedGameIds += game.id
                        status = null
                    }
                }
                .onFailure { error ->
                    runOnUiThread {
                        status = getString(
                            R.string.prepare_failed,
                            game.title,
                            error.message ?: error.javaClass.simpleName,
                        )
                    }
                }
        }
    }

    override fun onResume() {
        super.onResume()
        if (::store.isInitialized) {
            refreshWebSessions()
            refreshInstalledRuntimes()
            refreshRuntimeCatalog()
        }
    }

    private fun refreshInstalledRuntimes() {
        if (!::runtimePackageManager.isInitialized || scanExecutor.isShutdown) return
        scanExecutor.execute {
            runCatching {
                val verified = runtimePackageManager.listVerified()
                verified to verified.map { runtimeServiceDiscovery.resolve(it) }
            }
                .onSuccess { verified ->
                    runOnUiThread { replaceInstalledRuntimes(verified.first, verified.second) }
                }
        }
    }

    private fun replaceInstalledRuntimes(
        verified: List<InstalledRuntimeArtifact>,
        resolutions: List<RuntimeServiceResolution>,
    ) {
        installedRuntimes.clear()
        installedRuntimes += verified
        runtimeServiceResolutions.clear()
        resolutions.forEach { resolution ->
            runtimeServiceResolutions[runtimeKey(resolution.artifact)] = resolution
        }
        val available = verified.groupBy { it.manifest.runtimeId }
            .mapValues { (_, runtimes) -> runtimes.map { it.manifest.runtimeVersion }.toSet() }
        runtimeVersionPins.toMap().forEach { (runtimeId, version) ->
            if (version !in available[runtimeId].orEmpty()) {
                runCatching { runtimeVersionStore.set(runtimeId, null) }
                    .onSuccess { runtimeVersionPins.remove(runtimeId) }
            }
        }
        refreshRuntimeRoutes()
    }

    private fun refreshRuntimeCatalog() {
        if (!::runtimeCatalogManager.isInitialized || scanExecutor.isShutdown) return
        scanExecutor.execute {
            val catalog = runtimeCatalogManager.readVerified()
            runOnUiThread { installedCatalog = catalog }
        }
    }

    private fun refreshCompatibilityRecipes() {
        if (!::compatibilityRecipeManager.isInitialized || scanExecutor.isShutdown) return
        scanExecutor.execute {
            val recipes = runCatching { compatibilityRecipeManager.activeRecipes() }.getOrDefault(emptyList())
            val versions = recipes.associate { recipe ->
                recipe.recipe.adapterId to runCatching {
                    compatibilityRecipeManager.listVersions(recipe.recipe.adapterId)
                }.getOrDefault(emptyList())
            }
            runOnUiThread {
                compatibilityRecipes.clear()
                compatibilityRecipes += recipes
                compatibilityRecipeVersions.clear()
                compatibilityRecipeVersions.putAll(versions)
                refreshRuntimeRoutes()
            }
        }
    }

    private fun installCompatibilityRecipe(uri: Uri) {
        status = getString(R.string.installing_compatibility_recipe)
        scanExecutor.execute {
            runCatching { compatibilityRecipeManager.install(contentResolver, uri) }
                .onSuccess { report -> runOnUiThread { applyCompatibilityRecipeReport(report) } }
                .onFailure { error -> runOnUiThread {
                    status = getString(R.string.compatibility_recipe_failed, error.message ?: error.javaClass.simpleName)
                } }
        }
    }

    private fun rollbackCompatibilityRecipe(adapterId: String, recipeDigest: String) {
        val changed = runCatching { compatibilityRecipeManager.rollback(adapterId, recipeDigest) }.getOrDefault(false)
        if (changed) {
            status = getString(R.string.compatibility_recipe_rollback_done, adapterId)
            refreshCompatibilityRecipes()
        } else {
            status = getString(R.string.compatibility_recipe_rollback_failed, adapterId)
        }
    }

    private fun applyCompatibilityRecipeReport(report: CompatibilityRecipeInstallResult) {
        val installed = report.installed
        if (report.verification.trusted && installed != null) {
            compatibilityRecipes.removeAll { it.recipe.adapterId == installed.recipe.adapterId }
            compatibilityRecipes.add(installed)
            compatibilityRecipeVersions[installed.recipe.adapterId] = runCatching {
                compatibilityRecipeManager.listVersions(installed.recipe.adapterId)
            }.getOrDefault(emptyList())
            refreshRuntimeRoutes()
        }
        status = if (report.verification.trusted && installed != null) {
            getString(R.string.compatibility_recipe_installed, installed.recipe.adapterId)
        } else {
            getString(
                R.string.compatibility_recipe_rejected,
                report.verification.decision.name,
                report.verification.detail,
            )
        }
    }

    private fun refreshRuntimeRoutes() {
        runtimeRoutes.clear()
        val installed = BuiltinRuntimeRegistry.runtimes + installedRuntimes.map { runtime ->
            val resolution = runtimeServiceResolutions[runtimeKey(runtime)]
            InstalledRuntime(
                manifest = runtime.manifest,
                verified = runtime.verification.trusted,
                runnable = resolution?.runnable == true,
                unavailableDetail = resolution?.detail ?: "runtime service has not been discovered",
            )
        }
        val device = currentRuntimeDeviceProfile()
        val recipes = compatibilityRecipes.toList()
        compatibilityOverlays.clear()
        library.forEach { game ->
            val applied = runCatching { compatibilityRecipeManager.apply(game, recipes) }.getOrNull()
            applied?.let { compatibilityOverlays[game.id] = it }
            val candidates = applied?.let { value ->
                buildList {
                    add(RuntimeCandidate(value.overlay.runtimeId, 110, "trusted compatibility adapter ${value.overlay.adapterId}"))
                    value.overlay.fallbackRuntimeId?.let { fallback ->
                        add(RuntimeCandidate(fallback, 100, "compatibility adapter fallback ${value.overlay.adapterId}"))
                    }
                    addAll(game.detection.primary.runtimeCandidates.filterNot { candidate ->
                        candidate.runtimeId == value.overlay.runtimeId || candidate.runtimeId == value.overlay.fallbackRuntimeId
                    })
                }
            } ?: game.detection.primary.runtimeCandidates
            runtimeRoutes[game.id] = RuntimeRoutePlanner.plan(
                engine = game.detection.primary.engine,
                candidates = candidates,
                installedRuntimes = installed,
                device = device,
                preferredRuntimeId = preferredRuntimeIds[game.id],
                preferredRuntimeVersions = runtimeVersionPins,
                runtimeVersionConstraints = applied?.overlay?.runtimeVersionConstraint?.let { constraint ->
                    mapOf(applied.overlay.runtimeId to constraint)
                }.orEmpty(),
            )
        }
    }

    private fun requestRuntimeInstall(artifact: InstalledRuntimeArtifact) {
        val resolution = runtimeServiceResolutions[runtimeKey(artifact)]
        if (resolution?.canRequestInstall != true) {
            status = getString(R.string.runtime_android_install_unavailable)
            return
        }
        runCatching { startActivity(runtimeServiceDiscovery.installationIntent(artifact)) }
            .onSuccess { status = getString(R.string.runtime_android_install_requested) }
            .onFailure { error ->
                status = getString(
                    R.string.runtime_android_install_failed,
                    error.message ?: error.javaClass.simpleName,
                )
            }
    }

    private fun launchSelectedRuntime(game: ImportedGame) {
        val route = runtimeRoutes[game.id]?.selected
        val entryPoint = game.detection.primary.entryPoint
        val prepared = managedGameStore.find(game)
        if (route == null || entryPoint == null || prepared == null) {
            status = getString(R.string.runtime_launch_unavailable)
            return
        }
        val resolution = runtimeServiceResolutions[runtimeKey(route.runtime)]
        val target = BuiltinWebRuntimeTargets.find(
            applicationContext,
            route.runtime.manifest.runtimeId,
        ) ?: resolution?.takeIf(RuntimeServiceResolution::runnable)?.target
        if (target == null) {
            status = getString(R.string.runtime_launch_unavailable)
            return
        }
        val versionId = FingerprintComputer.contentVersionId(game.fingerprint)
        val applied = compatibilityOverlays[game.id]
        val overlay = applied?.overlay?.takeIf { value ->
            value.runtimeId == route.runtime.manifest.runtimeId
        }
        val request = RuntimeLaunchRequest(
            protocolVersion = RUNTIME_SESSION_PROTOCOL_VERSION,
            gameId = game.id,
            fingerprint = game.fingerprint,
            contentUri = GameContentProvider.rootUri(game.id, versionId).toString(),
            entryPoint = entryPoint,
            inputProfileId = overlay?.inputProfileId ?: if (
                game.detection.primary.engine == EngineKind.RPG_MAKER_MV ||
                game.detection.primary.engine == EngineKind.RPG_MAKER_MZ
            ) {
                DefaultInputProfiles.rpgMaker.profileId
            } else {
                null
            },
            runtimeOptions = overlay?.runtimeOptions.orEmpty(),
            launchArguments = overlay?.launchArguments.orEmpty(),
            compatibilityOverlay = overlay?.let { value ->
                RuntimeCompatibilityOverlay(
                    adapterId = value.adapterId,
                    recipeDigest = value.recipeDigest,
                    disabledPluginPaths = value.disabledPluginPaths.toList(),
                    savePaths = value.savePaths,
                )
            },
        )
        val probeRequest = RuntimeProbeRequest(
            protocolVersion = RUNTIME_SESSION_PROTOCOL_VERSION,
            engine = game.detection.primary.engine,
            architecture = game.detection.primary.architecture,
            fingerprint = game.fingerprint,
            indexedFiles = game.indexedFiles,
            compatibilityRecipeId = overlay?.adapterId,
        )
        status = getString(R.string.runtime_launching, route.runtime.manifest.displayName)
        val terminalState = AtomicReference<RuntimeSessionState?>(null)
        scanExecutor.execute {
            synchronized(activeRuntimeSessions) { activeRuntimeSessions.remove(game.id) }?.close()
            val result = runtimeSessionLauncher.launch(target, probeRequest, request) { event ->
                if (event is RuntimeSessionEvent.StateChanged && event.snapshot.state.isTerminal()) {
                    terminalState.set(event.snapshot.state)
                    if (!scanExecutor.isShutdown) {
                        runCatching {
                            scanExecutor.execute {
                                synchronized(activeRuntimeSessions) { activeRuntimeSessions.remove(game.id) }?.close()
                            }
                        }
                    }
                    runOnUiThread {
                        status = getString(
                            R.string.runtime_session_finished,
                            event.snapshot.state.name.lowercase(),
                        )
                    }
                }
            }
            val resultStatus = when (result) {
                is RuntimeSessionLaunchResult.Started -> {
                    val ended = terminalState.get()
                    if (ended != null) {
                        result.session.close()
                        getString(R.string.runtime_session_finished, ended.name.lowercase())
                    } else {
                        synchronized(activeRuntimeSessions) { activeRuntimeSessions[game.id] = result.session }
                        getString(R.string.runtime_launch_started, route.runtime.manifest.displayName)
                    }
                }
                is RuntimeSessionLaunchResult.Rejected -> getString(
                    R.string.runtime_launch_failed,
                    result.code,
                    result.detail,
                )
            }
            runOnUiThread { status = resultStatus }
        }
    }

    private fun runtimeKey(artifact: InstalledRuntimeArtifact): String =
        runtimeCoordinateKey(artifact.manifest.runtimeId, artifact.manifest.runtimeVersion)

    private fun runtimeKey(runtime: InstalledRuntime): String =
        runtimeCoordinateKey(runtime.manifest.runtimeId, runtime.manifest.runtimeVersion)

    private fun setRuntimeVersion(runtimeId: String, version: String?) {
        runCatching { runtimeVersionStore.set(runtimeId, version) }
            .onSuccess {
                if (version == null) runtimeVersionPins.remove(runtimeId)
                else runtimeVersionPins[runtimeId] = version
                refreshRuntimeRoutes()
            }
            .onFailure { error ->
                status = getString(
                    R.string.runtime_version_save_failed,
                    error.message ?: error.javaClass.simpleName,
                )
            }
    }

    private fun setPreferredRuntime(game: ImportedGame, runtimeId: String?) {
        runCatching { runtimeProfileStore.setPreferredRuntime(game.id, runtimeId) }
            .onSuccess {
                if (runtimeId == null) preferredRuntimeIds.remove(game.id)
                else preferredRuntimeIds[game.id] = runtimeId
                refreshRuntimeRoutes()
            }
            .onFailure { error ->
                status = getString(
                    R.string.runtime_profile_save_failed,
                    error.message ?: error.javaClass.simpleName,
                )
            }
    }

    private fun exportWebSave(game: ImportedGame, uri: Uri) {
        status = getString(R.string.exporting_web_save, game.title)
        scanExecutor.execute {
            val buildId = FingerprintComputer.contentVersionId(game.fingerprint)
            val exported = runCatching {
                val saveStore = WebRuntimeSaveStore(applicationContext)
                if (saveStore.read(game.id, buildId) == null) {
                    false
                } else {
                    contentResolver.openOutputStream(uri, "wt")?.use { output ->
                        saveStore.export(game.id, buildId, output)
                    } ?: false
                }
            }.getOrDefault(false)
            runOnUiThread {
                status = if (exported) {
                    getString(R.string.web_save_exported, game.title)
                } else {
                    getString(R.string.web_save_export_failed, game.title)
                }
            }
        }
    }

    private fun importWebSave(game: ImportedGame, uri: Uri) {
        status = getString(R.string.importing_web_save, game.title)
        scanExecutor.execute {
            val buildId = FingerprintComputer.contentVersionId(game.fingerprint)
            val imported = runCatching {
                contentResolver.openInputStream(uri)?.use { input ->
                    WebRuntimeSaveStore(applicationContext).import(game.id, buildId, input)
                } ?: false
            }.getOrDefault(false)
            runOnUiThread {
                status = if (imported) {
                    getString(R.string.web_save_imported, game.title)
                } else {
                    getString(R.string.web_save_import_failed, game.title)
                }
            }
        }
    }

    private fun exportMkxpSave(game: ImportedGame, uri: Uri) {
        status = getString(R.string.exporting_mkxp_save, game.title)
        scanExecutor.execute {
            val buildId = FingerprintComputer.contentVersionId(game.fingerprint)
            val exported = runCatching {
                contentResolver.openOutputStream(uri, "wb")?.use { output ->
                    mkxpRuntimeSaveStore.export(game.id, buildId, output)
                } ?: false
            }.getOrDefault(false)
            runOnUiThread {
                status = if (exported) {
                    getString(R.string.mkxp_save_exported, game.title)
                } else {
                    getString(R.string.mkxp_save_export_failed, game.title)
                }
            }
        }
    }

    private fun importMkxpSave(game: ImportedGame, uri: Uri) {
        if (synchronized(activeRuntimeSessions) { game.id in activeRuntimeSessions }) {
            status = getString(R.string.mkxp_save_import_running, game.title)
            return
        }
        status = getString(R.string.importing_mkxp_save, game.title)
        scanExecutor.execute {
            val running = synchronized(activeRuntimeSessions) { game.id in activeRuntimeSessions }
            val buildId = FingerprintComputer.contentVersionId(game.fingerprint)
            val imported = !running && runCatching {
                contentResolver.openInputStream(uri)?.use { input ->
                    mkxpRuntimeSaveStore.import(game.id, buildId, input)
                } ?: false
            }.getOrDefault(false)
            runOnUiThread {
                status = when {
                    running -> getString(R.string.mkxp_save_import_running, game.title)
                    imported -> getString(R.string.mkxp_save_imported, game.title)
                    else -> getString(R.string.mkxp_save_import_failed, game.title)
                }
            }
        }
    }

    private fun exportCompatibilityReport(game: ImportedGame, uri: Uri) {
        status = getString(R.string.exporting_compatibility_report, game.title)
        val route = runtimeRoutes[game.id]
        val session = lastWebSessions[game.id]
        val device = currentRuntimeDeviceProfile()
        val runtimes = installedRuntimes.toList()
        scanExecutor.execute {
            val exported = runCatching {
                contentResolver.openOutputStream(uri, "wt")?.use { output ->
                    CompatibilityReportWriter.write(
                        output = output,
                        appVersion = BuildConfig.VERSION_NAME,
                        game = game,
                        route = route,
                        session = session,
                        device = device,
                        installedRuntimes = runtimes,
                    )
                } != null
            }.getOrDefault(false)
            runOnUiThread {
                status = if (exported) {
                    getString(R.string.compatibility_report_exported, game.title)
                } else {
                    getString(R.string.compatibility_report_export_failed, game.title)
                }
            }
        }
    }

    private fun installRuntimePackage(uri: Uri) {
        status = getString(R.string.installing_runtime_package)
        scanExecutor.execute {
            runCatching { runtimePackageManager.install(contentResolver, uri) }
                .onSuccess { report ->
                    runOnUiThread { applyRuntimePackageReport(report) }
                }
                .onFailure { error ->
                    runOnUiThread {
                        status = getString(
                            R.string.runtime_package_failed,
                            error.message ?: error.javaClass.simpleName,
                        )
                    }
                }
        }
    }

    private fun installCatalogRuntime(requested: RuntimeCatalogEntry) {
        status = getString(
            R.string.downloading_catalog_runtime,
            requested.runtimeId,
            requested.runtimeVersion,
        )
        scanExecutor.execute {
            val entry = runtimeCatalogManager.findVerifiedEntry(requested.runtimeId, requested.runtimeVersion)
            if (entry == null || entry != requested) {
                runOnUiThread { status = getString(R.string.runtime_catalog_entry_unavailable) }
                return@execute
            }
            runCatching { runtimePackageManager.installFromCatalog(entry) }
                .onSuccess { report -> runOnUiThread { applyRuntimePackageReport(report) } }
                .onFailure { error ->
                    runOnUiThread {
                        status = getString(
                            R.string.runtime_catalog_download_failed,
                            error.message ?: error.javaClass.simpleName,
                        )
                    }
                }
        }
    }

    private fun applyRuntimePackageReport(report: RuntimePackageInstallReport) {
        if (report.result.verification.trusted) refreshInstalledRuntimes()
        status = when {
            report.activation?.installed == false -> getString(
                R.string.runtime_package_activation_failed,
                report.activation.code,
                report.activation.detail,
            )
            report.result.verification.trusted && report.installed != null -> getString(
                R.string.runtime_package_installed,
                report.installed.manifest.displayName,
                report.installed.manifest.runtimeVersion,
            )
            else -> getString(
                R.string.runtime_package_rejected,
                report.result.verification.decision.name,
                report.result.verification.detail,
            )
        }
    }

    private fun installRuntimeCatalog(uri: Uri) {
        status = getString(R.string.installing_runtime_catalog)
        scanExecutor.execute {
            runCatching { runtimeCatalogManager.install(contentResolver, uri) }
                .onSuccess { report ->
                    runOnUiThread {
                        val catalog = report.catalog
                        if (report.verification.trusted) installedCatalog = catalog
                        status = if (report.verification.trusted && catalog != null) {
                            getString(
                                R.string.runtime_catalog_installed,
                                catalog.entries.size,
                            )
                        } else {
                            getString(
                                R.string.runtime_catalog_rejected,
                                report.verification.decision.name,
                                report.verification.detail,
                            )
                        }
                    }
                }
                .onFailure { error ->
                    runOnUiThread {
                        status = getString(
                            R.string.runtime_catalog_failed,
                            error.message ?: error.javaClass.simpleName,
                        )
                    }
                }
        }
    }

    private fun refreshWebSessions() {
        lastWebSessions.clear()
        library.forEach { game ->
            WebRuntimeSessionJournal.readLatest(applicationContext, game.id)?.let { summary ->
                lastWebSessions[game.id] = summary
            }
        }
    }

    private fun launchExternalLove(game: ImportedGame) {
        if (!LoveExternalRuntime.isInstalled(this)) {
            status = getString(R.string.love_runtime_missing)
            return
        }
        status = getString(R.string.preparing_love, game.title)
        scanExecutor.execute {
            runCatching {
                val directUri = LoveExternalRuntime.directUri(game)
                var newlyPrepared = false
                val payload = if (directUri == null) {
                    managedGameStore.find(game) ?: run {
                        newlyPrepared = true
                        managedGameStore.prepare(game).directory
                    }
                } else {
                    null
                }
                val sourceUri = loveGamePackager.ensureUri(game, payload)
                val intent = LoveExternalRuntime.intent(this, game, sourceUri)
                    ?: throw ActivityNotFoundException("the installed LГ–VE runtime cannot receive this game")
                LoveLaunch(intent, newlyPrepared)
            }.onSuccess { launch ->
                runOnUiThread {
                    if (launch.newlyPrepared && game.id !in preparedGameIds) {
                        preparedGameIds += game.id
                    }
                    status = null
                    try {
                        startActivity(Intent.createChooser(launch.intent, getString(R.string.choose_love_runtime)))
                    } catch (_: ActivityNotFoundException) {
                        status = getString(R.string.love_runtime_missing)
                    }
                }
            }.onFailure { error ->
                runOnUiThread {
                    status = getString(
                        R.string.love_package_failed,
                        game.title,
                        error.message ?: error.javaClass.simpleName,
                    )
                }
            }
        }
    }

    private data class LoveLaunch(val intent: Intent, val newlyPrepared: Boolean)
}

@Composable
private fun LibraryScreen(
    games: List<ImportedGame>,
    preparedGameIds: List<String>,
    installedRuntimes: List<InstalledRuntimeArtifact>,
    runtimeServiceResolutions: Map<String, RuntimeServiceResolution>,
    installedCatalog: RuntimeCatalog?,
    runtimeVersionPins: Map<String, String>,
    trustedReleaseKeysConfigured: Boolean,
    compatibilityRecipes: List<InstalledCompatibilityRecipe>,
    compatibilityRecipeVersions: Map<String, List<InstalledCompatibilityRecipe>>,
    trustedRecipeKeysConfigured: Boolean,
    runtimeRoutes: Map<String, RuntimeRoutePlan>,
    preferredRuntimeIds: Map<String, String>,
    lastWebSessions: Map<String, WebRuntimeSessionSummary>,
    status: String?,
    onFolder: (Uri) -> Unit,
    onArchive: (Uri) -> Unit,
    onFile: (Uri) -> Unit,
    onPrepare: (ImportedGame) -> Unit,
    onRescan: (ImportedGame) -> Unit,
    onLoveLaunch: (ImportedGame) -> Unit,
    onRuntimePackage: (Uri) -> Unit,
    onRuntimeCatalog: (Uri) -> Unit,
    onInstallCatalogRuntime: (RuntimeCatalogEntry) -> Unit,
    onRuntimeVersion: (String, String?) -> Unit,
    onRuntimeInstall: (InstalledRuntimeArtifact) -> Unit,
    onCompatibilityRecipe: (Uri) -> Unit,
    onCompatibilityRollback: (String, String) -> Unit,
    onPreferredRuntime: (ImportedGame, String?) -> Unit,
    onExportWebSave: (ImportedGame, Uri) -> Unit,
    onImportWebSave: (ImportedGame, Uri) -> Unit,
    onExportMkxpSave: (ImportedGame, Uri) -> Unit,
    onImportMkxpSave: (ImportedGame, Uri) -> Unit,
    onExportCompatibilityReport: (ImportedGame, Uri) -> Unit,
    onLaunch: (ImportedGame) -> Unit,
    onRuntimeLaunch: (ImportedGame) -> Unit,
) {
    val folderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        uri?.let(onFolder)
    }
    val archivePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let(onArchive)
    }
    val filePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let(onFile)
    }
    val runtimePackagePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let(onRuntimePackage)
    }
    val runtimeCatalogPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let(onRuntimeCatalog)
    }
    val compatibilityRecipePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let(onCompatibilityRecipe)
    }
    var pendingSaveExport by remember { mutableStateOf<ImportedGame?>(null) }
    var pendingSaveImport by remember { mutableStateOf<ImportedGame?>(null) }
    val saveExportPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/octet-stream"),
    ) { uri ->
        val game = pendingSaveExport
        pendingSaveExport = null
        if (game != null && uri != null) onExportWebSave(game, uri)
    }
    val saveImportPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val game = pendingSaveImport
        pendingSaveImport = null
        if (game != null && uri != null) onImportWebSave(game, uri)
    }
    var pendingMkxpSaveExport by remember { mutableStateOf<ImportedGame?>(null) }
    var pendingMkxpSaveImport by remember { mutableStateOf<ImportedGame?>(null) }
    val mkxpSaveExportPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/octet-stream"),
    ) { uri ->
        val game = pendingMkxpSaveExport
        pendingMkxpSaveExport = null
        if (game != null && uri != null) onExportMkxpSave(game, uri)
    }
    val mkxpSaveImportPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val game = pendingMkxpSaveImport
        pendingMkxpSaveImport = null
        if (game != null && uri != null) onImportMkxpSave(game, uri)
    }
    var pendingReportExport by remember { mutableStateOf<ImportedGame?>(null) }
    val reportExportPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json"),
    ) { uri ->
        val game = pendingReportExport
        pendingReportExport = null
        if (game != null && uri != null) onExportCompatibilityReport(game, uri)
    }

    Surface(modifier = Modifier.fillMaxSize()) {
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(horizontal = 20.dp, vertical = 28.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            item {
                Text(
                    text = stringResource(R.string.screen_title),
                    style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.Bold,
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    text = stringResource(R.string.screen_subtitle),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(18.dp))
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        modifier = Modifier.fillMaxWidth(),
                        onClick = { folderPicker.launch(null) },
                    ) {
                        Text(stringResource(R.string.choose_folder))
                    }
                    Button(
                        modifier = Modifier.fillMaxWidth(),
                        onClick = {
                        archivePicker.launch(
                            arrayOf(
                                "application/zip",
                                "application/x-7z-compressed",
                                "application/x-tar",
                                "application/gzip",
                                "application/x-bzip2",
                                "application/x-xz",
                                "application/octet-stream",
                            ),
                        )
                    }) {
                        Text(stringResource(R.string.choose_archive))
                    }
                    Button(
                        modifier = Modifier.fillMaxWidth(),
                        onClick = { filePicker.launch(arrayOf("*/*")) },
                    ) {
                        Text(stringResource(R.string.choose_file))
                    }
                }
                Spacer(Modifier.height(18.dp))
                RuntimePackagesPanel(
                    installedRuntimes = installedRuntimes,
                    runtimeServiceResolutions = runtimeServiceResolutions,
                    installedCatalog = installedCatalog,
                    runtimeVersionPins = runtimeVersionPins,
                    trustedReleaseKeysConfigured = trustedReleaseKeysConfigured,
                    onInstall = {
                        runtimePackagePicker.launch(
                            arrayOf("application/zip", "application/octet-stream"),
                        )
                    },
                    onCatalog = {
                        runtimeCatalogPicker.launch(
                            arrayOf("application/octet-stream", "application/x-android-port-catalog"),
                        )
                    },
                    onInstallCatalogRuntime = onInstallCatalogRuntime,
                    onRuntimeVersion = onRuntimeVersion,
                    onRuntimeInstall = onRuntimeInstall,
                )
                CompatibilityRecipesPanel(
                    recipes = compatibilityRecipes,
                    versions = compatibilityRecipeVersions,
                    trustedKeysConfigured = trustedRecipeKeysConfigured,
                    onImport = { compatibilityRecipePicker.launch(arrayOf("application/zip", "application/octet-stream")) },
                    onRollback = onCompatibilityRollback,
                )
            }

            status?.let { message ->
                item {
                    Text(message, color = MaterialTheme.colorScheme.primary)
                }
            }

            if (games.isEmpty()) {
                item {
                    EmptyLibraryCard()
                }
            } else {
                items(games, key = ImportedGame::id) { game ->
                    GameCard(
                        game = game,
                        prepared = game.id in preparedGameIds,
                        runtimeRoute = runtimeRoutes[game.id],
                        preferredRuntimeId = preferredRuntimeIds[game.id],
                        lastWebSession = lastWebSessions[game.id],
                        onPrepare = { onPrepare(game) },
                        onRescan = { onRescan(game) },
                        onLoveLaunch = { onLoveLaunch(game) },
                        onPreferredRuntime = { runtimeId -> onPreferredRuntime(game, runtimeId) },
                        onExportWebSave = {
                            pendingSaveExport = game
                            saveExportPicker.launch(game.safeDocumentName() + ".apsave")
                        },
                        onImportWebSave = {
                            pendingSaveImport = game
                            saveImportPicker.launch(arrayOf("application/octet-stream"))
                        },
                        onExportMkxpSave = {
                            pendingMkxpSaveExport = game
                            mkxpSaveExportPicker.launch(game.safeDocumentName() + ".apmksave")
                        },
                        onImportMkxpSave = {
                            pendingMkxpSaveImport = game
                            mkxpSaveImportPicker.launch(arrayOf("application/octet-stream"))
                        },
                        onExportCompatibilityReport = {
                            pendingReportExport = game
                            reportExportPicker.launch(game.safeDocumentName() + ".compatibility.json")
                        },
                        onLaunch = { onLaunch(game) },
                        onRuntimeLaunch = { onRuntimeLaunch(game) },
                    )
                }
            }
        }
    }
}

@Composable
private fun CompatibilityRecipesPanel(
    recipes: List<InstalledCompatibilityRecipe>,
    versions: Map<String, List<InstalledCompatibilityRecipe>>,
    trustedKeysConfigured: Boolean,
    onImport: () -> Unit,
    onRollback: (String, String) -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
    ) {
        Column(modifier = Modifier.fillMaxWidth().padding(20.dp)) {
            Text(stringResource(R.string.compatibility_recipes_title), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(6.dp))
            Text(
                stringResource(if (trustedKeysConfigured) R.string.compatibility_recipes_trust_configured else R.string.compatibility_recipes_trust_missing),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(10.dp))
            OutlinedButton(onClick = onImport) {
                Text(stringResource(R.string.import_compatibility_recipe))
            }
            if (recipes.isEmpty()) {
                Spacer(Modifier.height(8.dp))
                Text(stringResource(R.string.no_compatibility_recipes), color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else {
                Spacer(Modifier.height(8.dp))
                recipes.forEach { installed ->
                    Text(
                        stringResource(R.string.installed_compatibility_recipe, installed.recipe.adapterId, installed.recipeDigest.take(12)),
                        color = MaterialTheme.colorScheme.primary,
                    )
                    versions[installed.recipe.adapterId].orEmpty()
                        .filterNot { version -> version.recipeDigest == installed.recipeDigest }
                        .forEach { version ->
                            OutlinedButton(onClick = { onRollback(installed.recipe.adapterId, version.recipeDigest) }) {
                                Text(stringResource(R.string.rollback_compatibility_recipe, version.recipeDigest.take(12)))
                            }
                        }
                }
            }
        }
    }
}

@Composable
private fun RuntimePackagesPanel(
    installedRuntimes: List<InstalledRuntimeArtifact>,
    runtimeServiceResolutions: Map<String, RuntimeServiceResolution>,
    installedCatalog: RuntimeCatalog?,
    runtimeVersionPins: Map<String, String>,
    trustedReleaseKeysConfigured: Boolean,
    onInstall: () -> Unit,
    onCatalog: () -> Unit,
    onInstallCatalogRuntime: (RuntimeCatalogEntry) -> Unit,
    onRuntimeVersion: (String, String?) -> Unit,
    onRuntimeInstall: (InstalledRuntimeArtifact) -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
    ) {
        Column(modifier = Modifier.fillMaxWidth().padding(20.dp)) {
            Text(
                text = stringResource(R.string.runtime_packages_title),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
            )
            Spacer(Modifier.height(6.dp))
            Text(
                text = stringResource(
                    if (trustedReleaseKeysConfigured) {
                        R.string.runtime_packages_trust_configured
                    } else {
                        R.string.runtime_packages_trust_missing
                    },
                ),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(10.dp))
            Button(onClick = onInstall) {
                Text(stringResource(R.string.install_runtime_package))
            }
            Spacer(Modifier.height(8.dp))
            OutlinedButton(onClick = onCatalog) {
                Text(stringResource(R.string.import_runtime_catalog))
            }
            installedCatalog?.let { catalog ->
                Spacer(Modifier.height(10.dp))
                Text(
                    stringResource(R.string.runtime_catalog_loaded, catalog.entries.size),
                    color = MaterialTheme.colorScheme.primary,
                )
                RuntimeCatalogControl(catalog, onInstallCatalogRuntime)
            }
            if (installedRuntimes.isNotEmpty()) {
                Spacer(Modifier.height(10.dp))
                Text(stringResource(R.string.installed_runtimes))
                installedRuntimes.groupBy { it.manifest.runtimeId }.toSortedMap().forEach { (runtimeId, runtimes) ->
                    runtimes.forEach { runtime ->
                        val resolution = runtimeServiceResolutions[
                            runtimeCoordinateKey(runtime.manifest.runtimeId, runtime.manifest.runtimeVersion)
                        ]
                        Text(
                            stringResource(
                                R.string.installed_runtime,
                                runtime.manifest.displayName,
                                runtime.manifest.runtimeVersion,
                            ),
                            color = MaterialTheme.colorScheme.primary,
                        )
                        Text(
                            resolution?.detail ?: stringResource(R.string.runtime_android_status_pending),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (resolution?.canRequestInstall == true) {
                            OutlinedButton(onClick = { onRuntimeInstall(runtime) }) {
                                Text(stringResource(R.string.install_runtime_android))
                            }
                        }
                    }
                    if (runtimes.size > 1) {
                        RuntimeVersionControl(
                            runtimeId = runtimeId,
                            versions = runtimes.map { it.manifest.runtimeVersion }.distinct(),
                            pinnedVersion = runtimeVersionPins[runtimeId],
                            onSelect = { version -> onRuntimeVersion(runtimeId, version) },
                        )
                    }
                }
            } else {
                Spacer(Modifier.height(10.dp))
                Text(
                    stringResource(R.string.no_verified_runtimes),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun RuntimeVersionControl(
    runtimeId: String,
    versions: List<String>,
    pinnedVersion: String?,
    onSelect: (String?) -> Unit,
) {
    var expanded by remember(runtimeId) { mutableStateOf(false) }
    Spacer(Modifier.height(6.dp))
    Box {
        OutlinedButton(onClick = { expanded = true }) {
            Text(
                stringResource(
                    R.string.runtime_version_selection,
                    pinnedVersion ?: stringResource(R.string.runtime_version_latest),
                ),
                maxLines = 2,
            )
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.runtime_version_latest)) },
                onClick = {
                    expanded = false
                    onSelect(null)
                },
            )
            versions.forEach { version ->
                DropdownMenuItem(
                    text = { Text("$runtimeId $version", maxLines = 2) },
                    onClick = {
                        expanded = false
                        onSelect(version)
                    },
                )
            }
        }
    }
}

@Composable
private fun RuntimeCatalogControl(
    catalog: RuntimeCatalog,
    onInstall: (RuntimeCatalogEntry) -> Unit,
) {
    var expanded by remember(catalog.catalogId, catalog.generatedAtEpochMillis) { mutableStateOf(false) }
    var selected by remember(catalog.catalogId, catalog.generatedAtEpochMillis) {
        mutableStateOf(catalog.entries.first())
    }
    Spacer(Modifier.height(8.dp))
    Box {
        OutlinedButton(onClick = { expanded = true }) {
            Text("${selected.runtimeId} ${selected.runtimeVersion}", maxLines = 2)
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            catalog.entries.forEach { entry ->
                DropdownMenuItem(
                    text = { Text("${entry.runtimeId} ${entry.runtimeVersion}", maxLines = 2) },
                    onClick = {
                        selected = entry
                        expanded = false
                    },
                )
            }
        }
    }
    Button(onClick = { onInstall(selected) }) {
        Text(stringResource(R.string.download_catalog_runtime))
    }
}

@Composable
private fun EmptyLibraryCard() {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
    ) {
        Text(
            text = stringResource(R.string.empty_library),
            modifier = Modifier.padding(22.dp),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun GameCard(
    game: ImportedGame,
    prepared: Boolean,
    runtimeRoute: RuntimeRoutePlan?,
    preferredRuntimeId: String?,
    lastWebSession: WebRuntimeSessionSummary?,
    onPrepare: () -> Unit,
    onRescan: () -> Unit,
    onLoveLaunch: () -> Unit,
    onPreferredRuntime: (String?) -> Unit,
    onExportWebSave: () -> Unit,
    onImportWebSave: () -> Unit,
    onExportMkxpSave: () -> Unit,
    onImportMkxpSave: () -> Unit,
    onExportCompatibilityReport: () -> Unit,
    onLaunch: () -> Unit,
    onRuntimeLaunch: () -> Unit,
) {
    val detection = game.detection.primary
    val localContext = LocalContext.current
    val selectedRuntimeId = runtimeRoute?.selected?.runtime?.manifest?.runtimeId
    val builtInRuntimeIds = BuiltinRuntimeRegistry.runtimes.map { it.manifest.runtimeId }.toSet()
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
    ) {
        Column(modifier = Modifier.fillMaxWidth().padding(20.dp)) {
            Text(game.title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(8.dp))
            Text(stringResource(R.string.detected_engine, detection.engine.displayName()))
            Text(stringResource(R.string.confidence, detection.confidence))
            detection.runtimeCandidates.firstOrNull()?.let { candidate ->
                Text(stringResource(R.string.runtime, candidate.runtimeId))
            }
            runtimeRoute?.selected?.let { route ->
                Text(
                    stringResource(
                        R.string.runtime_route_selected,
                        route.runtime.manifest.displayName,
                        route.runtime.manifest.runtimeVersion,
                    ),
                    color = MaterialTheme.colorScheme.primary,
                )
            } ?: runtimeRoute?.rejections?.take(2)?.forEach { rejection ->
                Text(
                    stringResource(
                        R.string.runtime_route_rejected,
                        rejection.runtimeId ?: "none",
                        rejection.code.name,
                    ),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (detection.runtimeCandidates.size > 1) {
                RuntimePreferenceControl(
                    candidates = detection.runtimeCandidates.map { it.runtimeId },
                    preferredRuntimeId = preferredRuntimeId,
                    onSelect = onPreferredRuntime,
                )
            }
            Text(stringResource(R.string.files_indexed, game.indexedFiles))
            if (game.detection.indexWarnings.isNotEmpty()) {
                Text(
                    stringResource(R.string.scan_warnings, game.detection.indexWarnings.size),
                    color = MaterialTheme.colorScheme.error,
                )
            }
            Spacer(Modifier.height(12.dp))
            if (prepared) {
                Text(
                    text = stringResource(R.string.prepared_locally),
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.SemiBold,
                )
                if (
                    detection.engine in WEB_ENGINES &&
                    detection.entryPoint != null &&
                    detection.runtimeCandidates.firstOrNull()?.runtimeId?.startsWith("web") == true
                ) {
                    Spacer(Modifier.height(8.dp))
                    Button(onClick = onLaunch) {
                        Text(stringResource(R.string.run_web_runtime))
                    }
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(
                        onClick = onExportWebSave,
                    ) {
                        Text(stringResource(R.string.export_web_save))
                    }
                    OutlinedButton(
                        onClick = onImportWebSave,
                    ) {
                        Text(stringResource(R.string.import_web_save))
                    }
                }
                if (detection.engine in MKXP_ENGINES && selectedRuntimeId == BUILTIN_MKXP_RUNTIME_ID) {
                    Spacer(Modifier.height(8.dp))
                    Button(onClick = onLaunch) {
                        Text(stringResource(R.string.run_mkxp_runtime))
                    }
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(onClick = onExportMkxpSave) {
                        Text(stringResource(R.string.export_mkxp_save))
                    }
                    OutlinedButton(onClick = onImportMkxpSave) {
                        Text(stringResource(R.string.import_mkxp_save))
                    }
                }
                if (selectedRuntimeId != null && selectedRuntimeId !in builtInRuntimeIds) {
                    Spacer(Modifier.height(8.dp))
                    Button(onClick = onRuntimeLaunch) {
                        Text(stringResource(R.string.run_selected_runtime))
                    }
                }
            } else {
                Button(onClick = onPrepare) {
                    Text(stringResource(R.string.prepare_locally))
                }
            }
            Spacer(Modifier.height(8.dp))
            OutlinedButton(onClick = onExportCompatibilityReport) {
                Text(stringResource(R.string.export_compatibility_report))
            }
            lastWebSession?.let { session ->
                Spacer(Modifier.height(8.dp))
                Text(
                    stringResource(
                        R.string.last_web_session,
                        session.state.name.lowercase().replaceFirstChar(Char::uppercaseChar),
                        session.diagnosticCount,
                    ),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                session.failureCode?.let { code ->
                    Text(stringResource(R.string.last_web_failure, code), color = MaterialTheme.colorScheme.error)
                }
            }
            if (LoveExternalRuntime.isInstalled(localContext) && detection.engine == EngineKind.LOVE) {
                Spacer(Modifier.height(8.dp))
                OutlinedButton(onClick = onLoveLaunch) {
                    Text(stringResource(R.string.run_external_love))
                }
            }
            Spacer(Modifier.height(8.dp))
            OutlinedButton(onClick = onRescan) {
                Text(stringResource(R.string.rescan_source))
            }
        }
    }
}

@Composable
private fun AndroidPortTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = if (isSystemInDarkTheme()) darkColorScheme() else lightColorScheme(),
        content = content,
    )
}

@Composable
private fun RuntimePreferenceControl(
    candidates: List<String>,
    preferredRuntimeId: String?,
    onSelect: (String?) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    Spacer(Modifier.height(8.dp))
    Box {
        OutlinedButton(onClick = { expanded = true }) {
            Text(
                stringResource(
                    R.string.runtime_preference,
                    preferredRuntimeId ?: stringResource(R.string.runtime_preference_auto),
                ),
            )
        }
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
        ) {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.runtime_preference_auto)) },
                onClick = {
                    expanded = false
                    onSelect(null)
                },
            )
            candidates.distinct().forEach { runtimeId ->
                DropdownMenuItem(
                    text = { Text(runtimeId) },
                    onClick = {
                        expanded = false
                        onSelect(runtimeId)
                    },
                )
            }
        }
    }
}

private fun EngineKind.displayName(): String = name
    .lowercase()
    .split('_')
    .joinToString(" ") { word -> word.replaceFirstChar { it.uppercaseChar() } }

private val WEB_ENGINES = setOf(
    EngineKind.HTML5,
    EngineKind.RPG_MAKER_MV,
    EngineKind.RPG_MAKER_MZ,
)

private const val BUILTIN_MKXP_RUNTIME_ID = "mkxp-rgss"

private val MKXP_ENGINES = setOf(
    EngineKind.RPG_MAKER_XP,
    EngineKind.RPG_MAKER_VX,
    EngineKind.RPG_MAKER_VX_ACE,
)

private fun currentRuntimeDeviceProfile(): RuntimeDeviceProfile {
    val abi = Build.SUPPORTED_ABIS
        .asSequence()
        .mapNotNull { value ->
            when (value) {
                "arm64-v8a" -> RuntimeAbi.ARM64_V8A
                "x86_64" -> RuntimeAbi.X86_64
                else -> null
            }
        }
        .firstOrNull()
    val pageSize = runCatching { Os.sysconf(OsConstants._SC_PAGESIZE).toInt() }
        .getOrDefault(0)
    return RuntimeDeviceProfile(Build.VERSION.SDK_INT, abi, pageSize)
}

private fun ImportedGame.safeDocumentName(): String = title
    .map { character ->
        if (character.isLetterOrDigit() || character in setOf('-', '_', '.')) character else '_'
    }
    .joinToString("")
    .trim('.', '_')
    .take(80)
    .ifBlank { "game" }
