package io.github.david656558.agentpanel.cli

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParseException
import com.google.gson.JsonParser
import io.github.david656558.agentpanel.i18n.text
import io.github.david656558.agentpanel.worktree.Place
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.file.InvalidPathException
import java.nio.file.Path
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap
import kotlin.io.path.exists
import kotlin.io.path.fileSize
import kotlin.io.path.getLastModifiedTime
import kotlin.io.path.isDirectory
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.nameWithoutExtension
import kotlin.io.path.readText

data class RunningClaude(val pid: Long, val sessionId: String?, val directory: String)

data class SessionInfo(
    val id: String,
    val title: String,
    val directory: String,
    val gitBranch: String?,
    val updatedAt: Instant,
    val file: Path,
)

/**
 * Lists the sessions Claude has saved on disk.
 *
 * Session files grow to tens of megabytes, so only the start and the end of each one is read:
 * the project folder is written with the first messages, and the title is written again on every turn.
 */
class SessionStore(
    private val projectsDir: Path = ClaudeCli.configDir.resolve("projects"),
    private val trash: (List<Path>) -> Unit = Trash::move,
) {
    private data class Cached(val modified: Long, val size: Long, val info: SessionInfo?)

    private val cache = ConcurrentHashMap<Path, Cached>()

    /** Newest first. Reads files, so call it from a background thread. */
    fun list(): List<SessionInfo> {
        if (!projectsDir.isDirectory()) return emptyList()
        val files = projectsDir.listDirectoryEntries()
            .filter { it.isDirectory() }
            .flatMap { it.listDirectoryEntries("*.jsonl") }
        cache.keys.retainAll(files.toSet())
        return files.mapNotNull(::read).sortedByDescending { it.updatedAt }
    }

    /** Every claude that runs on this computer, for example in a terminal. */
    fun running(): List<RunningClaude> = projectsDir.resolveSibling("sessions").takeIf { it.isDirectory() }
        ?.listDirectoryEntries("*.json").orEmpty().mapNotNull { file ->
            val running = try {
                JsonParser.parseString(file.readText()) as? JsonObject
            } catch (_: IOException) {
                null
            } catch (_: JsonParseException) {
                null
            }
            val pid = running?.string("pid")?.toLongOrNull()?.takeIf { ProcessHandle.of(it).isPresent } ?: return@mapNotNull null
            RunningClaude(pid, running.string("sessionId"), running.string("cwd").orEmpty())
        }

    /** True while some claude has this session open: it would write the file again. */
    fun isOpen(id: String): Boolean = running().any { it.sessionId == id }

    /** Moves the session to the trash with the folder where Claude keeps its long tool results. */
    fun delete(session: SessionInfo) =
        trash(listOf(session.file, session.file.resolveSibling(session.id)).filter { it.exists() })

    private fun read(file: Path): SessionInfo? = try {
        val modified = file.getLastModifiedTime().toMillis()
        val size = file.fileSize()
        val known = cache[file]
        if (known != null && known.modified == modified && known.size == size) known.info
        else parse(file, modified).also { cache[file] = Cached(modified, size, it) }
    } catch (_: IOException) {
        null // Deleted or still being written: it will be there on the next refresh.
    }

    private fun parse(file: Path, modified: Long): SessionInfo? {
        val (head, tail) = readEnds(file)
        val rows = head + tail
        val directory = directory(rows.mapNotNull { it.string("cwd") }) ?: return null
        val title = tail.last("custom-title", "customTitle")
            ?: head.last("custom-title", "customTitle")
            ?: tail.last("ai-title", "aiTitle")
            ?: tail.last("last-prompt", "lastPrompt")
            ?: text("picture").takeIf { rows.any(::hasPicture) }
            ?: return null
        return SessionInfo(
            id = file.nameWithoutExtension,
            title = title.lineSequence().first { it.isNotBlank() }.trim().take(MAX_TITLE_CHARS),
            directory = directory,
            gitBranch = rows.lastOrNull { it.string("gitBranch") != null }?.string("gitBranch")?.takeIf { it.isNotBlank() },
            updatedAt = Instant.ofEpochMilli(modified),
            file = file,
        )
    }

    /** A chat with nothing but pictures has no title. The row with a picture is often too long, but Claude adds a short one. */
    private fun hasPicture(row: JsonObject) = ((row.get("message") as? JsonObject)?.get("content") as? JsonArray ?: JsonArray())
        .any { block -> block is JsonObject && (block.string("type") == "image" || block.string("text")?.startsWith("[Image: ") == true) }

    /**
     * The folder where the chat started, as Claude also notes the folders it only looks into. A chat that later moved
     * into a worktree, or out of it, belongs to its new folder.
     */
    private fun directory(visited: List<String>): String? {
        val first = visited.firstOrNull() ?: return null
        try {
            val last = Path.of(visited.last())
            Place.managed(last)?.let { (_, worktree) -> return worktree.toString() }
            val (repository, worktree) = Place.managed(Path.of(first)) ?: return first
            return (if (last.startsWith(repository)) repository else worktree).toString()
        } catch (_: InvalidPathException) {
            return first // Written on another system.
        }
    }

    private fun List<JsonObject>.last(type: String, field: String): String? =
        lastOrNull { it.string("type") == type }?.string(field)?.takeIf { it.isNotBlank() }

    private fun readEnds(file: Path): Pair<List<JsonObject>, List<JsonObject>> =
        RandomAccessFile(file.toFile(), "r").use { source ->
            val length = source.length()
            val head = ByteArray(minOf(length, CHUNK_BYTES).toInt()).also(source::readFully)
            source.seek(maxOf(0, length - CHUNK_BYTES))
            val tail = ByteArray(minOf(length, CHUNK_BYTES).toInt()).also(source::readFully)
            rows(head) to rows(tail)
        }

    /** Lines cut in half at the edge of a chunk do not parse and are skipped. */
    private fun rows(chunk: ByteArray): List<JsonObject> =
        chunk.toString(Charsets.UTF_8).lineSequence().filter { it.startsWith("{") }.mapNotNull {
            try {
                JsonParser.parseString(it) as? JsonObject
            } catch (_: RuntimeException) {
                null
            }
        }.toList()

    private companion object {
        const val CHUNK_BYTES = 64L * 1024
        const val MAX_TITLE_CHARS = 120
    }
}
