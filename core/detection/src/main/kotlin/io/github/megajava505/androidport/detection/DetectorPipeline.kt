package io.github.megajava505.androidport.detection

class DetectorPipeline(
    private val detectors: List<EngineDetector>,
) {
    fun detect(index: GameFileIndex): DetectionResult {
        val matches = detectors
            .mapNotNull { it.detect(index) }
            .sortedWith(compareByDescending<EngineMatch> { it.confidence }.thenBy { it.engine.name })

        val primary = matches.firstOrNull() ?: EngineMatch(
            engine = EngineKind.UNKNOWN,
            confidence = 0,
            entryPoint = null,
            evidence = emptyList(),
            runtimeCandidates = emptyList(),
        )

        return DetectionResult(
            primary = primary,
            alternatives = matches.drop(1),
            indexWarnings = index.warnings,
        )
    }

    companion object {
        fun default(): DetectorPipeline = DetectorPipeline(
            listOf(
                RenPyDetector,
                RpgMakerWebDetector,
                RpgMakerRgssDetector,
                RpgMakerLegacyDetector,
                LoveDetector,
                GodotDetector,
                UnityDetector,
                UnrealDetector,
                GameMakerDetector,
                WolfRpgDetector,
                KiriKiriDetector,
                FlashDetector,
                JavaDetector,
                HtmlDetector,
                WindowsDetector,
            ),
        )
    }
}

private object RenPyDetector : EngineDetector {
    override fun detect(index: GameFileIndex): EngineMatch? {
        val archive = index.firstPath { it.contains("/game/", true) && it.endsWith(".rpa", true) }
            ?: index.firstPath { it.startsWith("game/", true) && it.endsWith(".rpa", true) }
        val hasRenPyRuntime = index.hasFileName("renpy.exe") || index.hasFileName("renpy.py")
        if (archive == null && !hasRenPyRuntime) return null

        return match(
            engine = EngineKind.RENPY,
            confidence = if (archive != null && hasRenPyRuntime) 100 else 92,
            entryPoint = index.executableCandidates().firstOrNull { it.contains("renpy", true).not() },
            marker = archive ?: "renpy runtime",
            description = "Ren'Py game directory or archive",
            candidates = listOf(
                runtime("renpy-compatible", 100, "Ren'Py data can use a version-matched runtime"),
                runtime("wine-box64", 45, "Fallback for Windows-only Python modules"),
            ),
        )
    }
}

private object RpgMakerWebDetector : EngineDetector {
    override fun detect(index: GameFileIndex): EngineMatch? {
        val mz = index.firstPath { it.endsWith("/js/rmmz_core.js", true) || it.equals("js/rmmz_core.js", true) }
        val mv = index.firstPath { it.endsWith("/js/rpg_core.js", true) || it.equals("js/rpg_core.js", true) }
        val marker = mz ?: mv ?: return null
        val engine = if (mz != null) EngineKind.RPG_MAKER_MZ else EngineKind.RPG_MAKER_MV
        val root = marker.substringBeforeLast("/js/")
        val indexPath = if (root == marker) "index.html" else "$root/index.html"
        val hasIndex = index.hasExact(indexPath)

        return match(
            engine = engine,
            confidence = if (hasIndex) 100 else 90,
            entryPoint = indexPath.takeIf { hasIndex },
            marker = marker,
            description = "RPG Maker web runtime marker",
            candidates = listOf(
                runtime("web-rpgm", 100, "Run the web project without NW.js"),
                runtime("wine-box64", 50, "Fallback when Node/NW.js APIs are required"),
            ),
        )
    }
}

private object RpgMakerRgssDetector : EngineDetector {
    override fun detect(index: GameFileIndex): EngineMatch? {
        val (engine, scriptName) = when {
            index.hasFileName("Scripts.rvdata2") -> EngineKind.RPG_MAKER_VX_ACE to "Scripts.rvdata2"
            index.hasFileName("Scripts.rvdata") -> EngineKind.RPG_MAKER_VX to "Scripts.rvdata"
            index.hasFileName("Scripts.rxdata") -> EngineKind.RPG_MAKER_XP to "Scripts.rxdata"
            else -> return null
        }
        val scripts = index.firstPath { it.endsWith(scriptName, true) }
        val gameIni = index.firstPath { it.substringAfterLast('/').equals("Game.ini", true) }
        val hasGameIni = gameIni != null

        return match(
            engine = engine,
            confidence = if (hasGameIni) 98 else 88,
            // mkxp-z launches from project data and does not require the Windows player executable.
            entryPoint = index.executableCandidates().firstOrNull() ?: gameIni ?: scripts,
            architecture = GuestArchitecture.X86,
            marker = scripts ?: scriptName,
            description = "RGSS project data",
            candidates = listOf(
                runtime("mkxp-rgss", 100, "Use the specialized RGSS runtime"),
                runtime("wine-x86", 55, "Fallback for Win32API and Windows DLL dependencies"),
            ),
        )
    }
}

private object RpgMakerLegacyDetector : EngineDetector {
    override fun detect(index: GameFileIndex): EngineMatch? {
        val executable = index.firstPath { it.endsWith("RPG_RT.exe", true) } ?: return null
        val database = index.hasExtension(".ldb") || index.hasExtension(".lmt")
        return match(
            engine = EngineKind.RPG_MAKER_2000_2003,
            confidence = if (database) 100 else 80,
            entryPoint = executable,
            architecture = GuestArchitecture.X86,
            marker = executable,
            description = "RPG Maker 2000/2003 player",
            candidates = listOf(runtime("easyrpg", 100, "EasyRPG is the preferred player")),
        )
    }
}

private object LoveDetector : EngineDetector {
    override fun detect(index: GameFileIndex): EngineMatch? {
        val marker = index.firstPath { it.equals("main.lua", true) || it.endsWith(".love", true) } ?: return null
        return match(
            engine = EngineKind.LOVE,
            confidence = 95,
            entryPoint = marker,
            marker = marker,
            description = "LÖVE project entry point",
            candidates = listOf(
                runtime("love-android", 100, "Use the native LÖVE runtime"),
                runtime("wine-box64", 40, "Fallback for Windows native Lua modules"),
            ),
        )
    }
}

private object GodotDetector : EngineDetector {
    override fun detect(index: GameFileIndex): EngineMatch? {
        val pck = index.firstPath { it.endsWith(".pck", true) } ?: return null
        val csharp = index.hasFileName("GodotSharp.dll")
        return match(
            engine = EngineKind.GODOT,
            confidence = if (index.executableCandidates().isNotEmpty()) 94 else 82,
            entryPoint = index.executableCandidates().firstOrNull() ?: pck,
            marker = pck,
            description = if (csharp) "Godot C# package" else "Godot package",
            candidates = if (csharp) {
                listOf(
                    runtime("godot-versioned", 70, "Requires matching Godot and .NET support"),
                    runtime("wine-box64", 65, "Fallback for desktop-only assemblies"),
                )
            } else {
                listOf(
                    runtime("godot-versioned", 90, "Try a matching native Godot runtime"),
                    runtime("wine-box64", 55, "Fallback for incompatible package versions or extensions"),
                )
            },
        )
    }
}

private object UnityDetector : EngineDetector {
    override fun detect(index: GameFileIndex): EngineMatch? {
        val player = index.firstPath { it.endsWith("UnityPlayer.dll", true) } ?: return null
        val executable = index.executableCandidateFiles().firstOrNull()
        val dataDirectory = index.anyPath { it.contains("_Data/", true) }
        val il2Cpp = index.hasFileName("GameAssembly.dll")
        val mono = index.anyPath { it.contains("/Managed/Assembly-CSharp.dll", true) }
        val confidence = when {
            dataDirectory && (il2Cpp || mono) -> 100
            dataDirectory -> 96
            else -> 82
        }
        return match(
            engine = EngineKind.UNITY,
            confidence = confidence,
            entryPoint = executable?.path,
            architecture = executable?.peMetadata?.architecture ?: GuestArchitecture.UNKNOWN,
            marker = player,
            description = when {
                il2Cpp -> "Unity IL2CPP Windows build"
                mono -> "Unity Mono Windows build"
                else -> "Unity Windows player"
            },
            candidates = listOf(
                runtime(
                    wineRuntimeFor(executable?.peMetadata?.architecture),
                    100,
                    "Windows Unity player requires the Windows compatibility layer",
                ),
            ),
        )
    }
}

private object UnrealDetector : EngineDetector {
    override fun detect(index: GameFileIndex): EngineMatch? {
        val shipping = index.firstPath { it.endsWith("-Win64-Shipping.exe", true) }
        val pak = index.firstPath { it.contains("/Content/Paks/", true) && it.endsWith(".pak", true) }
        if (shipping == null && pak == null) return null
        return match(
            engine = EngineKind.UNREAL,
            confidence = if (shipping != null && pak != null) 100 else 88,
            entryPoint = shipping ?: index.executableCandidates().firstOrNull(),
            architecture = GuestArchitecture.X86_64,
            marker = shipping ?: requireNotNull(pak),
            description = "Unreal Engine Windows package layout",
            candidates = listOf(runtime("wine-box64", 100, "Use the Windows compatibility layer")),
        )
    }
}

private object GameMakerDetector : EngineDetector {
    override fun detect(index: GameFileIndex): EngineMatch? {
        val data = index.firstPath { it.endsWith("data.win", true) } ?: return null
        val executable = index.executableCandidateFiles().firstOrNull()
        return match(
            engine = EngineKind.GAME_MAKER,
            confidence = 96,
            entryPoint = executable?.path,
            architecture = executable?.peMetadata?.architecture ?: GuestArchitecture.UNKNOWN,
            marker = data,
            description = "GameMaker Windows data file",
            candidates = listOf(
                runtime(
                    wineRuntimeFor(executable?.peMetadata?.architecture),
                    100,
                    "The Windows runner remains platform-specific",
                ),
            ),
        )
    }
}

private object WolfRpgDetector : EngineDetector {
    override fun detect(index: GameFileIndex): EngineMatch? {
        val marker = index.firstPath {
            it.endsWith("Data.wolf", true) || it.endsWith("/BasicData/Game.dat", true)
        } ?: return null
        return match(
            engine = EngineKind.WOLF_RPG,
            confidence = 94,
            entryPoint = index.executableCandidates().firstOrNull(),
            marker = marker,
            description = "WOLF RPG Editor data",
            candidates = listOf(runtime("wine-x86", 80, "Use Wine until a compatible native player is proven")),
        )
    }
}

private object KiriKiriDetector : EngineDetector {
    override fun detect(index: GameFileIndex): EngineMatch? {
        val archive = index.firstPath { it.endsWith(".xp3", true) } ?: return null
        return match(
            engine = EngineKind.KIRIKIRI,
            confidence = if (archive.substringAfterLast('/').equals("data.xp3", true)) 96 else 80,
            entryPoint = index.executableCandidates().firstOrNull(),
            marker = archive,
            description = "KiriKiri XP3 archive",
            candidates = listOf(
                runtime("kirikiri-android", 80, "Try a modernized KiriKiri runtime"),
                runtime("wine-x86", 65, "Fallback for plugins and custom encryption"),
            ),
        )
    }
}

private object FlashDetector : EngineDetector {
    override fun detect(index: GameFileIndex): EngineMatch? {
        val swf = index.firstPath { it.endsWith(".swf", true) } ?: return null
        return match(
            engine = EngineKind.FLASH,
            confidence = 72,
            entryPoint = swf,
            marker = swf,
            description = "Adobe Flash content",
            candidates = listOf(
                runtime("ruffle", 80, "Try Ruffle first"),
                runtime("wine-box64", 45, "Fallback for custom projector behavior"),
            ),
        )
    }
}

private object JavaDetector : EngineDetector {
    override fun detect(index: GameFileIndex): EngineMatch? {
        val jar = index.firstPath { it.endsWith(".jar", true) } ?: return null
        return match(
            engine = EngineKind.JAVA,
            confidence = 70,
            entryPoint = jar,
            marker = jar,
            description = "Java archive; desktop native dependencies require further inspection",
            candidates = listOf(
                runtime("java-android", 60, "Use only when bytecode and native dependencies are compatible"),
                runtime("wine-box64", 55, "Fallback to the bundled desktop JVM"),
            ),
        )
    }
}

private object HtmlDetector : EngineDetector {
    override fun detect(index: GameFileIndex): EngineMatch? {
        val html = index.firstPath { it.endsWith("index.html", true) } ?: return null
        return match(
            engine = EngineKind.HTML5,
            confidence = 65,
            entryPoint = html,
            marker = html,
            description = "Generic HTML entry point",
            candidates = listOf(runtime("web-isolated", 90, "Use the isolated local web runtime")),
        )
    }
}

private object WindowsDetector : EngineDetector {
    override fun detect(index: GameFileIndex): EngineMatch? {
        val executable = index.executableCandidateFiles().firstOrNull() ?: return null
        val architecture = executable.peMetadata?.architecture ?: GuestArchitecture.UNKNOWN
        return match(
            engine = EngineKind.WINDOWS,
            confidence = 30,
            entryPoint = executable.path,
            architecture = architecture,
            marker = executable.path,
            description = "Unknown Windows executable",
            candidates = listOf(
                runtime(
                    if (architecture == GuestArchitecture.UNKNOWN) "wine-safe" else wineRuntimeFor(architecture),
                    60,
                    "Unknown executable: isolated profile and extended logging",
                ),
            ),
        )
    }
}

private fun match(
    engine: EngineKind,
    confidence: Int,
    entryPoint: String?,
    marker: String,
    description: String,
    candidates: List<RuntimeCandidate>,
    architecture: GuestArchitecture = GuestArchitecture.UNKNOWN,
): EngineMatch = EngineMatch(
    engine = engine,
    confidence = confidence.coerceIn(0, 100),
    entryPoint = entryPoint,
    architecture = architecture,
    evidence = listOf(DetectionEvidence(marker, description)),
    runtimeCandidates = candidates.sortedByDescending(RuntimeCandidate::score),
)

private fun runtime(id: String, score: Int, reason: String) = RuntimeCandidate(id, score, reason)

private fun wineRuntimeFor(architecture: GuestArchitecture?): String = when (architecture) {
    GuestArchitecture.X86 -> "wine-x86"
    GuestArchitecture.X86_64 -> "wine-box64"
    GuestArchitecture.ARM64 -> "wine-arm64"
    GuestArchitecture.UNKNOWN, null -> "wine-box64"
}
