package lean4ij.project

import kotlinx.coroutines.channels.ClosedReceiveChannelException
import kotlinx.coroutines.channels.ClosedSendChannelException
import lean4ij.infoview.external.isWebSocketDisconnect
import org.eclipse.lsp4j.jsonrpc.ResponseErrorException
import org.eclipse.lsp4j.jsonrpc.messages.ResponseError
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class LeanFileAndRouteErrorTest {

    @Test
    fun ignorableRpcErrorsAreRecognized() {
        assertTrue(LeanFile.isIgnorableRpcError(ResponseErrorException(ResponseError(-32603, "The file worker for file:///a.lean has been terminated.", null))))
        assertTrue(LeanFile.isIgnorableRpcError(ResponseErrorException(ResponseError(-32801, "Cannot process request to closed file 'file:///a.lean'", null))))
        assertTrue(LeanFile.isIgnorableRpcError(ResponseErrorException(ResponseError(-32603, "elaboration interrupted", null))))
        assertTrue(LeanFile.isIgnorableRpcError(ResponseErrorException(ResponseError(-32601, "No RPC method 'Lean.Widget.getInteractiveDiagnostics' found", null))))
        assertTrue(LeanFile.isIgnorableRpcError(ResponseErrorException(ResponseError(-32602, "Cannot decode params in RPC call 'foo'", null))))

        assertFalse(LeanFile.isIgnorableRpcError(ResponseErrorException(ResponseError(-32603, null, null))))
        assertFalse(LeanFile.isIgnorableRpcError(ResponseErrorException(ResponseError(-32603, "internal failure", null))))
    }

    @Test
    fun webSocketDisconnectCauseChainIsDetected() {
        assertTrue(ClosedReceiveChannelException("closed").isWebSocketDisconnect())
        assertTrue(ClosedSendChannelException("closed").isWebSocketDisconnect())
        assertTrue(IOException("broken pipe").isWebSocketDisconnect())
        assertTrue(RuntimeException("send failed", IOException("connection reset")).isWebSocketDisconnect())

        assertFalse(IllegalStateException("unexpected state").isWebSocketDisconnect())
    }
}
