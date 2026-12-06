package kr.byeongmin.stockdaejang.global.config

import ch.qos.logback.classic.Level
import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import com.sun.net.httpserver.HttpServer
import kr.byeongmin.stockdaejang.global.error.CommonError
import kr.byeongmin.stockdaejang.global.exception.BusinessException
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.slf4j.LoggerFactory
import org.springframework.web.client.RestClient
import java.net.InetSocketAddress
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class RestClientConfigTest {
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
    private val logCapture = LogCapture(LoggerFactory.getLogger(RestClientConfig::class.java) as Logger)

    @AfterEach
    fun tearDown() {
        server.stop(0)
        logCapture.close()
    }

    @Test
    fun `외부 API가 오류를 반환하면 외부 API 예외로 변환한다`() {
        // Given
        val restClient = restClientRespondingServerError("외부 서비스 실패")

        // When
        val exception = assertFailsWith<BusinessException> {
            restClient.get().uri(FAILING_PATH).retrieve().toBodilessEntity()
        }

        // Then
        assertEquals(CommonError.EXTERNAL_API_ERROR, exception.errorType)
    }

    @Test
    fun `외부 API 오류 응답 본문이 길면 로그에는 앞부분만 남긴다`() {
        // Given
        val restClient = restClientRespondingServerError("a".repeat(4_096) + "BODY-END")

        // When
        assertFailsWith<BusinessException> {
            restClient.get().uri(FAILING_PATH).retrieve().toBodilessEntity()
        }

        // Then
        val logMessage = logCapture.events.single().formattedMessage
        assertTrue(logMessage.contains("a".repeat(4_096)))
        assertFalse(logMessage.contains("BODY-END"))
    }

    private fun restClientRespondingServerError(body: String): RestClient {
        server.createContext(FAILING_PATH) { exchange ->
            val bytes = body.toByteArray()
            exchange.sendResponseHeaders(500, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
        server.start()
        return RestClientConfig().configureRestClient(
            restClientBuilder = RestClient.builder(),
            baseUrl = "http://127.0.0.1:${server.address.port}"
        )
    }

    private class LogCapture(private val logger: Logger) : AutoCloseable {
        private val originalLevel = logger.level
        private val appender = ListAppender<ILoggingEvent>()

        init {
            appender.start()
            logger.addAppender(appender)
            logger.level = Level.DEBUG
        }

        val events: List<ILoggingEvent>
            get() {
                return appender.list
            }

        override fun close() {
            logger.detachAppender(appender)
            logger.level = originalLevel
            appender.stop()
        }
    }

    private companion object {
        const val FAILING_PATH = "/always-fail"
    }
}
