package lean4ij.language

import com.intellij.lexer.Lexer
import com.intellij.testFramework.LexerTestCase
import lean4ij.language.psi.TokenType

/**
 * Term-level keywords (`let`, `if`, `do`, ...) must be lexed as keywords, while identifiers that merely start
 * with a keyword (`letter`, `info`, `dot`) must stay identifiers (longest match).
 */
class Lean4LexerTest : LexerTestCase() {

    override fun createLexer(): Lexer = Lean4LexerAdapter()

    override fun getDirPath(): String = "src/test/testData"

    private fun tokenTypes(text: String): List<String> {
        val lexer = createLexer()
        lexer.start(text)
        val result = mutableListOf<String>()
        while (lexer.tokenType != null) {
            if (lexer.tokenType != TokenType.WHITE_SPACE) {
                result.add("${lexer.tokenType}:${lexer.tokenText}")
            }
            lexer.advance()
        }
        return result
    }

    fun testLetIsKeyword() {
        assertEquals(
            listOf("KEYWORD_COMMAND6:let", "IDENTIFIER:x", "ASSIGN::=", "NUMBER:1"),
            tokenTypes("let x := 1")
        )
    }

    fun testTermKeywords() {
        for (kw in listOf("let", "if", "then", "else", "do", "return", "show", "from", "calc", "fun", "match", "have")) {
            assertEquals(kw, listOf("KEYWORD_COMMAND6:$kw"), tokenTypes(kw))
        }
    }

    fun testIdentifiersStartingWithKeyword() {
        for (id in listOf("letter", "info", "dot", "iff", "thenX", "let'", "do_it", "fromJson")) {
            assertEquals(id, listOf("IDENTIFIER:$id"), tokenTypes(id))
        }
    }

    fun testVariableIsKeyword() {
        assertEquals(listOf("KEYWORD_COMMAND4:variable"), tokenTypes("variable"))
    }

    fun testAddedKeywordsAreLexedCorrectly() {
        for (kw in listOf("infixl", "infix", "prefix", "postfix", "notation", "abbrev", "inductive", "coinductive", "constant", "axiom", "opaque", "nonrec")) {
            assertEquals(kw, listOf("KEYWORD_COMMAND4:$kw"), tokenTypes(kw))
        }
        for (kw in listOf("#print", "#check_failure")) {
            assertEquals(kw, listOf("KEYWORD_COMMAND5:$kw"), tokenTypes(kw))
        }
        for (kw in listOf("for", "unless", "try", "catch", "finally", "throw")) {
            assertEquals(kw, listOf("KEYWORD_COMMAND6:$kw"), tokenTypes(kw))
        }
        for (kw in listOf("sorry", "admit")) {
            assertEquals(kw, listOf("KEYWORD_SORRY:$kw"), tokenTypes(kw))
        }
    }

    fun testIdentifiersStartingWithAddedKeywords() {
        for (id in listOf("prefix_x", "forAll", "notation1", "abbrev_a", "inductive2", "tryIt", "admit_me", "throwErr", "opaque_x", "nonrec1", "axiom_1", "constant_fn")) {
            assertEquals(id, listOf("IDENTIFIER:$id"), tokenTypes(id))
        }
    }
}
