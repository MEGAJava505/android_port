package io.github.megajava505.androidport.detection

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class DetectorPipelineTest {
    private val pipeline = DetectorPipeline.default()

    @Test
    fun `detects RPG Maker MZ before generic HTML`() {
        val result = detect(
            "Game.exe",
            "www/index.html",
            "www/js/rmmz_core.js",
            "www/data/System.json",
        )

        assertEquals(EngineKind.RPG_MAKER_MZ, result.primary.engine)
        assertEquals("web-rpgm", result.primary.runtimeCandidates.first().runtimeId)
        assertTrue(result.alternatives.any { it.engine == EngineKind.HTML5 })
    }

    @Test
    fun `detects a modified VX Ace layout and retains Wine fallback`() {
        val result = detect(
            "Game.exe",
            "Game.ini",
            "System/RGSS301.dll",
            "Data/Scripts.rvdata2",
            "System/DesktopMouse.dll",
        )

        assertEquals(EngineKind.RPG_MAKER_VX_ACE, result.primary.engine)
        assertEquals(GuestArchitecture.X86, result.primary.architecture)
        assertEquals(listOf("mkxp-rgss", "wine-x86"), result.primary.runtimeCandidates.map { it.runtimeId })
    }

    @Test
    fun `RGSS project without Windows executable uses Game ini as entry point`() {
        val result = detect(
            "Game.ini",
            "Data/Scripts.rvdata2",
            "Audio/SE/smoke.wav",
        )

        assertEquals(EngineKind.RPG_MAKER_VX_ACE, result.primary.engine)
        assertEquals("Game.ini", result.primary.entryPoint)
        assertEquals("mkxp-rgss", result.primary.runtimeCandidates.first().runtimeId)
    }

    @Test
    fun `detects Unity Mono Windows build`() {
        val result = detect(
            "Example.exe",
            "UnityPlayer.dll",
            "Example_Data/globalgamemanagers",
            "Example_Data/Managed/Assembly-CSharp.dll",
            "MonoBleedingEdge/EmbedRuntime/mono-2.0-bdwgc.dll",
        )

        assertEquals(EngineKind.UNITY, result.primary.engine)
        assertEquals(100, result.primary.confidence)
        assertEquals("wine-box64", result.primary.runtimeCandidates.single().runtimeId)
        assertTrue(result.primary.evidence.single().description.contains("Mono"))
    }

    @Test
    fun `detects Unreal package`() {
        val result = detect(
            "Project.exe",
            "Project/Binaries/Win64/Project-Win64-Shipping.exe",
            "Project/Content/Paks/Project-Windows.pak",
        )

        assertEquals(EngineKind.UNREAL, result.primary.engine)
        assertEquals(GuestArchitecture.X86_64, result.primary.architecture)
    }

    @Test
    fun `detects RenPy archive`() {
        val result = detect(
            "Novel.exe",
            "renpy/common/00start.rpy",
            "game/archive.rpa",
        )

        assertEquals(EngineKind.RENPY, result.primary.engine)
        assertEquals("renpy-compatible", result.primary.runtimeCandidates.first().runtimeId)
    }

    @Test
    fun `unknown executable uses conservative Wine candidate`() {
        val result = detect("Mystery.exe", "data/assets.bin")

        assertEquals(EngineKind.WINDOWS, result.primary.engine)
        assertEquals(30, result.primary.confidence)
        assertEquals("wine-safe", result.primary.runtimeCandidates.single().runtimeId)
    }

    private fun detect(vararg paths: String): DetectionResult =
        pipeline.detect(GameFileIndex.fromPaths(paths.asList()))
}
