package io.github.david656558.agentpanel.worktree

import java.nio.file.Path
import kotlin.io.path.isRegularFile
import kotlin.io.path.name

/** The folder a chat works in, and how to start claude there. */
data class Place(
    val directory: Path,
    /** The name of a worktree that Claude looks after itself. Started by this name, it also keeps out of the main folder. */
    val worktree: String? = null,
    /** Where claude is started. */
    val from: Path = directory,
    /** What a worktree that does not exist yet begins with. */
    val base: Base = Base.HEAD,
) {
    /** The values of Claude's own setting `worktree.baseRef`. */
    enum class Base {
        /** The commit that is checked out in the project. */
        HEAD,

        /** The newest commit of the main branch on the server. */
        FRESH,
    }

    companion object {
        private val HOME = Path.of(".claude", "worktrees")

        fun home(repository: Path): Path = repository.resolve(HOME)

        /** The repository whose `.claude/worktrees` holds [directory] or a folder around it, with that worktree. */
        fun managed(directory: Path): Pair<Path, Path>? =
            generateSequence(directory) { it.parent }.firstOrNull { it.parent?.endsWith(HOME) == true }
                ?.let { it.parent.parent.parent to it }

        /** The place for an existing [directory]. */
        fun of(directory: Path): Place {
            val (repository, worktree) = managed(directory) ?: return Place(directory)
            // The .git of a worktree is a file. Without it this is only a folder that is left over.
            if (worktree != directory || !directory.resolve(".git").isRegularFile()) return Place(directory)
            return Place(directory, worktree.name.replace('+', '/'), repository)
        }

        /** The place for a worktree that claude will create when it starts. */
        fun new(repository: Path, name: String, base: Base) = Place(home(repository).resolve(name), name, repository, base)
    }
}
