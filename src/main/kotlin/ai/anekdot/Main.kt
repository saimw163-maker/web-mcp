package ai.anekdot

import io.ktor.utils.io.streams.asInput
import io.modelcontextprotocol.kotlin.sdk.server.Server
import io.modelcontextprotocol.kotlin.sdk.server.ServerOptions
import io.modelcontextprotocol.kotlin.sdk.server.StdioServerTransport
import io.modelcontextprotocol.kotlin.sdk.types.CallToolResult
import io.modelcontextprotocol.kotlin.sdk.types.Implementation
import io.modelcontextprotocol.kotlin.sdk.types.ServerCapabilities
import io.modelcontextprotocol.kotlin.sdk.types.TextContent
import io.modelcontextprotocol.kotlin.sdk.types.ToolSchema
import kotlinx.coroutines.Job
import kotlinx.coroutines.runBlocking
import kotlinx.io.asSink
import kotlinx.io.buffered
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

internal const val SERVER_NAME = "web-mcp-server"
internal const val SERVER_VERSION = "0.1.0"

/**
 * Creates the MCP server with all tools registered.
 * Exposed (internal) so tests exercise the real server setup.
 */
internal fun createServer(): Server {
    val server = Server(
        Implementation(
            name = SERVER_NAME,
            version = SERVER_VERSION,
        ),
        ServerOptions(
            capabilities = ServerCapabilities(
                tools = ServerCapabilities.Tools(listChanged = false),
            ),
        ),
    )

    server.addTool(
        name = "ping",
        description = "A simple ping tool to verify the server is working",
        inputSchema = ToolSchema(
            properties = buildJsonObject {
                putJsonObject("message") {
                    put("type", JsonPrimitive("string"))
                    put("description", JsonPrimitive("Optional message to echo back"))
                }
            },
        ),
    ) { request ->
        val message = request.arguments?.get("message")?.jsonPrimitive?.content ?: ""
        val response = if (message.isEmpty()) "pong" else "pong: $message"
        CallToolResult(content = listOf(TextContent(text = response)))
    }

    return server
}

fun main() = runBlocking {
    val server = createServer()

    val transport = StdioServerTransport(
        input = System.`in`.asInput().buffered(),
        output = System.out.asSink().buffered(),
    )

    val session = server.createSession(transport)
    val done = Job()
    session.onClose {
        done.complete()
    }
    done.join()
}
