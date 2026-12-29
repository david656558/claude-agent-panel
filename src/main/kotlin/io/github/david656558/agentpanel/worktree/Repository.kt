package io.github.david656558.agentpanel.worktree

import io.github.david656558.agentpanel.cli.Trash
import java.io.IOException
import java.nio.file.Path
import kotlin.io.path.appendText
import kotlin.io.path.createParentDirectories
import kotlin.io.path.exists
import kotlin.io.path.isDirectory
import kotlin.io.path.isRegularFile
import kotlin.io.path.name
import kotlin.io.path.readText

/** A working copy of the project: the main folder or one of its worktrees. */
data class Worktree(
    val path: Path,
    /** Null when a commit is checked out instead of a branch. */
    val branch: String?,
    val head: String,
    val main: Boolean = false,
    /** Why git must not remove it, or null when it may. */
    val lock: String? = null,
    /** Files that differ from the last commit, new ones included. */
    val changed: Int = 0,
    /** Commits that are neither in the main folder nor in the main branch on the server. */
    val commits: Int = 0,
) {
    val exists get() = path.isDirectory()
    val name: String get() = if (main) path.name else Place.of(path).worktree ?: path.name
}

/** A file that a worktree has changed since it left the main branch. */
data class ChangedFile(val path: String, val before: Boolean, val after: Boolean)

/** A problem to show to the user. [key] names its text. */
class WorktreeException(val key: String, vararg val values: Any?) : IOException(key)

/** The worktrees of the repository that holds [directory]. Runs git, so call it on a background thread. */
class Repository(private val directory: Path, private val trash: (List<Path>) -> Unit = Trash::move) {
    /** The main folder first; empty when the project is not under git. */
    fun worktrees(): List<Worktree> {
        val listed = Git.run(directory, "worktree", "list", "--porcelain")
        if (!listed.ok) return emptyList()
        val all = parse(listed.text)
        val main = all.firstOrNull() ?: return all
        val known = known(main)
        return all.map { tree ->
            if (!tree.exists || tree.head == NO_COMMIT) tree
            else tree.copy(
                changed = Git.run(tree.path, "status", "--porcelain").text.lineSequence().count { it.isNotEmpty() },
                commits = if (tree.main) 0 else count(tree.path, listOf("HEAD", "--not") + known) ?: 0,
            )
        }
    }

    /** Commits that no worktree can lose: those of the main folder and of the main branch on the server. */
    private fun known(main: Worktree): List<String> = listOfNotNull(main.head, serverBranch()?.let { "refs/remotes/$it" })

    /** Null when git could not tell. */
    private fun count(directory: Path, range: List<String>): Int? =
        Git.run(directory, "rev-list", "--count", *range.toTypedArray()).takeIf { it.ok }?.text?.toIntOrNull()

    /** For example origin/main; null when there is no server or its main branch is not known. */
    fun serverBranch(): String? =
        Git.run(directory, "rev-parse", "--abbrev-ref", "--verify", "--quiet", "origin/HEAD").takeIf { it.ok }?.text?.takeIf { it.isNotEmpty() && it != "origin/HEAD" }

    /** Names that would make claude open or overwrite something that exists. */
    fun takenNames(): Set<String> {
        val branches = Git.run(directory, "for-each-ref", "--format=%(refname:short)", "refs/heads/$BRANCH_PREFIX*").text.lines()
        return branches.filter { it.startsWith(BRANCH_PREFIX) }.map { it.removePrefix(BRANCH_PREFIX) }.toSet() + worktrees(details = false).map { it.name }
    }

    private fun worktrees(details: Boolean) = if (details) worktrees() else parse(Git.run(directory, "worktree", "list", "--porcelain").text)

    /** Checks that claude can create a worktree called [name], and keeps it out of the lists of untracked files. */
    fun prepare(name: String, base: Place.Base): Place {
        if (!NAME.matches(name) || ".." in name || name.endsWith(".lock")) throw WorktreeException("badName")
        val main = parse(Git.ask(directory, "worktree", "list", "--porcelain")).first()
        if (main.head == NO_COMMIT) throw WorktreeException("noCommits")
        // Claude would start this branch anew, and its commits would be lost.
        if (Git.run(directory, "show-ref", "--verify", "--quiet", "refs/heads/$BRANCH_PREFIX$name").ok) throw WorktreeException("branchTaken", BRANCH_PREFIX + name)
        val place = Place.new(main.path, name, base)
        if (place.directory.exists()) throw WorktreeException("nameTaken", name)
        if (!Git.run(main.path, "check-ignore", "--quiet", place.directory.toString()).ok) {
            // This list is not part of the project, so it changes nothing for other people.
            val list = main.path.resolve(Git.ask(main.path, "rev-parse", "--git-path", "info/exclude"))
            list.createParentDirectories()
            val before = if (list.isRegularFile()) list.readText() else ""
            list.appendText((if (before.isEmpty() || before.endsWith("\n")) "" else "\n") + "/.claude/worktrees/\n")
        }
        return place
    }

    /** Throws when [tree] must stay. [ours] are the claude processes that will be closed first. */
    fun checkRemovable(tree: Worktree, ours: Set<Long>) {
        if (tree.main) throw WorktreeException("mainStays")
        val lock = tree.lock ?: return
        val pid = CLAUDE_LOCK.find(lock)?.groupValues?.get(1)?.toLongOrNull() ?: throw WorktreeException("lockedByUser", lock.ifEmpty { "git worktree lock" })
        // Claude leaves its lock behind, so it counts only while that process lives.
        if (pid !in ours && ProcessHandle.of(pid).isPresent) throw WorktreeException("claudeElsewhere")
    }

    /**
     * Removes the worktree. Changed files go to the trash with it, and a branch with commits of its own stays.
     * Call [checkRemovable] first.
     */
    fun remove(tree: Worktree) {
        // What has changed since the question was asked counts too.
        val all = worktrees()
        val now = all.find { it.path == tree.path } ?: return
        val main = all.first().path
        val nothingNew = now.exists && now.head != NO_COMMIT && count(now.path, listOf("HEAD", "--not") + known(all.first())) == 0
        if (now.lock != null) Git.ask(main, "worktree", "unlock", now.path.toString())
        val existed = now.exists
        if (existed && (now.changed > 0 || !Git.run(main, "worktree", "remove", now.path.toString()).ok)) {
            trash(listOf(now.path))
            Git.ask(main, "worktree", "remove", now.path.toString())
        } else if (!existed) Git.run(main, "worktree", "remove", now.path.toString())
        // The commit has to be the one that was counted.
        if (now.branch?.startsWith(BRANCH_PREFIX) == true && nothingNew &&
            Git.run(main, "rev-parse", "refs/heads/${now.branch}").text == now.head) Git.run(main, "branch", "-D", now.branch)
    }

    /** The commit from which [tree] went its own way. */
    fun start(tree: Worktree): String {
        return known(worktrees(details = false).first())
            .mapNotNull { other -> Git.run(tree.path, "merge-base", "HEAD", other).takeIf { it.ok }?.text }
            .minByOrNull { count(tree.path, listOf("$it..HEAD")) ?: Int.MAX_VALUE } ?: "HEAD"
    }

    /** All files of [tree] that are not as they were at [start], committed or not. */
    fun changes(tree: Worktree, start: String): List<ChangedFile> {
        val changed = Git.ask(tree.path, "diff", "--name-status", "--no-renames", "-z", start).split('\u0000').filter { it.isNotEmpty() }
            .chunked(2).filter { it.size == 2 }.map { (state, path) -> ChangedFile(path, before = state != "A", after = state != "D") }
        val new = Git.ask(tree.path, "ls-files", "--others", "--exclude-standard", "-z").split('\u0000').filter { it.isNotEmpty() }
            .map { ChangedFile(it, before = false, after = true) }
        return (changed + new).sortedBy { it.path }
    }

    fun contentAt(tree: Worktree, commit: String, path: String): ByteArray {
        val answer = Git.run(tree.path, "show", "$commit:$path")
        if (!answer.ok) throw IOException(answer.error)
        return answer.bytes
    }

    companion object {
        /** Claude puts this before the name of a worktree to name its branch. */
        const val BRANCH_PREFIX = "worktree-"
        const val NO_COMMIT = "0000000000000000000000000000000000000000"
        private val NAME = Regex("[A-Za-z0-9]([A-Za-z0-9._-]*[A-Za-z0-9])?")
        private val CLAUDE_LOCK = Regex("""^claude .*\(pid (\d+)""")

        /** A bare repository has no main folder, so its first worktree takes that part. */
        internal fun parse(list: String): List<Worktree> = list.split("\n\n")
            .map { block -> block.lines().associate { it.substringBefore(' ') to it.substringAfter(' ', "") } }
            .filter { "worktree" in it && "bare" !in it }
            .mapIndexed { index, fields ->
                Worktree(
                    path = Path.of(fields.getValue("worktree")),
                    branch = fields["branch"]?.removePrefix("refs/heads/"),
                    head = fields["HEAD"].orEmpty(),
                    main = index == 0,
                    lock = fields["locked"],
                )
            }
    }
}
