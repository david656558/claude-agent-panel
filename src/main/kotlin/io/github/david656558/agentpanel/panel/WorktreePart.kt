package io.github.david656558.agentpanel.panel

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.intellij.diff.DiffContentFactory
import com.intellij.diff.DiffDialogHints
import com.intellij.diff.DiffManager
import com.intellij.diff.chains.DiffRequestProducer
import com.intellij.diff.chains.DiffRequestProducerException
import com.intellij.diff.chains.SimpleDiffRequestChain
import com.intellij.diff.requests.DiffRequest
import com.intellij.diff.requests.SimpleDiffRequest
import com.intellij.ide.actions.RevealFileAction
import com.intellij.ide.impl.ProjectUtil
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.fileTypes.FileTypeManager
import com.intellij.openapi.progress.ProgressIndicator
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.UserDataHolder
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.util.concurrency.AppExecutorUtil
import io.github.david656558.agentpanel.cli.RunningClaude
import io.github.david656558.agentpanel.cli.json
import io.github.david656558.agentpanel.cli.string
import io.github.david656558.agentpanel.i18n.text
import io.github.david656558.agentpanel.settings.ClaudeSettings
import io.github.david656558.agentpanel.settings.DEFAULT_COMMAND
import io.github.david656558.agentpanel.terminal.ClaudeTerminalLauncher
import io.github.david656558.agentpanel.worktree.ChangedFile
import io.github.david656558.agentpanel.worktree.Place
import io.github.david656558.agentpanel.worktree.Repository
import io.github.david656558.agentpanel.worktree.Worktree
import io.github.david656558.agentpanel.worktree.WorktreeException
import java.io.IOException
import java.nio.file.Path
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.io.path.name

/** The Worktrees section of the panel. Git runs on a thread of its own, so a large project does not hold up the chats. */
internal class WorktreePart(private val project: Project, private val directory: Path, private val host: Host) {
    interface Host {
        fun post(type: String, data: JsonObject)

        /** Runs [action] on the thread of the chats. */
        fun execute(action: () -> Unit)
        fun onEdt(action: () -> Unit)
        fun chatsIn(directory: Path): List<Chat>
        fun openChats(): List<Chat>
        fun close(chat: Chat)
        fun runningClaudes(): List<RunningClaude>

        /** Gives a chat a new worktree: the one named in [request], or a new chat. */
        fun startIn(place: Place, request: JsonObject)
        fun worktreesChanged()
    }

    private val worker = AppExecutorUtil.createBoundedApplicationPoolExecutor("Claude worktrees", 1)
    private val repository = Repository(directory)
    private val refreshing = AtomicBoolean()

    /** The folders of the repository, as they were listed last. */
    @Volatile
    var folders: List<Path> = emptyList()
        private set

    /** Requests that come while the list is being made are answered by that list or by one more. */
    fun refresh() {
        if (refreshing.compareAndSet(false, true)) worker.execute {
            refreshing.set(false)
            if (!project.isDisposed) guarded(null) { post() }
        }
    }

    private fun post() {
        val trees = try {
            repository.worktrees()
        } catch (e: IOException) {
            LOG.info("No git here: ${e.message}")
            emptyList()
        }
        val moved = trees.map { it.path } != folders
        folders = trees.map { it.path }
        val ours = host.openChats().mapNotNull { it.pid }.toSet()
        val elsewhere = host.runningClaudes().filter { it.pid !in ours && it.directory.isNotEmpty() }.map { Path.of(it.directory) }
        val current = current(trees)
        host.post("worktrees", json {
            addProperty("git", trees.isNotEmpty())
            addProperty("commits", trees.isNotEmpty() && trees.first().head != Repository.NO_COMMIT)
            addProperty("server", if (trees.isEmpty()) null else repository.serverBranch())
            add("taken", JsonArray().apply { if (trees.isNotEmpty()) repository.takenNames().forEach(::add) })
            add("items", JsonArray().apply {
                for (tree in trees) add(json {
                    addProperty("path", if (tree === current) directory.toString() else tree.path.toString())
                    addProperty("name", tree.name)
                    addProperty("branch", tree.branch)
                    addProperty("main", tree.main)
                    addProperty("own", Place.of(tree.path).worktree != null)
                    addProperty("here", tree === current)
                    addProperty("exists", tree.exists)
                    addProperty("changed", tree.changed)
                    addProperty("commits", tree.commits)
                    // A claude in a worktree inside of the main folder does not work in the main folder.
                    addProperty("elsewhere", elsewhere.any { folder -> trees.filter { folder.startsWith(it.path) }.maxByOrNull { it.path.nameCount } === tree })
                })
            })
        })
        if (moved) host.worktreesChanged()
    }

    fun handle(message: JsonObject) {
        val path = message.string("path")?.let(Path::of)
        when (message.string("type")) {
            "worktrees" -> refresh()
            "createWorktree" -> worker.execute {
                guarded("") {
                    val base = if (message.string("base") == "fresh") Place.Base.FRESH else Place.Base.HEAD
                    val place = repository.prepare(message.string("name").orEmpty(), base)
                    host.execute { host.startIn(place, message) }
                }
            }
            "deleteWorktree" -> delete(path ?: return)
            "worktreeChanges" -> worker.execute { guarded(path) { showChanges(find(path)) } }
            "worktreeTerminal" -> onExisting(path) {
                ClaudeTerminalLauncher.launch(project, ClaudeSettings.getInstance().state.terminalCommand ?: DEFAULT_COMMAND, it.name, it.toString())
            }
            "worktreeFolder" -> onExisting(path) { RevealFileAction.openDirectory(it) }
            "worktreeWindow" -> onExisting(path) { ProjectUtil.openOrImport(it, null, true) }
        }
    }

    /** Runs [action] on the UI thread when [path] is a worktree that is still there. */
    private fun onExisting(path: Path?, action: (Path) -> Unit) = worker.execute {
        guarded(path) {
            val tree = find(path)
            host.onEdt { action(tree.path) }
        }
    }

    /** The working copy that is open in this window. A worktree can be inside of the main folder, so the innermost counts. */
    private fun current(trees: List<Worktree>): Worktree? =
        real(directory).let { here -> trees.filter { here.startsWith(real(it.path)) }.maxByOrNull { it.path.nameCount } }

    private fun find(path: Path?): Worktree {
        val trees = repository.worktrees()
        val found = if (path == directory) current(trees) else trees.find { it.path == path }
        return found?.takeIf { it.exists } ?: throw WorktreeException("worktreeGone")
    }

    private fun delete(path: Path) = worker.execute {
        guarded(path) {
            val tree = repository.worktrees().find { it.path == path } ?: return@guarded refresh()
            if (real(directory).startsWith(real(path))) throw WorktreeException("deleteFromMain")
            val chats = host.chatsIn(path)
            val ours = chats.mapNotNull { it.pid }.toSet()
            repository.checkRemovable(tree, ours)
            if (host.runningClaudes().any { it.pid !in ours && it.directory.isNotEmpty() && Path.of(it.directory).startsWith(path) }) throw WorktreeException("claudeElsewhere")
            host.execute {
                chats.forEach { it.stop() }
                chats.forEach(host::close)
                worker.execute {
                    guarded(path) { repository.remove(tree) }
                    refresh()
                }
            }
        }
    }

    private fun showChanges(tree: Worktree) {
        val start = repository.start(tree)
        val files = repository.changes(tree, start)
        if (files.isEmpty()) throw WorktreeException("noChanges")
        host.onEdt { DiffManager.getInstance().showDiff(project, SimpleDiffRequestChain.fromProducers(files.map { Change(tree, start, it) }), DiffDialogHints.DEFAULT) }
    }

    /** One file of the diff window, read only when the user gets to it. */
    private inner class Change(private val tree: Worktree, private val start: String, private val file: ChangedFile) : DiffRequestProducer {
        override fun getName() = file.path

        override fun process(context: UserDataHolder, indicator: ProgressIndicator): DiffRequest = try {
            val contents = DiffContentFactory.getInstance()
            val path = tree.path.resolve(file.path)
            val type = FileTypeManager.getInstance().getFileTypeByFileName(path.name)
            val after = if (file.after) LocalFileSystem.getInstance().refreshAndFindFileByNioFile(path) else null
            SimpleDiffRequest(
                file.path,
                if (file.before) contents.createFromBytes(project, repository.contentAt(tree, start, file.path), type, path.name) else contents.createEmpty(),
                if (after != null) contents.create(project, after) else contents.createEmpty(),
                text("diffBefore"),
                tree.name,
            )
        } catch (e: IOException) {
            throw DiffRequestProducerException(e)
        }
    }

    /** Shows a problem on the page: at the worktree with [path], or in the form for a new one when it is empty. */
    fun problem(path: Any?, message: String) = host.post("worktreeProblem", json {
        addProperty("path", path?.toString())
        addProperty("text", message)
    })

    private fun guarded(path: Any?, action: () -> Unit) {
        try {
            action()
        } catch (e: WorktreeException) {
            problem(path, text(e.key, *e.values))
        } catch (e: IOException) {
            LOG.warn("Worktrees: request failed", e)
            problem(path, text("gitError", e.message))
        } catch (e: RuntimeException) {
            if (project.isDisposed) return
            LOG.error("Worktrees: request failed", e)
            problem(path, text("pluginError", e.message))
        }
    }

    private fun real(path: Path): Path = try {
        path.toRealPath()
    } catch (_: IOException) {
        path
    }

    private companion object {
        val LOG = logger<WorktreePart>()
    }
}
