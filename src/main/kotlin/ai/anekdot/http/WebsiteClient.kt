package ai.anekdot.http

import io.ktor.client.HttpClient
import io.ktor.client.HttpClientConfig
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.engine.cio.CIO
import io.ktor.client.network.sockets.ConnectTimeoutException
import io.ktor.client.plugins.DefaultRequest
import io.ktor.client.plugins.HttpRequestTimeoutException
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.ResponseException
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.plugins.defaultRequest
import io.ktor.client.plugins.logging.LogLevel
import io.ktor.client.plugins.logging.Logging
import io.ktor.client.request.get
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.request.url
import io.ktor.client.request.parameter
import io.ktor.client.request.header
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.contentType
import io.ktor.http.charset
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import java.net.SocketTimeoutException as JavaSocketTimeoutException
import java.net.UnknownHostException
import java.nio.charset.Charset
import kotlin.math.pow

class WebsiteClient private constructor(
    private val client: HttpClient,
    private val rateLimiter: RateLimiter,
    private val retryConfig: RetryConfig,
) {
    companion object {
        fun create(
            config: Config = Config(),
            engine: HttpClientEngine = CIO.create(),
            engineConfig: HttpClientConfig<*>.() -> Unit = {},
        ): WebsiteClient {
            val rateLimiter = RateLimiter(config.maxRequestsPerMinute)
            val httpClient = HttpClient(engine) {
                engineConfig()
                defaultRequest {
                    url(config.baseUrl)
                    header(HttpHeaders.UserAgent, config.userAgent)
                    header(HttpHeaders.Accept, "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
                    header(HttpHeaders.AcceptLanguage, "ru,en;q=0.9")
                    header(HttpHeaders.AcceptEncoding, "gzip, deflate")
                }
                install(HttpTimeout) {
                    connectTimeoutMillis = config.connectTimeoutMs.toLong()
                    requestTimeoutMillis = config.requestTimeoutMs.toLong()
                }
                install(ContentNegotiation) {
                    json(Json { ignoreUnknownKeys = true })
                }
                install(Logging) {
                    level = LogLevel.HEADERS
                }
                followRedirects = config.followRedirects
                expectSuccess = config.expectSuccess
            }
            return WebsiteClient(httpClient, rateLimiter, config.retryConfig)
        }
    }

    suspend fun get(path: String, params: Map<String, String> = emptyMap()): String {
        return executeWithRetry { attempt ->
            rateLimiter.acquire()
            client.get(path) {
                url { params.forEach { (k, v) -> parameter(k, v) } }
            }.bodyAsText()
        }
    }

    suspend fun post(path: String, body: Any? = null, params: Map<String, String> = emptyMap()): String {
        return executeWithRetry { attempt ->
            rateLimiter.acquire()
            client.post(path) {
                url { params.forEach { (k, v) -> parameter(k, v) } }
                if (body != null) {
                    contentType(ContentType.Application.Json)
                    setBody(body)
                }
            }.bodyAsText()
        }
    }

    suspend fun getHtml(path: String, params: Map<String, String> = emptyMap()): String {
        return executeWithRetry { attempt ->
            rateLimiter.acquire()
            val response = client.get(path) {
                url { params.forEach { (k, v) -> parameter(k, v) } }
            }
            val charset = response.contentType()?.charset() ?: Charsets.UTF_8
            response.bodyAsText(charset)
        }
    }

    private suspend fun <T> executeWithRetry(block: suspend (Int) -> T): T {
        var lastException: Throwable? = null
        for (attempt in 0..retryConfig.maxRetries) {
            try {
                return withContext(Dispatchers.IO) { block(attempt) }
            } catch (e: Exception) {
                lastException = e
                if (!isRetryable(e) || attempt == retryConfig.maxRetries) {
                    throw e
                }
                val delayMs = calculateBackoff(attempt)
                delay(delayMs)
            }
        }
        throw lastException!!
    }

    private fun isRetryable(e: Throwable): Boolean {
        return when (e) {
            is JavaSocketTimeoutException -> true
            is ConnectTimeoutException -> true
            is HttpRequestTimeoutException -> true
            is UnknownHostException -> true
            is java.net.ConnectException -> true
            is ResponseException -> {
                e.response.status.value in 500..599
            }
            else -> false
        }
    }

    private fun calculateBackoff(attempt: Int): Long {
        val baseDelay = retryConfig.baseDelayMs
        val maxDelay = retryConfig.maxDelayMs
        val exponentialDelay = (baseDelay * 2.0.pow(attempt)).toLong()
        val jitter = (Math.random() * 0.3 * exponentialDelay).toLong()
        return (exponentialDelay + jitter).coerceAtMost(maxDelay)
    }

    suspend fun close() {
        client.close()
    }

    data class Config(
        val baseUrl: String = "https://anekdot.ru",
        val userAgent: String = "Mozilla/5.0 (compatible; WebMCP/1.0; +https://github.com/anekdot-mcp)",
        val connectTimeoutMs: Int = 10_000,
        val requestTimeoutMs: Int = 30_000,
        val followRedirects: Boolean = true,
        val expectSuccess: Boolean = true,
        val maxRequestsPerMinute: Int = 30,
        val retryConfig: RetryConfig = RetryConfig(),
    )

    data class RetryConfig(
        val maxRetries: Int = 3,
        val baseDelayMs: Long = 1000,
        val maxDelayMs: Long = 30_000,
    )
}

/**
 * Fixed-window rate limiter: grants at most [maxPermitsPerMinute] permits per
 * one-minute window. [acquire] suspends the caller until a permit is available.
 *
 * Window rollover and permit accounting are guarded by a single lock, so the
 * window reset and the counter reset are atomic with respect to each other.
 */
class RateLimiter(private val maxPermitsPerMinute: Int) {
    private val lock = Any()
    private var windowStart = System.currentTimeMillis()
    private var permitsUsed = 0

    suspend fun acquire() {
        while (true) {
            val waitMs = synchronized(lock) {
                val now = System.currentTimeMillis()
                val elapsed = now - windowStart
                if (elapsed >= WINDOW_MS) {
                    windowStart = now
                    permitsUsed = 0
                }
                if (permitsUsed < maxPermitsPerMinute) {
                    permitsUsed++
                    return
                }
                WINDOW_MS - elapsed
            }
            delay(waitMs.coerceAtLeast(1))
        }
    }

    private companion object {
        const val WINDOW_MS = 60_000L
    }
}
