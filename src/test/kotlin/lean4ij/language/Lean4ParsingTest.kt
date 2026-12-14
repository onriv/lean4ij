package lean4ij.language

import com.intellij.psi.PsiErrorElement
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.testFramework.ParsingTestCase

/**
 * check https://plugins.jetbrains.com/docs/intellij/parsing-test.html#define-a-parsing-test
 * for how the skeleton for the test class
 *
 * the TLDR way to creating parsing related test:
 * 1. add a method with name like `test<SomeSpec>`, for example test<ParsingDefinition>, and add `doTest(true)` to its body
 * 2. add a lean file like `<SomeSpec>.lean`
 * 3. run the test, it will fail with message like `junit.framework.AssertionFailedError: No output text found. File src/test/testData/<SomeSpec>.txt created`
 * 4. run it again, adn use it as regression test in future development.
 * 5. (only for windows) Fix the backslash '\' in the txt file to slash '/' for the pipeline run it in linux
 */
class Lean4ParsingTest : ParsingTestCase("", "lean", Lean4ParserDefinition()) {

    fun testParsingDefinition() {
        doTest(true)
    }

    fun testAttributesWithMultipleArgsAndKeywords() {
        val cases = listOf(
            "@[continuity, fun_prop]\ntheorem t : True := trivial",
            "@[simp, ext, aesop 50]\ntheorem t2 : True := trivial",
            "attribute [simp, ext, Foo.bar] my_thm",
            "@[local instance]\ndef inst : Inhabited Nat := ⟨0⟩",
            "@[simps!]\ndef foo := 1",
            "@[simp -high]\ntheorem t3 : True := trivial",
            "@[to_additive (attr := simp)]\ntheorem t4 : True := trivial",
        )
        for (code in cases) {
            val psiFile = parseFile("attr_test.lean", code)
            val errors = PsiTreeUtil.findChildrenOfType(psiFile, PsiErrorElement::class.java)
            assertTrue("Unexpected parse errors for '$code': ${errors.map { it.errorDescription }}", errors.isEmpty())
        }
    }

    /**
     * @return path to test data file directory relative to root of this module.
     */
    override fun getTestDataPath(): String {
        return "src/test/testData"
    }

    override fun includeRanges(): Boolean {
        return true
    }

}