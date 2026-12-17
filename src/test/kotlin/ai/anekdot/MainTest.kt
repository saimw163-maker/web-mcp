package ai.anekdot

import io.modelcontextprotocol.kotlin.sdk.client.Client
import io.modelcontextprotocol.kotlin.sdk.server.Server
import io.modelcontextprotocol.kotlin.sdk.testing.ChannelTransport
import io.modelcontextprotocol.kotlin.sdk.types.Implementation
import io.modelcontextprotocol.kotlin.sdk.types.ListToolsResult
import io.modelcontextprotocol.kotlin.sdk.types.TextContent
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class MainTest {

    private lateinit var server: Server
    private lateinit var client: Client
    private lateinit var linkedTransports: ChannelTransport.LinkedTransports

    @BeforeEach
    fun setUp() {
        linkedTransports = ChannelTransport.createLinkedPair()
        server = createServer()

        runBlocking {
            server.createSession(linkedTransports.serverTransport)

            client = Client(
                Implementation(
                    name = "test-client",
                    version = "1.0.0",
                ),
            )
            client.connect(linkedTransports.clientTransport)
        }
    }

    @AfterEach
    fun tearDown() {
        runBlocking {
            client.close()
        }
    }

    @Test
    fun `test ping tool without arguments`() {
        val result = runBlocking {
            client.callTool("ping", emptyMap())
        }

        assertNotNull(result)
        assertTrue(result.isError == null || result.isError == false)
        assertEquals(1, result.content.size)

        val textContent = result.content.first() as TextContent
        assertEquals("pong", textContent.text)
    }

    @Test
    fun `test ping tool with message argument`() {
        val args = mapOf<String, Any?>("message" to "hello")
        val result = runBlocking {
            client.callTool("ping", args)
        }

        assertNotNull(result)
        assertTrue(result.isError == null || result.isError == false)

        val textContent = result.content.first() as TextContent
        assertEquals("pong: hello", textContent.text)
    }

    @Test
    fun `test list tools returns ping`() {
        val result: ListToolsResult = runBlocking {
            client.listTools()
        }

        assertNotNull(result)
        assertTrue(result.tools.isNotEmpty())

        val pingTool = result.tools.find { it.name == "ping" }
        assertNotNull(pingTool)
        assertEquals("A simple ping tool to verify the server is working", pingTool.description)
    }
}
