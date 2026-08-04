package io.github.megajava505.androidport.detection

enum class EngineKind {
    RENPY,
    RPG_MAKER_MV,
    RPG_MAKER_MZ,
    RPG_MAKER_XP,
    RPG_MAKER_VX,
    RPG_MAKER_VX_ACE,
    RPG_MAKER_2000_2003,
    HTML5,
    LOVE,
    GODOT,
    UNITY,
    UNREAL,
    GAME_MAKER,
    WOLF_RPG,
    KIRIKIRI,
    FLASH,
    JAVA,
    WINDOWS,
    UNKNOWN,
}

enum class GuestArchitecture {
    X86,
    X86_64,
    ARM64,
    UNKNOWN,
}

data class DetectionEvidence(
    val marker: String,
    val description: String,
)

data class RuntimeCandidate(
    val runtimeId: String,
    val score: Int,
    val reason: String,
)

data class EngineMatch(
    val engine: EngineKind,
    val confidence: Int,
    val entryPoint: String?,
    val architecture: GuestArchitecture = GuestArchitecture.UNKNOWN,
    val evidence: List<DetectionEvidence>,
    val runtimeCandidates: List<RuntimeCandidate>,
)

data class DetectionResult(
    val primary: EngineMatch,
    val alternatives: List<EngineMatch>,
    val indexWarnings: List<IndexWarning>,
)

fun interface EngineDetector {
    fun detect(index: GameFileIndex): EngineMatch?
}
