package lean4ij.infoview.external

import com.google.gson.Gson
import com.google.gson.JsonElement
import com.intellij.openapi.components.service
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.diagnostic.thisLogger
import com.intellij.openapi.editor.colors.ColorKey
import com.intellij.openapi.editor.colors.EditorColors
import com.intellij.openapi.editor.colors.EditorColorsListener
import com.intellij.openapi.editor.colors.EditorColorsManager
import com.intellij.openapi.editor.colors.EditorColorsScheme
import com.intellij.openapi.editor.colors.TextAttributesKey
import com.intellij.openapi.project.Project
import com.intellij.ui.jcef.JBCefScrollbarsHelper
import io.ktor.server.application.*
import org.eclipse.lsp4j.jsonrpc.ResponseErrorException
import org.eclipse.lsp4j.jsonrpc.json.MessageJsonHandler
import io.ktor.server.http.content.*
import io.ktor.server.request.*
import io.ktor.server.response.*
import io.ktor.server.routing.*
import io.ktor.server.websocket.*
import io.ktor.websocket.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.ClosedReceiveChannelException
import kotlinx.coroutines.channels.ClosedSendChannelException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import lean4ij.infoview.Lean4TextAttributesKeys
import lean4ij.infoview.external.data.ApplyEditParam
import lean4ij.infoview.external.data.InfoviewEvent
import lean4ij.lsp.LeanLanguageServer
import lean4ij.lsp.data.RpcCallParamsRaw
import lean4ij.lsp.data.RpcConnectParams
import lean4ij.lsp.data.DefinitionTarget
import lean4ij.project.LeanProjectService
import lean4ij.util.fromJson
import java.awt.Color
import java.io.IOException

private val logger = logger<ExternalInfoViewService>()

/**
 * Gson used for everything sent over the websocket to the browser infoview.
 *
 * Events wrap lsp4j objects (e.g. `PublishDiagnosticsParams`, `InitializeResult`), and a plain `Gson()` serializes
 * them reflectively: with lsp4j 1.0 (2026.x IDEs / LSP4IJ 0.21+) `Diagnostic.message` is an `Either<String, MarkupContent>`
 * and came out as `{"left": "..."}`, `DiagnosticSeverity` came out as `"Error"` instead of `1`, etc. The infoview
 * then rendered the message object as a React child and crashed the whole page (blank infoview that never recovers).
 * `MessageJsonHandler` carries the lsp4j type adapters (Either, enums, tuples...) and produces wire-format JSON.
 */
private val wsGson: Gson = MessageJsonHandler(emptyMap()).gson

/**
 * copy from https://github.com/ktorio/ktor-samples/blob/main/sse/src/main/kotlin/io/ktor/samples/sse/SseApplication.kt
 * define all routes for external infoview
 */
@OptIn(ExperimentalCoroutinesApi::class)
fun externalInfoViewRoute(project: Project, service : ExternalInfoViewService) : Route.() -> Unit = {
    /**
     * see: https://ktor.io/docs/server-serving-spa.html#serve-customize
     * and https://ktor.io/docs/server-static-content.html
     */
    singlePageApplication {
        useResources = true
        ignoreFiles {
            val pathSegments = it.split(".jar!")
            // this is for handling path in jar file:
            // it seems that plugins are packaged like plugins/.../jar!/index.hmlt
            val path = pathSegments[pathSegments.size-1]
            if (path.startsWith("/assets")) {
                return@ignoreFiles false
            }
            if (path.startsWith("/fonts")) {
                return@ignoreFiles false
            }
            if (path.startsWith("/imports")) {
                return@ignoreFiles false
            }
            if (path == "/index.html") {
                return@ignoreFiles false
            }
            // TODO remove this
            if (path == "/vite.svg") {
                return@ignoreFiles false
            }
            true
        }
    }
    val scopeIO = CoroutineScope(Dispatchers.IO)

    /**
     * TODO here in fact it can raise exception, and makes the frontend stuck at waiting for server
     * TODO Dont know why, once got:
     * kotlinx.coroutines.channels.ClosedReceiveChannelException: Channel was closed
     * 	at kotlinx.coroutines.channels.BufferedChannel.getReceiveException(BufferedChannel.kt:1729)
     * 	at kotlinx.coroutines.channels.BufferedChannel.resumeWaiterOnClosedChannel(BufferedChannel.kt:2171)
     * 	at kotlinx.coroutines.channels.BufferedChannel.resumeReceiverOnClosedChannel(BufferedChannel.kt:2160)
     * 	at kotlinx.coroutines.channels.BufferedChannel.cancelSuspendedReceiveRequests(BufferedChannel.kt:2153)
     * 	at kotlinx.coroutines.channels.BufferedChannel.completeClose(BufferedChannel.kt:1930)
     * 	at kotlinx.coroutines.channels.BufferedChannel.isClosed(BufferedChannel.kt:2209)
     * 	at kotlinx.coroutines.channels.BufferedChannel.isClosedForSend0(BufferedChannel.kt:2184)
     * 	at kotlinx.coroutines.channels.BufferedChannel.isClosedForSend(BufferedChannel.kt:2181)
     * 	at kotlinx.coroutines.channels.BufferedChannel.completeCloseOrCancel(BufferedChannel.kt:1902)
     * 	at kotlinx.coroutines.channels.BufferedChannel.closeOrCancelImpl(BufferedChannel.kt:1795)
     * 	at kotlinx.coroutines.channels.BufferedChannel.close(BufferedChannel.kt:1754)
     * 	at kotlinx.coroutines.channels.SendChannel$DefaultImpls.close$default(Channel.kt:98)
     * 	at io.ktor.websocket.DefaultWebSocketSessionImpl$runIncomingProcessor$1.invokeSuspend(DefaultWebSocketSession.kt:222)
     * 	at kotlin.coroutines.jvm.internal.BaseContinuationImpl.resumeWith(ContinuationImpl.kt:33)
     * 	at kotlinx.coroutines.DispatchedTaskKt.resume(DispatchedTask.kt:235)
     * 	at kotlinx.coroutines.DispatchedTaskKt.resumeUnconfined(DispatchedTask.kt:191)
     * 	at kotlinx.coroutines.DispatchedTaskKt.dispatch(DispatchedTask.kt:163)
     * 	at kotlinx.coroutines.CancellableContinuationImpl.dispatchResume(CancellableContinuationImpl.kt:474)
     * 	at kotlinx.coroutines.CancellableContinuationImpl.completeResume(CancellableContinuationImpl.kt:590)
     * 	at kotlinx.coroutines.channels.BufferedChannelKt.tryResume0(BufferedChannel.kt:2896)
     * 	at kotlinx.coroutines.channels.BufferedChannelKt.access$tryResume0(BufferedChannel.kt:1)
     * 	at kotlinx.coroutines.channels.BufferedChannel$BufferedChannelIterator.tryResumeHasNext(BufferedChannel.kt:1689)
     * 	at kotlinx.coroutines.channels.BufferedChannel.tryResumeReceiver(BufferedChannel.kt:642)
     * 	at kotlinx.coroutines.channels.BufferedChannel.updateCellSend(BufferedChannel.kt:458)
     * 	at kotlinx.coroutines.channels.BufferedChannel.access$updateCellSend(BufferedChannel.kt:36)
     * 	at kotlinx.coroutines.channels.BufferedChannel.send$suspendImpl(BufferedChannel.kt:3089)
     * 	at kotlinx.coroutines.channels.BufferedChannel.send(BufferedChannel.kt)
     * 	at io.ktor.websocket.RawWebSocketJvm$1.invokeSuspend(RawWebSocketJvm.kt:68)
     * 	at kotlin.coroutines.jvm.internal.BaseContinuationImpl.resumeWith(ContinuationImpl.kt:33)
     * 	at kotlinx.coroutines.DispatchedTask.run(DispatchedTask.kt:108)
     * 	at io.netty.util.concurrent.AbstractEventExecutor.runTask(AbstractEventExecutor.java:173)
     * 	at io.netty.util.concurrent.AbstractEventExecutor.safeExecute(AbstractEventExecutor.java:166)
     * 	at io.netty.util.concurrent.SingleThreadEventExecutor.runAllTasks(SingleThreadEventExecutor.java:469)
     * 	at io.netty.channel.nio.NioEventLoop.run(NioEventLoop.java:569)
     * 	at io.netty.util.concurrent.SingleThreadEventExecutor$4.run(SingleThreadEventExecutor.java:994)
     * 	at io.netty.util.internal.ThreadExecutorMap$2.run(ThreadExecutorMap.java:74)
     * 	at io.ktor.server.netty.EventLoopGroupProxy$Companion.create$lambda$1$lambda$0(NettyApplicationEngine.kt:296)
     * 	at io.netty.util.concurrent.FastThreadLocalRunnable.run(FastThreadLocalRunnable.java:30)
     * 	at java.base/java.lang.Thread.run(Thread.java:840)
     * TODO weird, sometimes it seems that all messages no result?
     */
    webSocket("/ws") {
        logger.info("infoview websocket connected: ${call.request.local.remoteAddress}:${call.request.local.remotePort}")
        // one connection per websocket session; disconnected in `finally` so reconnecting clients do not pile up
        // listeners that send into dead sessions
        val messageBusConnection = project.messageBus.connect()
        try {
            val outgoingJob = launch {
                // TODO this is a temporary try catch for https://github.com/onriv/lean4ij/issues/57
                //      in a large chance it's caused by the client closing the connection
                try {
                    val theme = createThemeCss(EditorColorsManager.getInstance().globalScheme)
                    sendWithLog(wsGson.toJson(InfoviewEvent("updateTheme", mapOf("theme" to theme))))

                    messageBusConnection.subscribe<EditorColorsListener>(EditorColorsManager.TOPIC, EditorColorsListener {
                        val scheme = it ?: EditorColorsManager.getInstance().globalScheme
                        scopeIO.launch {
                            @Suppress("NAME_SHADOWING")
                            val themeJson = wsGson.toJson(InfoviewEvent("updateTheme", mapOf("theme" to createThemeCss(scheme))))
                            logger.trace(themeJson)
                            try {
                                sendWithLog(themeJson)
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                if (e.isWebSocketDisconnect()) {
                                    logger.debug("could not send theme update, websocket closed", e)
                                } else {
                                    thisLogger().error("failed to send theme update", e)
                                }
                            }
                        }
                    })

                    val serverRestarted = service.awaitInitializedResult()
                    sendWithLog(wsGson.toJson(InfoviewEvent("serverRestarted", serverRestarted)))
                    service.previousCursorLocation?.let {
                        // This is for showing the goal without moving the cursor at the startup
                        // TODO this should be handled earlier
                        sendWithLog(wsGson.toJson(InfoviewEvent("changedCursorLocation", it)))
                    }
                    // here it's kind of lazy accessing LeanProjectService here directly
                    // TODO here we send all old notificationMessages to new connections that
                    //      starts after the server and the editor has been initialized
                    //      it may cause by restarting the infoview only or starting
                    //      a new tab in the browser
                    //      Not sure if the infoview is designed in such a way or not, it's kind of lazy
                    // TODO and it may keep growing
                    // Here the copy is for avoiding ConcurrentModificationException since
                    // it's also changed in ExternalInfoViewService
                    // TODO it seems still not resolved, and the ConcurrentModificationException comes from Gson serialization, which means that something is changing some NotificationMessage?
                    val copiedMessages = service.notificationMessages.toList()
                    copiedMessages.forEach {
                        sendWithLog(wsGson.toJson(it))
                    }
                    service.events().collect {
                        sendWithLog(wsGson.toJson(it))
                    }
                } catch (e: CancellationException) {
                    // the incoming loop cancels this job when the client disconnects; not an error
                    throw e
                } catch (e: Exception) {
                    if (e.isWebSocketDisconnect()) {
                        logger.debug("infoview websocket closed while sending", e)
                    } else {
                        thisLogger().error(e)
                    }
                }
            }
            runCatching {
                while (true) {
                    // TODO the original example in https://ktor.io/docs/server-websockets.html#handle-multiple-session
                    //      is using consumeEach, but I am not familiar with it
                    // when this throw an exception, it means that the connection from external/jcef infoview closed
                    // the  exception must not be catch inside the while loop
                    val frame = incoming.receive()
                    if (frame is Frame.Text) {
                        val text = frame.readText()
                        logger.trace("ws received: $text")
                        val (requestId, method, data) = text.split(Regex(","), 3)
                        if (method == "createRpcSession") {
                            launchRequest(requestId) {
                                val params: RpcConnectParams = fromJson(data)
                                service.getSession(params.uri)
                            }
                        }
                        // TODO better route than using string match
                        if (method == "sendClientRequest") {
                            launchRequest(requestId) {
                                val params: RpcCallParamsRaw = fromJson(data)
                                val ret = service.rpcCallRaw(params)
                                if (params.method == "Lean.Widget.getGoToLocation") {
                                    val targets : List<DefinitionTarget> = LeanLanguageServer.gson.fromJson(ret)
                                    project.service<LeanProjectService>().getGoToLocation(targets)
                                }
                                ret
                            }
                        }
                        if (method == "applyEdit") {
                            launchRequest(requestId) {
                                val params : ApplyEditParam = fromJson(data)
                                service.applyEdit(params)
                            }
                        }
                    }
                }
            }.onFailure { exception ->
                when {
                    // `incoming` is closed when the client goes away (page reload, tab closed, JCEF dropped the
                    // connection after sleep...). The browser infoview reconnects on its own, so this is routine.
                    exception is CancellationException || exception.isWebSocketDisconnect() ->
                        logger.debug("infoview websocket disconnected: ${closeReason.await()}", exception)
                    else -> thisLogger().error(exception)
                }
            }.also {
                outgoingJob.cancel()
            }
            outgoingJob.join()
        } catch (ex: CancellationException) {
            throw ex
        } catch (ex: Exception) {
            if (ex.isWebSocketDisconnect()) {
                logger.debug("infoview websocket disconnected", ex)
            } else {
                thisLogger().error(ex)
            }
        } finally {
            messageBusConnection.disconnect()
        }
    }

    post("/rpc/debug") {
        val params: RpcCallParamsRaw = call.receiveJson()
        val ret = service.rpcCallRaw(params)
        if (ret == null) {
            call.respond("null")
        } else {
            call.respondJson(ret!!)
        }
    }

}

/**
 * TODO the vscode prefix is unnecessary?
 * TODO absolutely this require some refactor
 */
fun createThemeCss(scheme: EditorColorsScheme) : String {
    val foreground : String = scheme.defaultForeground.toHexRgba()
    val background : String = scheme.defaultBackground.toHexRgba()
    // read temp json, to debug color without restart
    // val themeStr = Files.readString(File("D:/theme.json").toPath())
    // TODO static this, rather than using a map
    val themeStr = """
        {
          "--colorf3f3f3": "DOCUMENTATION_COLOR",
          "--coloradd6ff": "SELECTION_BACKGROUND",
          "--color616161": "DEFAULT_IDENTIFIER.foreground",
          "--vscode-goal-hyp-color": "DEFAULT_INSTANCE_FIELD.foreground",
          "--vscode-goal-inaccessible": "DEFAULT_LINE_COMMENT.foreground"
        }
    """.trimIndent()
    val theme = Gson().fromJson(themeStr, Map::class.java) as Map<String, String>
    val themeSb = StringBuilder()
    theme.forEach { (t, u) ->
        if (!u.contains(".")) {
            val colorKey = ColorKey.find(u)
            val color = scheme.getColor(colorKey)
            themeSb.append("    ${t}: ${color?.toHexRgba() ?: foreground};\n")
            return@forEach
        }
        val (keyStr, attrStr) = u.split(".")
        val attrKey = TextAttributesKey.find(keyStr)
        val attr = scheme.getAttributes(attrKey)
        // Fix #170: some themes return null for foreground/background colors
        if (attrStr == "foreground") {
            themeSb.append("    ${t}: ${attr?.foregroundColor?.toHexRgba() ?: foreground};\n")
        }
        if (attrStr == "background") {
            themeSb.append("    ${t}: ${attr?.backgroundColor?.toHexRgba() ?: background};\n")
        }
    }
    // TODO should define some TextAttributesKey for this

    val traceLineHoverBackground = scheme.getColor(EditorColors.CARET_ROW_COLOR)?.toHexRgba()?:background

    // check https://plugins.jetbrains.com/docs/intellij/jcef.html?from=jetbrains.org#disposing-resources
    val scrollbarStyle = if (JcefSupport.isSupported) JBCefScrollbarsHelper.buildScrollbarsStyle() else ""
    val headerForeground = scheme.getAttributes(Lean4TextAttributesKeys.Header.key)?.foregroundColor?.toHexRgba() ?: foreground
    return """:root {
${themeSb}    --header-foreground-color: $headerForeground;
    --vscode-editor-background: $background;
    --vscode-editor-foreground: $foreground;
    /* fonts */
    font-size: ${scheme.editorFontSize}px;
    --vscode-editor-font-family: '${scheme.editorFontName}', 'JuliaMono', 'Source Code Pro', 'STIX Two Math', monospace;
    --vscode-editor-font-size: ${scheme.editorFontSize}px;
    --trace-line-hover-background: $traceLineHoverBackground;
}
$scrollbarStyle
"""//.trimIndent()
    // --vscode-diffEditor-insertedTextBackground: ${TextAttributesKeys.hexOf(scheme, TextAttributesKeys.InsertedText)};
    // --vscode-diffEditor-removedTextBackground: ${TextAttributesKeys.RemovedText.hexOf(scheme)};
    // --vscode-goal-hyp-color: ${TextAttributesKeys.GoalHyp.hexOf(scheme)};
    // --vscode-goal-inaccessible: ${TextAttributesKeys.GoalInaccessible.hexOf(scheme)};
}

private fun Color.toHexRgba() = "#" + String.format("%08X", rgb).let {
    // The order is different, in css alpha channel is in the last...
    it.substring(2, 8) + it.substring(0, 2)
}

private suspend inline fun <reified T> ApplicationCall.receiveJson(): T {
    return fromJson(receiveText())
}

private suspend fun ApplicationCall.respondJson(a: Any) {
    respond(toJson(a))
}

private suspend fun WebSocketSession.sendWithLog(msg: String) {
    logger.trace("ws send: $msg")
    send(msg)
}

/**
 * Runs a request coming from the browser infoview and always answers it: with `data` on success, with `error`
 * on failure. Before, a failing request was only logged and the frontend promise stayed pending forever, so
 * the infoview kept showing "Updating..." for that position. Lean's error codes are passed through, which lets
 * the infoview apply its own retry logic (e.g. `ContentModified`, `RpcNeedsReconnect`).
 */
private fun DefaultWebSocketServerSession.launchRequest(requestId: String, block: suspend () -> Any?) = launch {
    val id = requestId.toInt()
    val resp: Map<String, Any?> = try {
        mapOf("requestId" to id, "method" to "rpcResponse", "data" to block())
    } catch (e: CancellationException) {
        throw e
    } catch (e: ResponseErrorException) {
        logger.warn("ws request $id failed: ${e.responseError}")
        mapOf("requestId" to id, "method" to "rpcResponse",
            "error" to mapOf("code" to e.responseError.code, "message" to e.responseError.message))
    } catch (e: Exception) {
        logger.error("ws request $id failed", e)
        mapOf("requestId" to id, "method" to "rpcResponse",
            "error" to mapOf("code" to -32603, "message" to (e.message ?: e.toString())))
    }
    try {
        sendWithLog(wsGson.toJson(resp))
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        if (e.isWebSocketDisconnect()) {
            logger.debug("ws request $id response dropped after disconnect", e)
        } else {
            thisLogger().error("failed to send ws request $id response", e)
        }
    }
}

/**
 * Returns `true` if this throwable or any link in its [Throwable.cause] chain represents a
 * routine WebSocket/socket disconnect (closed channel or I/O error) rather than an internal bug (#209).
 */
internal fun Throwable.isWebSocketDisconnect(): Boolean {
    var cur: Throwable? = this
    while (cur != null) {
        if (cur is ClosedReceiveChannelException ||
            cur is ClosedSendChannelException ||
            cur is IOException) {
            return true
        }
        cur = cur.cause
    }
    return false
}

inline fun <reified T> fromJson(json: String) : T {
    return LeanLanguageServer.gson.fromJson(json, T::class.java)
}

fun toJsonElement(json: String): JsonElement {
    return LeanLanguageServer.gson.fromJson(json, JsonElement::class.java)
}

fun toJson(any: Any): String {
    return LeanLanguageServer.gson.toJson(any)
}