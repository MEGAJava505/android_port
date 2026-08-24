package io.github.megajava505.androidport.runtimeapi

import io.github.megajava505.androidport.detection.EngineKind
import io.github.megajava505.androidport.detection.RuntimeCandidate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RuntimeRoutePlannerTest {
    private val device = RuntimeDeviceProfile(androidApi = 35, abi = RuntimeAbi.ARM64_V8A, nativePageSize = 16_384)

    @Test
    fun `selects the highest scoring verified compatible runtime`() {
        val plan = RuntimeRoutePlanner.plan(
            engine = EngineKind.HTML5,
            candidates = listOf(
                RuntimeCandidate("web-rpgm", 100, "preferred"),
                RuntimeCandidate("wine-box64", 50, "fallback"),
            ),
            installedRuntimes = listOf(
                installed("wine-box64", EngineKind.HTML5),
                installed("web-rpgm", EngineKind.HTML5),
            ),
            device = device,
        )

        assertEquals("web-rpgm", plan.selected?.runtime?.manifest?.runtimeId)
        assertTrue(plan.rejections.isEmpty())
    }

    @Test
    fun `skips incompatible primary and chooses a later fallback`() {
        val plan = RuntimeRoutePlanner.plan(
            engine = EngineKind.RPG_MAKER_MV,
            candidates = listOf(
                RuntimeCandidate("web-rpgm", 100, "preferred"),
                RuntimeCandidate("wine-x86", 60, "fallback"),
            ),
            installedRuntimes = listOf(
                installed("web-rpgm", EngineKind.RPG_MAKER_MV, minApi = 36),
                installed("wine-x86", EngineKind.RPG_MAKER_MV),
            ),
            device = device,
        )

        assertEquals("wine-x86", plan.selected?.runtime?.manifest?.runtimeId)
        assertEquals(RuntimeRouteRejectionCode.ANDROID_API_UNSUPPORTED, plan.rejections.single().code)
    }

    @Test
    fun `chooses the newest compatible version of one runtime id`() {
        val plan = RuntimeRoutePlanner.plan(
            engine = EngineKind.HTML5,
            candidates = listOf(RuntimeCandidate("web-rpgm", 100, "preferred")),
            installedRuntimes = listOf(
                installed("web-rpgm", EngineKind.HTML5, version = "1.2.0"),
                installed("web-rpgm", EngineKind.HTML5, version = "1.10.0"),
            ),
            device = device,
        )

        assertEquals("1.10.0", plan.selected?.runtime?.manifest?.runtimeVersion)
    }

    @Test
    fun `uses a pinned older runtime version for non destructive rollback`() {
        val plan = RuntimeRoutePlanner.plan(
            engine = EngineKind.HTML5,
            candidates = listOf(RuntimeCandidate("web-rpgm", 100, "preferred")),
            installedRuntimes = listOf(
                installed("web-rpgm", EngineKind.HTML5, version = "1.2.0"),
                installed("web-rpgm", EngineKind.HTML5, version = "1.10.0"),
            ),
            device = device,
            preferredRuntimeVersions = mapOf("web-rpgm" to "1.2.0"),
        )

        assertEquals("1.2.0", plan.selected?.runtime?.manifest?.runtimeVersion)
    }

    @Test
    fun `stale version pin falls back to the newest compatible version`() {
        val plan = RuntimeRoutePlanner.plan(
            engine = EngineKind.HTML5,
            candidates = listOf(RuntimeCandidate("web-rpgm", 100, "preferred")),
            installedRuntimes = listOf(
                installed("web-rpgm", EngineKind.HTML5, version = "1.2.0"),
                installed("web-rpgm", EngineKind.HTML5, version = "1.10.0"),
            ),
            device = device,
            preferredRuntimeVersions = mapOf("web-rpgm" to "0.9.0"),
        )

        assertEquals("1.10.0", plan.selected?.runtime?.manifest?.runtimeVersion)
    }

    @Test
    fun `does not route to an unverified or malformed runtime`() {
        val unverified = installed("web-rpgm", EngineKind.HTML5, verified = false)
        val malformed = installed("wine-box64", EngineKind.HTML5).copy(
            manifest = installed("wine-box64", EngineKind.HTML5).manifest.copy(artifactSha256 = "bad"),
        )

        val plan = RuntimeRoutePlanner.plan(
            engine = EngineKind.HTML5,
            candidates = listOf(
                RuntimeCandidate("web-rpgm", 100, "preferred"),
                RuntimeCandidate("wine-box64", 50, "fallback"),
            ),
            installedRuntimes = listOf(unverified, malformed),
            device = device,
        )

        assertNull(plan.selected)
        assertEquals(
            listOf(RuntimeRouteRejectionCode.UNVERIFIED_RUNTIME, RuntimeRouteRejectionCode.INVALID_MANIFEST),
            plan.rejections.map(RuntimeRouteRejection::code),
        )
    }

    @Test
    fun `skips a verified artifact without an executable service`() {
        val unavailable = installed("web-rpgm", EngineKind.HTML5).copy(
            runnable = false,
            unavailableDetail = "verified APK is not installed",
        )

        val plan = RuntimeRoutePlanner.plan(
            engine = EngineKind.HTML5,
            candidates = listOf(
                RuntimeCandidate("web-rpgm", 100, "preferred"),
                RuntimeCandidate("wine-box64", 50, "fallback"),
            ),
            installedRuntimes = listOf(unavailable, installed("wine-box64", EngineKind.HTML5)),
            device = device,
        )

        assertEquals("wine-box64", plan.selected?.runtime?.manifest?.runtimeId)
        assertEquals(RuntimeRouteRejectionCode.RUNTIME_NOT_RUNNABLE, plan.rejections.single().code)
        assertTrue(plan.rejections.single().detail.contains("not installed"))
    }

    @Test
    fun `reports no candidates without pretending that a runtime exists`() {
        val plan = RuntimeRoutePlanner.plan(EngineKind.UNKNOWN, emptyList(), emptyList(), device)

        assertNull(plan.selected)
        assertEquals(RuntimeRouteRejectionCode.NO_CANDIDATES, plan.rejections.single().code)
    }

    @Test
    fun rejectsAnUnknownDeviceAbi() {
        val plan = RuntimeRoutePlanner.plan(
            engine = EngineKind.HTML5,
            candidates = listOf(RuntimeCandidate("web-rpgm", 100, "preferred")),
            installedRuntimes = listOf(installed("web-rpgm", EngineKind.HTML5)),
            device = device.copy(abi = null),
        )

        assertNull(plan.selected)
        assertEquals(RuntimeRouteRejectionCode.ABI_UNSUPPORTED, plan.rejections.single().code)
    }

    @Test
    fun prefersTheProfileRuntimeBeforeAHigherScoredCandidate() {
        val plan = RuntimeRoutePlanner.plan(
            engine = EngineKind.HTML5,
            candidates = listOf(
                RuntimeCandidate("web-rpgm", 100, "automatic"),
                RuntimeCandidate("wine-box64", 20, "fallback"),
            ),
            installedRuntimes = listOf(
                installed("web-rpgm", EngineKind.HTML5),
                installed("wine-box64", EngineKind.HTML5),
            ),
            device = device,
            preferredRuntimeId = "wine-box64",
        )

        assertEquals("wine-box64", plan.selected?.runtime?.manifest?.runtimeId)
    }

    @Test
    fun `honors a recipe runtime version constraint before selecting a route`() {
        val plan = RuntimeRoutePlanner.plan(
            engine = EngineKind.HTML5,
            candidates = listOf(RuntimeCandidate("web-rpgm", 100, "adapter"), RuntimeCandidate("wine-box64", 50, "fallback")),
            installedRuntimes = listOf(
                installed("web-rpgm", EngineKind.HTML5, version = "1.0.0"),
                installed("web-rpgm", EngineKind.HTML5, version = "2.0.0"),
                installed("wine-box64", EngineKind.HTML5),
            ),
            device = device,
            runtimeVersionConstraints = mapOf("web-rpgm" to ">=1.5.0 <2.0.0"),
        )

        assertEquals("wine-box64", plan.selected?.runtime?.manifest?.runtimeId)
        assertTrue(plan.rejections.any { it.code == RuntimeRouteRejectionCode.RUNTIME_VERSION_UNSUPPORTED })
    }

    private fun installed(
        id: String,
        engine: EngineKind,
        minApi: Int = 29,
        abis: Set<RuntimeAbi> = setOf(RuntimeAbi.ARM64_V8A),
        verified: Boolean = true,
        version: String = "1.0.0",
    ) = InstalledRuntime(
        manifest = RuntimeManifest(
            schemaVersion = RUNTIME_MANIFEST_SCHEMA_VERSION,
            runtimeId = id,
            displayName = id,
            runtimeVersion = version,
            pluginApiVersion = RUNTIME_PLUGIN_API_VERSION,
            kind = RuntimeKind.SPECIALIZED,
            minAndroidApi = minApi,
            supportedAbis = abis,
            supportedEngines = setOf(engine),
            entryPointService = "io.github.megajava505.runtime.Service",
            capabilities = setOf(RuntimeCapability.LAUNCH),
            artifactSha256 = "0".repeat(64),
        ),
        verified = verified,
    )
}
