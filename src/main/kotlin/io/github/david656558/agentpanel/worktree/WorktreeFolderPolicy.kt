package io.github.david656558.agentpanel.worktree

import com.intellij.openapi.project.Project
import com.intellij.openapi.roots.impl.DirectoryIndexExcludePolicy
import com.intellij.openapi.vfs.VfsUtilCore
import java.nio.file.Path

/** Keeps the worktrees inside of the project out of its search and index: every file is in them once more. */
class WorktreeFolderPolicy(private val project: Project) : DirectoryIndexExcludePolicy {
    override fun getExcludeUrlsForProject(): Array<String> {
        val directory = project.basePath ?: return emptyArray()
        return arrayOf(VfsUtilCore.pathToUrl(Place.home(Path.of(directory)).toString()))
    }
}
