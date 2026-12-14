package lean4ij.language

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.projectRoots.AdditionalDataConfigurable
import com.intellij.openapi.projectRoots.Sdk
import com.intellij.openapi.projectRoots.SdkAdditionalData
import com.intellij.openapi.projectRoots.SdkModel
import com.intellij.openapi.projectRoots.SdkModificator
import com.intellij.openapi.projectRoots.SdkType
import com.intellij.openapi.roots.OrderRootType
import com.intellij.openapi.vfs.VfsUtil
import org.jdom.Element
import java.nio.file.Path
import kotlin.io.path.exists
import kotlin.io.path.isDirectory

class Lean4SdkType : SdkType("Lean4") {

    companion object {
        private const val LEAN_BIN = "bin/lean"
        private const val SRC_LEAN = "src/lean"

        val INSTANCE: Lean4SdkType
            get() = SdkType.findInstance(Lean4SdkType::class.java)
    }

    override fun saveAdditionalData(additionalData: SdkAdditionalData, additional: Element) {
    }

    /**
     * Suggest the default elan toolchains directory so users can browse installed toolchains.
     */
    override fun suggestHomePath(): String? {
        val elanToolchains = Path.of(System.getProperty("user.home"), ".elan", "toolchains")
        return if (elanToolchains.isDirectory()) elanToolchains.toString() else null
    }

    override fun suggestHomePaths(): MutableCollection<String> {
        val elanToolchains = Path.of(System.getProperty("user.home"), ".elan", "toolchains")
        if (!elanToolchains.isDirectory()) return mutableListOf()
        return elanToolchains.toFile().listFiles()
            ?.filter { it.isDirectory }
            ?.map { it.absolutePath }
            ?.toMutableList() ?: mutableListOf()
    }

    /**
     * A valid Lean SDK home must contain bin/lean (the compiler binary).
     */
    override fun isValidSdkHome(path: String): Boolean {
        val home = Path.of(path)
        return home.resolve(LEAN_BIN).exists() || home.resolve("$LEAN_BIN.exe").exists()
    }

    /**
     * Extract version from the toolchain directory name.
     * e.g. "~/.elan/toolchains/leanprover--lean4---v4.29.0" -> "v4.29.0"
     */
    override fun getVersionString(sdkHome: String): String? {
        val dirName = Path.of(sdkHome).fileName?.toString() ?: return null
        // elan dir format: "leanprover--lean4---v4.29.0" -> restore to "leanprover/lean4:v4.29.0"
        val toolchain = dirName.replace("---", ":").replace("--", "/")
        // Extract version part after the last ':'
        val version = toolchain.substringAfterLast(":")
        return version.ifBlank { dirName }
    }

    override fun suggestSdkName(currentSdkName: String?, sdkHome: String): String {
        val version = getVersionString(sdkHome) ?: return "Lean4"
        return "lean4 $version"
    }

    /**
     * Automatically set up source roots when an SDK is configured.
     */
    override fun setupSdkPaths(sdk: Sdk) {
        val homePath = sdk.homePath?.takeIf { it.isNotBlank() } ?: return
        val srcLean = Path.of(homePath, SRC_LEAN)
        if (!srcLean.isDirectory()) return
        val modificator = sdk.sdkModificator
        // Only add if not already present
        val existingRoots = modificator.getRoots(OrderRootType.CLASSES).map { it.path }
        val srcLeanFile = VfsUtil.findFile(srcLean, true) ?: return
        if (existingRoots.none { it == srcLeanFile.path }) {
            modificator.addRoot(srcLeanFile, OrderRootType.CLASSES)
        }
        val app = ApplicationManager.getApplication()
        if (app.isWriteAccessAllowed) {
            modificator.commitChanges()
        } else if (app.isDispatchThread) {
            app.runWriteAction { modificator.commitChanges() }
        } else {
            app.invokeAndWait {
                app.runWriteAction { modificator.commitChanges() }
            }
        }
    }

    override fun createAdditionalDataConfigurable(
        sdkModel: SdkModel,
        sdkModificator: SdkModificator
    ): AdditionalDataConfigurable? {
        return null
    }

    override fun getPresentableName(): String {
        return "Lean4"
    }

    override fun getIcon() = Lean4Icons.FILE
}