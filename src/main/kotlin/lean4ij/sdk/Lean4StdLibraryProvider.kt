package lean4ij.sdk

import com.intellij.openapi.diagnostic.thisLogger
import com.intellij.openapi.project.Project
import com.intellij.openapi.roots.AdditionalLibraryRootsListener
import com.intellij.openapi.roots.AdditionalLibraryRootsProvider
import com.intellij.openapi.vfs.LocalFileSystem
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.ConcurrentHashMap
import kotlin.io.path.isDirectory
import kotlin.io.path.name
import kotlin.io.path.notExists

/**
 * from julia-intellij, check src/org/ice1000/julia/lang/module/julia-sdks.kt
 */
class Lean4StdLibraryProvider : AdditionalLibraryRootsProvider() {
    override fun getAdditionalProjectLibraries(project: Project): Collection<LeanLibrary> {
        val basePath = project.basePath ?: return listOf()
        val packagesPath = Path.of(basePath, ".lake")
        if (packagesPath.notExists()) {
            return listOf()
        }
        val candidates = try {
            Files.list(packagesPath).use { stream ->
                stream.filter { it.isDirectory() && it.name == "packages" }.toList()
            }
        } catch (e: IOException) {
            // e.g. .lake deleted concurrently by `lake clean`
            thisLogger().info("cannot list $packagesPath: $e")
            return listOf()
        }
        return candidates.mapNotNull { path ->
            val file = LocalFileSystem.getInstance().findFileByNioFile(path)
            if (file == null) {
                refreshLater(project, path)
            }
            file?.let { LeanLibrary(path.name, it) }
        }
    }

    private fun refreshLater(project: Project, path: Path) {
        // the index may ask again before the refresh is done -> refresh each path only once at a time
        if (pendingRefreshes.putIfAbsent(path, Unit) != null) {
            return
        }
        LocalFileSystem.getInstance().refreshNioFiles(listOf(path), true, false) {
            pendingRefreshes.remove(path)
            if (project.isDisposed) return@refreshNioFiles
            val file = LocalFileSystem.getInstance().findFileByNioFile(path) ?: return@refreshNioFiles
            AdditionalLibraryRootsListener.fireAdditionalLibraryChanged(
                project, path.name, emptyList(), listOf(file), Lean4StdLibraryProvider::class.java.name
            )
        }
    }

    companion object {
        private val pendingRefreshes = ConcurrentHashMap<Path, Unit>()
    }
}
