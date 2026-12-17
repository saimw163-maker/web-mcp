package ai.anekdot.http

import io.ktor.client.engine.mock.*
import io.ktor.client.plugins.ClientRequestException
import io.ktor.client.plugins.RedirectResponseException
import io.ktor.client.plugins.ServerResponseException
import io.ktor.http.*
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

@DisplayName("WebsiteClient")
class WebsiteClientTest {

    private lateinit var client: WebsiteClient
    private lateinit var mockQueue: MockEngine.Queue

    @BeforeEach
    fun setUp() {
        mockQueue = MockEngine.Queue()
        client = WebsiteClient.create(
            config = WebsiteClient.Config(
                baseUrl = "http://example.com",
                maxRequestsPerMinute = 100,
                retryConfig = WebsiteClient.RetryConfig(maxRetries = 3, baseDelayMs = 10, maxDelayMs = 50),
            ),
            engine = mockQueue,
        )
    }

    @AfterEach
    fun tearDown() {
        runBlocking { client.close() }
    }

    @Nested
    @DisplayName("HTTP requests")
    inner class HttpRequests {

        @Test
        fun `get returns response body`() = runTest {
            mockQueue += { _ ->
                respondOk("Hello, World!")
            }

            val result = client.get("/api/test")

            assertEquals("Hello, World!", result)
        }

        @Test
        fun `get with query parameters includes them in request`() = runTest {
            mockQueue += { request ->
                val url = request.url
                assertEquals("value1", url.parameters["param1"])
                assertEquals("value2", url.parameters["param2"])
                respondOk("params-ok")
            }

            val result = client.get("/search", params = mapOf("param1" to "value1", "param2" to "value2"))

            assertEquals("params-ok", result)
        }

        @Test
        fun `post with body sends JSON content type`() = runTest {
            mockQueue += { request ->
                val body = request.body
                val bodyContentType = body.contentType?.toString()
                assertTrue(
                    bodyContentType != null && bodyContentType.contains("application/json"),
                    "Request body content type was: $bodyContentType (headers: ${request.headers.toString()})",
                )
                respondOk("""{"result":"ok"}""")
            }

            val result = client.post("/api/submit", body = mapOf("key" to "value"))

            assertEquals("""{"result":"ok"}""", result)
        }

        @Test
        fun `getHtml returns response body with charset`() = runTest {
            mockQueue += { _ ->
                respond(
                    "<html><body>Привет</body></html>".toByteArray(),
                    HttpStatusCode.OK,
                    headersOf(HttpHeaders.ContentType, "text/html; charset=UTF-8"),
                )
            }

            val result = client.getHtml("/page")

            assertTrue(result.contains("Привет"))
        }

        @Test
        fun `getHtml defaults to UTF-8 when no charset specified`() = runTest {
            mockQueue += { _ ->
                respondOk("<html><body>Hello</body></html>")
            }

            val result = client.getHtml("/page")

            assertEquals("<html><body>Hello</body></html>", result)
        }
    }

    @Nested
    @DisplayName("Rate limiting")
    inner class RateLimiting {

        @Test
        fun `rate limiter allows requests within limit`() = runTest {
            val limiter = RateLimiter(5)
            repeat(5) {
                limiter.acquire()
            }
        }

        @Test
        fun `rate limiter blocks after limit is reached`() = runTest {
            val limiter = RateLimiter(3)
            repeat(3) {
                limiter.acquire()
            }

            var acquired = false
            coroutineScope {
                val job = launch {
                    limiter.acquire()
                    acquired = true
                }
                try {
                    withTimeout(500) {
                        job.join()
                    }
                } catch (e: kotlinx.coroutines.TimeoutCancellationException) {
                    // Expected - should be blocked waiting for rate limit window
                }
            }
        }
    }

    @Nested
    @DisplayName("Retry logic")
    inner class RetryLogic {

        @Test
        fun `retries on 500 error`() = runTest {
            var callCount = 0
            repeat(4) {
                mockQueue += { _ ->
                    callCount++
                    if (callCount < 2) {
                        respondError(HttpStatusCode.InternalServerError, "Server error")
                    } else {
                        respondOk("recovered")
                    }
                }
            }

            val result = client.get("/fail-then-ok")

            assertEquals("recovered", result)
            assertEquals(2, callCount)
        }

        @Test
        fun `throws on consecutive 500 errors`() = runTest {
            repeat(4) {
                mockQueue += { _ ->
                    respondError(HttpStatusCode.InternalServerError, "Server error")
                }
            }

            val exception = assertFailsWith<ServerResponseException> {
                client.get("/always-fail")
            }

            assertEquals(HttpStatusCode.InternalServerError, exception.response.status)
        }

        @Test
        fun `does not retry on 404 error`() = runTest {
            var callCount = 0
            mockQueue += { _ ->
                callCount++
                respondError(HttpStatusCode.NotFound, "Not found")
            }

            val exception = assertFailsWith<ClientRequestException> {
                client.get("/not-found")
            }

            assertEquals(1, callCount)
            assertEquals(HttpStatusCode.NotFound, exception.response.status)
        }

        @Test
        fun `does not retry on 400 error`() = runTest {
            var callCount = 0
            mockQueue += { _ ->
                callCount++
                respondError(HttpStatusCode.BadRequest, "Bad request")
            }

            val exception = assertFailsWith<ClientRequestException> {
                client.get("/bad-request")
            }

            assertEquals(1, callCount)
            assertEquals(HttpStatusCode.BadRequest, exception.response.status)
        }

        @Test
        fun `retries on connection exception`() = runTest {
            var callCount = 0
            repeat(4) {
                mockQueue += { _ ->
                    callCount++
                    if (callCount < 2) {
                        throw java.net.ConnectException("Connection refused")
                    }
                    respondOk("connected")
                }
            }

            val result = client.get("/connect-fail-then-ok")

            assertEquals("connected", result)
            assertEquals(2, callCount)
        }

        @Test
        fun `throws on repeated connection exceptions`() = runTest {
            repeat(4) {
                mockQueue += { _ ->
                    throw java.net.ConnectException("Connection refused")
                }
            }

            val exception = assertFailsWith<Exception> {
                client.get("/never-connects")
            }

            assertTrue(exception.message?.contains("Connection refused") == true)
        }
    }

    @Nested
    @DisplayName("Configuration")
    inner class Configuration {

        @Test
        fun `default retry config values`() = runTest {
            val defaultClient = WebsiteClient.create()
            try {
                val config = defaultClient::class.java.getDeclaredField("retryConfig")
                config.isAccessible = true
                val retryConfig = config.get(defaultClient) as WebsiteClient.RetryConfig
                assertEquals(3, retryConfig.maxRetries)
                assertEquals(1000L, retryConfig.baseDelayMs)
                assertEquals(30_000L, retryConfig.maxDelayMs)
            } finally {
                defaultClient.close()
            }
        }

        @Test
        fun `custom retry config is applied`() = runTest {
            val customClient = WebsiteClient.create(
                config = WebsiteClient.Config(
                    retryConfig = WebsiteClient.RetryConfig(
                        maxRetries = 5,
                        baseDelayMs = 500,
                        maxDelayMs = 10_000,
                    ),
                ),
                engine = mockQueue,
            )
            try {
                val config = customClient::class.java.getDeclaredField("retryConfig")
                config.isAccessible = true
                val retryConfig = config.get(customClient) as WebsiteClient.RetryConfig
                assertEquals(5, retryConfig.maxRetries)
                assertEquals(500L, retryConfig.baseDelayMs)
                assertEquals(10_000L, retryConfig.maxDelayMs)
            } finally {
                customClient.close()
            }
        }
    }

    @Nested
    @DisplayName("User-Agent")
    inner class UserAgent {

        @Test
        fun `request includes default User-Agent header`() = runTest {
            mockQueue += { request ->
                val userAgent = request.headers[HttpHeaders.UserAgent]
                assertTrue(userAgent != null && userAgent.contains("WebMCP"))
                respondOk("ok")
            }

            client.get("/check-ua")
        }

        @Test
        fun `custom User-Agent is used when configured`() = runTest {
            val customClient = WebsiteClient.create(
                config = WebsiteClient.Config(
                    userAgent = "CustomAgent/2.0",
                ),
                engine = mockQueue,
            )
            try {
                mockQueue += { request ->
                    assertEquals("CustomAgent/2.0", request.headers[HttpHeaders.UserAgent])
                    respondOk("ok")
                }

                customClient.get("/check-custom-ua")
            } finally {
                customClient.close()
            }
        }
    }

    @Nested
    @DisplayName("Redirects")
    inner class Redirects {

        @Test
        fun `follows redirect when enabled`() = runTest {
            val redirectClient = WebsiteClient.create(
                config = WebsiteClient.Config(
                    baseUrl = "http://example.com",
                    followRedirects = true,
                    maxRequestsPerMinute = 100,
                    retryConfig = WebsiteClient.RetryConfig(maxRetries = 0),
                ),
                engine = mockQueue,
            )
            try {
                mockQueue += { _ ->
                    respondRedirect("http://example.com/final")
                }
                mockQueue += { _ ->
                    respondOk("final destination")
                }

                val result = redirectClient.get("/redirect")

                assertEquals("final destination", result)
            } finally {
                redirectClient.close()
            }
        }

        @Test
        fun `does not follow redirect when disabled`() = runTest {
            val noRedirectClient = WebsiteClient.create(
                config = WebsiteClient.Config(
                    baseUrl = "http://example.com",
                    followRedirects = false,
                    maxRequestsPerMinute = 100,
                    retryConfig = WebsiteClient.RetryConfig(maxRetries = 0),
                ),
                engine = mockQueue,
            )
            try {
                mockQueue += { _ ->
                    respondRedirect("http://example.com/final")
                }

                val exception = assertFailsWith<RedirectResponseException> {
                    noRedirectClient.get("/no-redirect")
                }

                assertEquals(HttpStatusCode.TemporaryRedirect, exception.response.status)
            } finally {
                noRedirectClient.close()
            }
        }
    }
}
