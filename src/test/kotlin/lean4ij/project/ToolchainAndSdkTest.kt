package lean4ij.project

import lean4ij.language.Lean4SdkType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.nio.file.Files

class ToolchainAndSdkTest {

    @Rule
    @JvmField
    val tempFolder = TemporaryFolder()

    @Test
    fun toolchainDirEncodingAndDecodingRoundTrip() {
        val toolchain = "leanprover/lean4:v4.30.0-rc2"
        val dirName = ToolchainService.toolchainToDirName(toolchain)
        assertEquals("leanprover--lean4---v4.30.0-rc2", dirName)
        assertEquals(toolchain, ElanService.decodeElanDirName(dirName))
    }

    @Test
    fun mergeAndSortToolchainsOrdersLocalNewestFirstAndDeduplicates() {
        val local = listOf(
            "leanprover/lean4:v4.11.0-rc3",
            "lean4-stage0",
            "leanprover/lean4:v4.24.0",
            "leanprover/lean4:v4.30.0-rc2",
            "leanprover/lean4:v4.30.0-rc1",
            "leanprover/lean4:v4.29.0",
            "lean4",
        )
        val bundled = listOf(
            "v4.30.0-rc1",
            "v4.29.0",
            "v4.28.0",
        )
        val merged = ElanService.mergeAndSortToolchains(local, bundled)
        assertEquals(
            listOf(
                "leanprover/lean4:v4.30.0-rc2",
                "leanprover/lean4:v4.30.0-rc1",
                "leanprover/lean4:v4.29.0",
                "leanprover/lean4:v4.24.0",
                "leanprover/lean4:v4.11.0-rc3",
                "lean4",
                "lean4-stage0",
                "v4.28.0",
            ),
            merged,
        )
    }

    @Test
    fun sdkTypeExtractsVersionAndNameAndValidatesHome() {
        val sdkType = Lean4SdkType()
        val home = "/home/user/.elan/toolchains/leanprover--lean4---v4.30.0-rc2"
        assertEquals("v4.30.0-rc2", sdkType.getVersionString(home))
        assertEquals("lean4 v4.30.0-rc2", sdkType.suggestSdkName(null, home))

        val emptyDir = tempFolder.newFolder("empty-tc").toPath()
        assertFalse(sdkType.isValidSdkHome(emptyDir.toString()))

        val unixTc = tempFolder.newFolder("unix-tc").toPath()
        Files.createDirectories(unixTc.resolve("bin"))
        Files.createFile(unixTc.resolve("bin/lean"))
        assertTrue(sdkType.isValidSdkHome(unixTc.toString()))

        val winTc = tempFolder.newFolder("win-tc").toPath()
        Files.createDirectories(winTc.resolve("bin"))
        Files.createFile(winTc.resolve("bin/lean.exe"))
        assertTrue(sdkType.isValidSdkHome(winTc.toString()))
    }
}
