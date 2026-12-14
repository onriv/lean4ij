package lean4ij.sdk

import com.intellij.openapi.application.Application
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.ModalityState
import com.intellij.openapi.components.Service
import com.intellij.openapi.diagnostic.thisLogger
import com.intellij.openapi.project.Project
import com.intellij.openapi.project.modules
import com.intellij.openapi.projectRoots.ProjectJdkTable
import com.intellij.openapi.projectRoots.Sdk
import com.intellij.openapi.roots.ModuleRootModificationUtil
import com.intellij.openapi.roots.OrderRootType
import com.intellij.openapi.roots.ProjectRootManager
import com.intellij.openapi.util.Computable
import com.intellij.openapi.vfs.VfsUtil
import lean4ij.language.Lean4SdkType
import lean4ij.project.ToolchainService
import lean4ij.util.notifyErr
import java.nio.file.Path
import java.nio.file.Paths
import kotlin.io.path.exists
import kotlin.io.path.isDirectory

@Service(Service.Level.PROJECT)
class SdkService(private val project: Project) {

    fun getLeanVersion(): String? {
        return ToolchainService.readToolchain(project)
    }

    fun getHomePath(toolchain: String): Path? {
        val toolchainPath = ToolchainService.resolveToolchainPath(toolchain)
        if (toolchainPath == null) {
            val dirName = ToolchainService.toolchainToDirName(toolchain)
            val expected = Path.of(System.getProperty("user.home"), ".elan", "toolchains", dirName)
            project.notifyErr("Path $expected does not exist. Please try to setup the toolchain outside the IDE.")
            return null
        }
        if (!toolchainPath.isDirectory()) {
            project.notifyErr("Path $toolchainPath is not a directory. Please check if the toolchain setup correctly.")
            return null
        }
        return toolchainPath
    }

    /**
     * Defer SDK/module wiring to a non-modal EDT slot (#133).
     *
     * Both call sites can land in a modal context — the new-project wizard
     * runs inside `runWithModalProgressBlockingInternal`, so doing
     * `ModuleRootModificationUtil.updateModel` from there fires workspace
     * model events whose `assertWriteActionAllowed` rejects the modal
     * modality. Hopping to non-modal waits until the modal closes.
     */
    fun setupModule() {
        val toolchain = getLeanVersion() ?: return
        val toolchainPath = getHomePath(toolchain)?.toString() ?: return
        val sdkName = toolchain.substringAfterLast("/").replace(':', ' ')
        ApplicationManager.getApplication().invokeLater(
            { doSetupModule(toolchainPath, sdkName) },
            ModalityState.nonModal(),
            project.disposed,
        )
    }

    private fun doSetupModule(toolchainPath: String, sdkName: String) {
        val sdk = getOrCreateSdk(sdkName, toolchainPath) ?: return
        val basePath = project.basePath ?: return
        // Use the first module rather than requiring exactly one — IntelliJ projects
        // may have multiple modules (e.g. when opened from existing sources).
        val module = project.modules.firstOrNull() ?: run {
            thisLogger().warn("No modules found in project, skipping SDK setup")
            return
        }
        thisLogger().info("current module is $basePath")
        try {
            ModuleRootModificationUtil.updateModel(module) { rootModule ->
                rootModule.sdk = sdk
                rootModule.contentEntries.firstOrNull()?.run {
                    val lakePath = Paths.get(basePath, ".lake")
                    if (lakePath.exists()) {
                        VfsUtil.findFile(lakePath, true)?.let { lakeVFile ->
                            addExcludeFolder(lakeVFile)
                        }
                    }
                }
            }
            ApplicationManager.getApplication().runWriteAction {
                ProjectRootManager.getInstance(project).projectSdk = sdk
            }
            project.save()
        } catch (e: Exception) {
            thisLogger().error("Failed to setup module SDK", e)
        }
    }

    private fun getOrCreateSdk(sdkName: String, toolchainPath: String): Sdk? {
        val sdkType = Lean4SdkType.INSTANCE
        val jdkTable = ProjectJdkTable.getInstance()
        val application = ApplicationManager.getApplication()
        val existing = jdkTable.findJdk(sdkName)
        if (existing != null) {
            repairSdkIfNeeded(existing, sdkType, toolchainPath, application)
            return existing
        }
        return try {
            application.runWriteAction(Computable<Sdk> {
                val newSdk = jdkTable.createSdk(sdkName, sdkType)
                // Mutate homePath/versionString via SdkModificator (direct setter throws in 2026.x).
                val modificator = newSdk.sdkModificator
                modificator.homePath = toolchainPath
                modificator.versionString = sdkType.getVersionString(toolchainPath)
                modificator.commitChanges()
                sdkType.setupSdkPaths(newSdk)
                jdkTable.addJdk(newSdk)
                newSdk
            })
        } catch (e: Exception) {
            thisLogger().error("Failed to create Lean SDK", e)
            null
        }
    }

    private fun repairSdkIfNeeded(
        sdk: Sdk,
        sdkType: Lean4SdkType,
        toolchainPath: String,
        application: Application,
    ) {
        try {
            if (sdk.homePath.isNullOrBlank() || sdk.versionString.isNullOrBlank()) {
                application.runWriteAction {
                    val modificator = sdk.sdkModificator
                    if (modificator.homePath.isNullOrBlank()) {
                        modificator.homePath = toolchainPath
                    }
                    if (modificator.versionString.isNullOrBlank()) {
                        modificator.versionString = sdkType.getVersionString(toolchainPath)
                    }
                    modificator.commitChanges()
                }
            }
            if (sdk.rootProvider.getFiles(OrderRootType.CLASSES).isEmpty()) {
                sdkType.setupSdkPaths(sdk)
            }
        } catch (e: Exception) {
            thisLogger().warn("Failed to repair existing Lean SDK '${sdk.name}'", e)
        }
    }
}
