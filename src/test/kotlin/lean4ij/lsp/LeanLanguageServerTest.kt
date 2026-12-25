package lean4ij.lsp

import com.google.gson.JsonElement
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import lean4ij.lsp.data.InteractiveGoalsParams
import lean4ij.lsp.data.PlainGoalParams
import lean4ij.lsp.data.Position
import org.eclipse.lsp4j.TextDocumentIdentifier
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.lang.reflect.Proxy
import java.util.concurrent.CompletableFuture

class LeanLanguageServerTest {

    @Test
    fun cancellingTheCoroutineCancelsTheRequest() = runBlocking {
        // lsp4j sends `$/cancelRequest` when the future it returned is cancelled
        val request = CompletableFuture<JsonElement?>()
        val server = Proxy.newProxyInstance(
            javaClass.classLoader, arrayOf(InternalLeanLanguageServer::class.java)
        ) { _, method, _ ->
            check(method.name == "rpcCall") { "unexpected call: ${method.name}" }
            request
        } as InternalLeanLanguageServer
        val textDocument = TextDocumentIdentifier("file:///A.lean")
        val position = Position(0, 0)
        val params = InteractiveGoalsParams("1", PlainGoalParams(textDocument, position), textDocument, position)

        val job = launch(start = CoroutineStart.UNDISPATCHED) {
            LeanLanguageServer(server).getInteractiveGoals(params)
        }
        assertFalse(request.isDone)
        job.cancelAndJoin()
        assertTrue(request.isCancelled)
    }
}
