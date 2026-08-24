package io.github.megajava505.androidport

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.documentfile.provider.DocumentFile
import io.github.megajava505.androidport.archives.ArchiveGameIndexer
import io.github.megajava505.androidport.archives.GameArchiveContainer
import io.github.megajava505.androidport.archives.GameArchiveFormat
import io.github.megajava505.androidport.detection.DetectorPipeline
import io.github.megajava505.androidport.detection.DetectionResult
import io.github.megajava505.androidport.detection.DetectionEvidence
import io.github.megajava505.androidport.detection.EngineKind
import io.github.megajava505.androidport.detection.FingerprintComputer
import io.github.megajava505.androidport.detection.GameContentReader
import io.github.megajava505.androidport.detection.GameFile
import io.github.megajava505.androidport.detection.GameFileIndex
import io.github.megajava505.androidport.detection.GameFingerprint
import io.github.megajava505.androidport.detection.IndexWarning
import io.github.megajava505.androidport.detection.PathResult
import io.github.megajava505.androidport.detection.PeAnalyzer
import io.github.megajava505.androidport.detection.SafeRelativePath
import io.github.megajava505.androidport.detection.RuntimeCandidate
import io.github.megajava505.androidport.detection.RenPyVersionProbe
import io.github.megajava505.androidport.detection.RpgMakerNativeDependencyProbe
import io.github.megajava505.androidport.detection.RpgMakerRuntimeProbe
import io.github.megajava505.androidport.detection.WebRuntimeDecision
import io.github.megajava505.androidport.detection.WebRuntimeProbe
import java.io.File
import java.io.IOException
import java.util.ArrayDeque
import java.util.Locale
import java.util.UUID

data class ImportedGame(
    val id: String,
    val title: String,
    val sourceName: String,
    val sourceUri: Uri,
    val sourceKind: ImportSourceKind,
    val indexedFiles: Int,
    val detection: DetectionResult,
    val fingerprint: GameFingerprint,
)

enum class ImportSourceKind {
    DOCUMENT_TREE,
    ZIP_ARCHIVE,
    SEVEN_Z_ARCHIVE,
    TAR_ARCHIVE,
    SINGLE_FILE,
}

class AndroidGameIndexer(
    private val context: Context,
    private val detector: DetectorPipeline = DetectorPipeline.default(),
) {
    fun indexTree(uri: Uri): ImportedGame {
        val root = DocumentFile.fromTreeUri(context, uri)
            ?: throw IOException("the selected provider did not expose a document tree")
        val scan = walkTree(root)
        val reader = GameContentReader { relativePath ->
            scan.fileUris[relativePath.lowercase(Locale.ROOT)]?.let(context.contentResolver::openInputStream)
        }
        val name = root.name ?: displayName(uri)
        return imported(uri, name, name, ImportSourceKind.DOCUMENT_TREE, scan.index, reader)
    }

    fun indexFile(uri: Uri): ImportedGame {
        val name = displayName(uri)
        val normalized = when (val result = SafeRelativePath.normalize(name)) {
            is PathResult.Valid -> result.path
            is PathResult.Invalid -> throw IOException("unsafe document name: ${result.reason}")
        }
        val document = DocumentFile.fromSingleUri(context, uri)
        val size = document?.length()?.takeIf { it >= 0 }
        val peMetadata = if (normalized.endsWith(".exe", ignoreCase = true)) {
            runCatching {
                context.contentResolver.openInputStream(uri)?.use(PeAnalyzer::analyze)
            }.getOrNull()
        } else {
            null
        }
        val index = GameFileIndex.fromFiles(listOf(GameFile(normalized, size, peMetadata)))
        val reader = GameContentReader { relativePath ->
            if (relativePath.equals(normalized, ignoreCase = true)) {
                context.contentResolver.openInputStream(uri)
            } else {
                null
            }
        }
        return imported(
            uri = uri,
            title = normalized.substringBeforeLast('.', normalized),
            sourceName = normalized,
            sourceKind = ImportSourceKind.SINGLE_FILE,
            index = index,
            reader = reader,
        )
    }

    fun indexArchive(uri: Uri): ImportedGame {
        val title = displayName(uri)
        val tempDirectory = File(context.cacheDir, "import-scan").apply { mkdirs() }
        val tempFile = File.createTempFile("scan-", ".archive", tempDirectory)
        try {
            context.contentResolver.openInputStream(uri).use { input ->
                if (input == null) throw IOException("the selected document cannot be opened")
                tempFile.outputStream().buffered().use { output ->
                    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                    var copied = 0L
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        copied += count
                        if (copied > MAX_ARCHIVE_BYTES) {
                            throw IOException("archive exceeds the ${MAX_ARCHIVE_BYTES / GIB} GiB scan limit")
                        }
                        output.write(buffer, 0, count)
                    }
                }
            }

            return GameArchiveContainer.open(
                archivePath = tempFile.toPath(),
                temporaryDirectory = tempDirectory.toPath(),
                fileNameHint = title,
                maxArchiveBytes = MAX_ARCHIVE_BYTES,
            ).use { archive ->
                val index = ArchiveGameIndexer.index(archive)
                val reader = ArchiveGameIndexer.contentReader(archive)
                val sourceKind = when (archive.format) {
                    GameArchiveFormat.ZIP -> ImportSourceKind.ZIP_ARCHIVE
                    GameArchiveFormat.SEVEN_Z -> ImportSourceKind.SEVEN_Z_ARCHIVE
                    GameArchiveFormat.TAR -> ImportSourceKind.TAR_ARCHIVE
                }
                imported(
                    uri,
                    GameArchiveContainer.titleWithoutArchiveSuffix(title),
                    title,
                    sourceKind,
                    index,
                    reader,
                )
            }
        } finally {
            tempFile.delete()
        }
    }

    fun displayName(uri: Uri): String {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val value = cursor.getString(0)
                if (!value.isNullOrBlank()) return value
            }
        }
        return uri.lastPathSegment?.substringAfterLast(':') ?: "Imported game"
    }

    private fun imported(
        uri: Uri,
        title: String,
        sourceName: String,
        sourceKind: ImportSourceKind,
        index: GameFileIndex,
        reader: GameContentReader,
    ): ImportedGame {
        val detected = detector.detect(index)
        val versioned = when (detected.primary.engine) {
            EngineKind.RENPY -> {
                val assessment = RenPyVersionProbe.assess(index, reader)
                detected.copy(
                    primary = detected.primary.copy(
                        evidence = detected.primary.evidence + listOfNotNull(assessment.evidence()),
                        runtimeCandidates = listOf(assessment.runtimeCandidate()) +
                            detected.primary.runtimeCandidates.filterNot {
                                it.runtimeId == "renpy-compatible"
                            },
                    ),
                    indexWarnings = detected.indexWarnings + assessment.warnings,
                )
            }

            EngineKind.RPG_MAKER_2000_2003,
            EngineKind.RPG_MAKER_XP,
            EngineKind.RPG_MAKER_VX,
            EngineKind.RPG_MAKER_VX_ACE,
            -> {
                val assessment = RpgMakerRuntimeProbe.assess(index, detected.primary.engine, reader)
                val nativeAssessment = when (detected.primary.engine) {
                    EngineKind.RPG_MAKER_XP,
                    EngineKind.RPG_MAKER_VX,
                    EngineKind.RPG_MAKER_VX_ACE,
                    -> RpgMakerNativeDependencyProbe.assess(index, reader)
                    else -> null
                }
                val requiresAdapter = nativeAssessment?.requiresCompatibilityAdapter == true
                val candidate = assessment.runtimeCandidate().let { base ->
                    if (requiresAdapter) {
                        base.copy(reason = base.reason + "; plain scripts require a Win32/native compatibility adapter")
                    } else {
                        base
                    }
                }
                val fallback = if (requiresAdapter) {
                    val existing = detected.primary.runtimeCandidates.firstOrNull {
                        it.runtimeId.startsWith("wine", ignoreCase = true)
                    }
                    existing?.copy(
                        score = maxOf(existing.score, 80),
                        reason = "Windows fallback for unadapted Win32API or native DLL dependencies",
                    ) ?: RuntimeCandidate(
                        runtimeId = "wine-safe",
                        score = 80,
                        reason = "Windows fallback for unadapted Win32API or native DLL dependencies",
                    )
                } else {
                    null
                }
                val replacementIds = setOfNotNull(candidate.runtimeId, fallback?.runtimeId)
                detected.copy(
                    primary = detected.primary.copy(
                        evidence = detected.primary.evidence +
                            listOfNotNull(assessment.evidence()) +
                            nativeAssessment?.evidence().orEmpty(),
                        runtimeCandidates = listOfNotNull(candidate, fallback) +
                            detected.primary.runtimeCandidates.filterNot { it.runtimeId in replacementIds },
                    ),
                    indexWarnings = detected.indexWarnings +
                        assessment.warnings +
                        nativeAssessment?.warnings.orEmpty(),
                )
            }

            else -> detected
        }
        val webAssessment = WebRuntimeProbe.assess(
            index = index,
            engine = versioned.primary.engine,
            entryPoint = versioned.primary.entryPoint,
            reader = reader,
        )
        val detection = if (webAssessment.decision == WebRuntimeDecision.WINDOWS_FALLBACK) {
            val existingWine = versioned.primary.runtimeCandidates.firstOrNull {
                it.runtimeId.startsWith("wine", ignoreCase = true)
            }
            val wine = (existingWine ?: RuntimeCandidate("wine-safe", 100, "Windows fallback required"))
                .copy(score = 100, reason = "Desktop Node/NW.js dependency detected; use a recipe or Windows fallback")
            versioned.copy(
                primary = versioned.primary.copy(
                    evidence = versioned.primary.evidence + webAssessment.issues.map { issue ->
                        DetectionEvidence(issue.path, issue.detail)
                    },
                    runtimeCandidates = listOf(wine) + versioned.primary.runtimeCandidates.filterNot {
                        it.runtimeId == wine.runtimeId
                    },
                ),
            )
        } else {
            versioned
        }
        val fingerprintReport = FingerprintComputer.compute(
            index = index,
            entryPoint = detection.primary.entryPoint,
            additionalMarkers = detection.primary.evidence.map { it.marker },
            reader = reader,
        )
        return ImportedGame(
            id = UUID.randomUUID().toString(),
            title = title,
            sourceName = sourceName,
            sourceUri = uri,
            sourceKind = sourceKind,
            indexedFiles = index.files.size,
            detection = detection.copy(indexWarnings = detection.indexWarnings + fingerprintReport.warnings),
            fingerprint = fingerprintReport.fingerprint,
        )
    }

    private fun walkTree(root: DocumentFile): TreeScan {
        data class Pending(val document: DocumentFile, val relativePath: String, val depth: Int)

        val pending = ArrayDeque<Pending>()
        val files = mutableListOf<GameFile>()
        val fileUris = linkedMapOf<String, Uri>()
        val warnings = mutableListOf<IndexWarning>()
        var visited = 0
        var analyzedExecutables = 0
        pending += Pending(root, "", 0)

        while (pending.isNotEmpty()) {
            val current = pending.removeFirst()
            val children = try {
                current.document.listFiles()
            } catch (error: RuntimeException) {
                warnings += IndexWarning("provider-error", error.message ?: current.relativePath)
                continue
            }

            children.forEach { child ->
                visited += 1
                if (visited > MAX_TREE_ENTRIES) {
                    throw IOException("folder contains more than $MAX_TREE_ENTRIES entries")
                }
                val name = child.name ?: return@forEach
                val relative = listOf(current.relativePath, name).filter(String::isNotEmpty).joinToString("/")
                if (child.isDirectory) {
                    if (current.depth + 1 > MAX_TREE_DEPTH) {
                        warnings += IndexWarning("tree-too-deep", relative)
                    } else {
                        pending += Pending(child, relative, current.depth + 1)
                    }
                } else if (child.isFile) {
                    when (val safePath = SafeRelativePath.normalize(relative)) {
                        is PathResult.Valid -> fileUris.putIfAbsent(
                            safePath.path.lowercase(Locale.ROOT),
                            child.uri,
                        )
                        is PathResult.Invalid -> Unit
                    }
                    val peMetadata = if (
                        relative.endsWith(".exe", ignoreCase = true) &&
                        analyzedExecutables < MAX_PE_FILES
                    ) {
                        analyzedExecutables += 1
                        runCatching {
                            context.contentResolver.openInputStream(child.uri)?.use(PeAnalyzer::analyze)
                        }.getOrElse { error ->
                            warnings += IndexWarning(
                                "pe-analysis-failed",
                                "$relative: ${error.message ?: error.javaClass.simpleName}",
                            )
                            null
                        }
                    } else {
                        null
                    }
                    files += GameFile(relative, child.length().takeIf { it >= 0 }, peMetadata)
                }
            }
        }

        return TreeScan(GameFileIndex.fromFiles(files, warnings), fileUris)
    }

    private data class TreeScan(
        val index: GameFileIndex,
        val fileUris: Map<String, Uri>,
    )

    private companion object {
        const val MAX_TREE_ENTRIES = 25_000
        const val MAX_TREE_DEPTH = 32
        const val MAX_PE_FILES = 16
        const val GIB = 1024L * 1024 * 1024
        const val MAX_ARCHIVE_BYTES = 4L * GIB
    }
}
