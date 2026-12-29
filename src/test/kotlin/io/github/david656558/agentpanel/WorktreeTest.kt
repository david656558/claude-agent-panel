package io.github.david656558.agentpanel

import io.github.david656558.agentpanel.cli.ClaudeSession
import io.github.david656558.agentpanel.worktree.ChangedFile
import io.github.david656558.agentpanel.worktree.Git
import io.github.david656558.agentpanel.worktree.Place
import io.github.david656558.agentpanel.worktree.Repository
import io.github.david656558.agentpanel.worktree.Worktree
import io.github.david656558.agentpanel.worktree.WorktreeException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.deleteExisting
import kotlin.io.path.exists
import kotlin.io.path.readText
import kotlin.io.path.writeText

/** Works with the installed git in a folder of its own. */
class WorktreeTest {
    @get:Rule
    val temp = TemporaryFolder()

    private val main: Path get() = temp.root.toPath().toRealPath().resolve("shop")
    private val trashed = ArrayList<Path>()
    private val repository get() = Repository(main) { files -> trashed += files; files.forEach { it.toFile().deleteRecursively() } }

    private fun git(directory: Path, vararg arguments: String) =
        Git.ask(directory, "-c", "user.name=T", "-c", "user.email=t@example.com", *arguments)

    private fun commit(directory: Path, file: String, text: String) {
        directory.resolve(file).writeText(text)
        git(directory, "add", "-A")
        git(directory, "commit", "-q", "-m", file)
    }

    /** Like claude does it. */
    private fun create(name: String): Path = Place.home(main).resolve(name).also {
        git(main, "worktree", "add", "-q", "-b", "worktree-$name", it.toString())
    }

    private fun tree(name: String): Worktree? = repository.worktrees().find { it.name == name }
    private fun problem(action: () -> Unit) = assertThrows(WorktreeException::class.java, action).key

    @Before
    fun setUp() {
        main.createDirectories()
        git(main, "init", "-q", "-b", "main")
        commit(main, "a.txt", "one\n")
    }

    @Test
    fun `worktrees are listed with what is new in them`() {
        repository.prepare("fix-login", Place.Base.HEAD)
        val path = create("fix-login")
        commit(path, "b.txt", "two\n")
        path.resolve("a.txt").writeText("changed\n")
        path.resolve("новый файл.txt").writeText("new\n")
        val (first, second) = repository.worktrees()
        assertEquals(Triple("shop", "main", true), Triple(first.name, first.branch, first.main))
        assertEquals("the folder with worktrees is not a new file of the project", 0, first.changed)
        assertEquals(listOf("fix-login", "worktree-fix-login", 2, 1), listOf(second.name, second.branch, second.changed, second.commits))
        assertEquals(setOf("shop", "fix-login"), repository.takenNames())

        val start = repository.start(second)
        assertEquals(first.head, start)
        val expected = listOf(ChangedFile("a.txt", before = true, after = true), ChangedFile("b.txt", before = false, after = true), ChangedFile("новый файл.txt", before = false, after = true))
        assertEquals(expected, repository.changes(second, start))
        assertEquals("one\n", repository.contentAt(second, start, "a.txt").decodeToString())
        path.resolve("a.txt").deleteExisting()
        assertEquals(ChangedFile("a.txt", before = true, after = false), repository.changes(second, start).first())
    }

    @Test
    fun `no name is given out that would open or overwrite something`() {
        val place = repository.prepare("fix-login", Place.Base.FRESH)
        assertEquals(Place(main.resolve(".claude/worktrees/fix-login"), "fix-login", main, Place.Base.FRESH), place)
        create("fix-login")
        assertEquals("branchTaken", problem { repository.prepare("fix-login", Place.Base.HEAD) })
        git(main, "worktree", "remove", place.directory.toString())
        assertEquals("claude would start the branch anew", "branchTaken", problem { repository.prepare("fix-login", Place.Base.HEAD) })
        place.directory.resolveSibling("left-over").createDirectories()
        assertEquals("nameTaken", problem { repository.prepare("left-over", Place.Base.HEAD) })
        for (bad in listOf("", "вход", "a b", "-x", "a/b", "..", "a..b", "x.lock", "a.")) assertEquals(bad, "badName", problem { repository.prepare(bad, Place.Base.HEAD) })
        assertEquals("the list of ignored files grows only once", 1, main.resolve(".git/info/exclude").readText().lines().count { "worktrees" in it })
    }

    @Test
    fun `without git or a commit there is nothing to work with`() {
        val empty = temp.newFolder("empty").toPath()
        git(empty, "init", "-q")
        assertEquals(Repository.NO_COMMIT, Repository(empty).worktrees().single().head)
        assertEquals("noCommits", problem { Repository(empty).prepare("a", Place.Base.HEAD) })
        assertEquals(emptyList<Worktree>(), Repository(Path.of("/")).worktrees())
    }

    @Test
    fun `the first worktree of a bare repository takes the part of the main folder`() {
        val bare = temp.root.toPath().toRealPath().resolve("shop.git")
        git(main, "clone", "-q", "--bare", main.toString(), bare.toString())
        val first = bare.resolveSibling("first")
        git(bare, "worktree", "add", "-q", first.toString(), "main")
        assertEquals(listOf(first to true), Repository(first).worktrees().map { it.path to it.main })
    }

    @Test
    fun `an unchanged worktree is removed with its branch`() {
        val path = create("done")
        git(main, "worktree", "lock", "--reason", "claude session done (pid 999999999 start 5)", path.toString())
        val tree = checkNotNull(tree("done"))
        repository.checkRemovable(tree, emptySet())
        repository.remove(tree)
        assertFalse(path.exists())
        assertEquals(emptyList<Path>(), trashed)
        assertEquals("main", git(main, "for-each-ref", "--format=%(refname:short)", "refs/heads"))
    }

    @Test
    fun `nothing is lost with a worktree`() {
        val path = create("work")
        commit(path, "b.txt", "two\n")
        path.resolve("c.txt").writeText("not in a commit\n")
        repository.remove(checkNotNull(tree("work")))
        assertEquals("changed files go to the trash", listOf(path), trashed)
        assertEquals(null, tree("work"))
        assertEquals("the branch keeps its commit", "b.txt", git(main, "log", "-1", "--format=%s", "worktree-work"))

        val other = main.resolveSibling("other")
        git(main, "worktree", "add", "-q", "-b", "feature", other.toString())
        repository.remove(checkNotNull(tree("other")))
        assertFalse(other.exists())
        assertTrue("a branch of the user stays", Git.run(main, "show-ref", "--verify", "refs/heads/feature").ok)
    }

    @Test
    fun `a branch stays when its commits cannot be counted`() {
        val path = create("broken")
        commit(path, "b.txt", "two\n")
        val tree = checkNotNull(tree("broken"))
        // As after a crash: the object of the first commit is lost, so git cannot follow the history.
        val first = tree("shop")!!.head
        main.resolve(".git/objects/${first.take(2)}/${first.drop(2)}").toFile().apply { setWritable(true) }.delete()
        assertEquals(0, tree("broken")!!.commits)
        try {
            repository.remove(tree)
        } catch (_: java.io.IOException) {
        }
        assertEquals(tree.head, git(main, "rev-parse", "refs/heads/worktree-broken"))
    }

    @Test
    fun `a folder that is already gone leaves the list`() {
        val path = create("gone")
        path.toFile().deleteRecursively()
        assertFalse(checkNotNull(tree("gone")).exists)
        repository.remove(checkNotNull(tree("gone")))
        assertEquals(null, tree("gone"))
    }

    @Test
    fun `a worktree in use stays`() {
        val path = create("busy")
        fun lock(reason: String): Worktree {
            Git.run(main, "worktree", "unlock", path.toString())
            git(main, "worktree", "lock", "--reason", reason, path.toString())
            return checkNotNull(tree("busy"))
        }
        val me = ProcessHandle.current().pid()
        val ours = lock("claude session busy (pid $me start 5)")
        assertEquals("claudeElsewhere", problem { repository.checkRemovable(ours, emptySet()) })
        repository.checkRemovable(ours, setOf(me))
        assertEquals("lockedByUser", problem { repository.checkRemovable(lock("on a USB stick"), emptySet()) })
        assertEquals("mainStays", problem { repository.checkRemovable(repository.worktrees().first(), emptySet()) })
    }

    @Test
    fun `claude is started by name only in a worktree of its own`() {
        val path = create("mine")
        assertEquals(Place(path, "mine", main), Place.of(path))
        assertEquals(Place(path.resolve("app")), Place.of(path.resolve("app")))
        assertEquals(Place(main), Place.of(main))
        val leftOver = path.resolveSibling("left-over").createDirectories()
        assertEquals(Place(leftOver), Place.of(leftOver))
        assertEquals(main to path, Place.managed(path.resolve("app/models")))
    }

    @Test
    fun `claude never moves an existing worktree to another commit`() {
        val options = ClaudeSession.Options(resume = "s", worktree = "mine", fork = true)
        val arguments = ClaudeSession.arguments(options).joinToString(" ")
        assertTrue(arguments, """--resume s --fork-session --worktree mine --settings {"worktree":{"baseRef":"head"}}""" in arguments)
        assertFalse("--settings" in ClaudeSession.arguments(ClaudeSession.Options()))
    }
}
