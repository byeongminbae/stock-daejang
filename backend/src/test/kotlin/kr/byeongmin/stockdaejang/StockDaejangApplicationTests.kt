package kr.byeongmin.stockdaejang

import kr.byeongmin.stockdaejang.domain.stock.types.DomesticMarketSession
import kr.byeongmin.stockdaejang.domain.trade.types.TradeType
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.testcontainers.service.connection.ServiceConnection
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import org.testcontainers.junit.jupiter.Container
import org.testcontainers.junit.jupiter.Testcontainers
import org.testcontainers.postgresql.PostgreSQLContainer
import tools.jackson.databind.JsonNode
import tools.jackson.databind.ObjectMapper
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@SpringBootTest
@AutoConfigureMockMvc
@Testcontainers
class StockDaejangApplicationTests {
    @Autowired
    private lateinit var mockMvc: MockMvc

    @Autowired
    private lateinit var objectMapper: ObjectMapper

    companion object {
        @Container
        @ServiceConnection
        @JvmStatic
        val postgres = PostgreSQLContainer("postgres:17-alpine")
    }

    @Test
    fun `공개 API 문서를 열면 모든 동작이 요약과 JSON 응답을 갖는다`() {
        // Given

        // When
        val operations = apiOperations(openApiDocument())

        // Then
        assertTrue(operations.isNotEmpty())
        operations.forEach { (name, operation) ->
            assertTrue(operation.path("summary").asString().isNotBlank(), "$name summary가 비어 있습니다.")
            assertEquals(1, operation.path("tags").size(), "$name 태그는 하나여야 합니다.")
            operation.path("responses").properties().forEach { (statusCode, response) ->
                val content = response.path("content")
                assertFalse(content.path("application/json").isMissingNode, "$name $statusCode 응답의 JSON 미디어 타입이 없습니다.")
                assertTrue(content.path("*/*").isMissingNode, "$name $statusCode 응답이 모호한 */* 미디어 타입을 사용합니다.")
            }
            val requestBody = operation.path("requestBody")
            if (!requestBody.isMissingNode) {
                assertTrue(requestBody.path("required").asBoolean(), "$name 요청 본문은 필수여야 합니다.")
            }
        }
    }

    @Test
    fun `공개 API 문서를 열면 모든 파라미터가 설명과 예시를 갖는다`() {
        // Given

        // When
        val operations = apiOperations(openApiDocument())

        // Then
        operations.forEach { (name, operation) ->
            operation.path("parameters").forEach { parameter ->
                val parameterName = parameter.path("name").asString()
                assertTrue(parameter.path("description").asString().isNotBlank(), "$name 파라미터 $parameterName 설명이 비어 있습니다.")
                assertFalse(parameter.path("example").isMissingNode, "$name 파라미터 $parameterName 예시가 없습니다.")
            }
        }
    }

    @Test
    fun `공개 API 문서를 열면 모든 스키마와 필드가 설명을 갖는다`() {
        // Given

        // When
        val schemas = openApiDocument().path("components").path("schemas")

        // Then
        schemas.properties().forEach { (schemaName, schema) ->
            assertTrue(schema.path("description").asString().isNotBlank(), "$schemaName 설명이 비어 있습니다.")
            schema.path("properties").properties().forEach { (propertyName, property) ->
                assertTrue(property.path("description").asString().isNotBlank(), "$schemaName.$propertyName 설명이 비어 있습니다.")
            }
        }
    }

    @Test
    fun `ETF 여부 필드는 etf가 아닌 isEtf 이름으로 문서화된다`() {
        // Given

        // When
        val schemas = openApiDocument().path("components").path("schemas")

        // Then
        schemas.properties().forEach { (schemaName, schema) ->
            assertTrue(schema.path("properties").path("etf").isMissingNode, "$schemaName.isEtf가 etf라는 잘못된 이름으로 문서화되었습니다.")
        }
        assertFalse(schemas.path("CreateTradeRequestDto").path("properties").path("isEtf").isMissingNode)
    }

    @Test
    fun `거래 구분 파라미터는 거래 구분 값을 한 번씩만 노출한다`() {
        // Given
        val tradeTypeParameterNames = setOf("side", "tradeType")

        // When
        val tradeTypeParameters = apiOperations(openApiDocument()).values
            .flatMap { operation -> operation.path("parameters").values() }
            .filter { parameter -> parameter.path("name").asString() in tradeTypeParameterNames }

        // Then
        assertTrue(tradeTypeParameters.isNotEmpty())
        tradeTypeParameters.forEach { parameter ->
            assertEquals(TradeType.entries.map(TradeType::name), parameter.path("schema").path("enum").values().map { it.asString() })
        }
    }

    @Test
    fun `보유 종목이 없을 수 있어 대시보드 시세 시각과 장 구분은 null 가능으로 문서화된다`() {
        // Given

        // When
        val dashboard = openApiDocument().path("components").path("schemas").path("DashboardResponseDto").path("properties")

        // Then
        assertNullable(dashboard.path("quoteFetchedAt"), "string")
        val valuationSession = dashboard.path("valuationSession")
        assertNullable(valuationSession, "string")
        assertEquals(
            DomesticMarketSession.entries.map(DomesticMarketSession::name),
            valuationSession.path("enum").values().map { it.asString() }
        )
    }

    private fun openApiDocument(): JsonNode {
        return objectMapper.readTree(
            mockMvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk)
                .andReturn()
                .response
                .contentAsByteArray
        )
    }

    private fun apiOperations(document: JsonNode): Map<String, JsonNode> {
        return document.path("paths").properties()
            .filter { (path, _) -> path.startsWith("/api/") }
            .flatMap { (path, methods) ->
                methods.properties().map { (method, operation) -> "$method $path" to operation }
            }
            .toMap()
    }

    private fun assertNullable(property: JsonNode, valueType: String) {
        val documentedTypes = property.path("type")
        if (documentedTypes.isArray) {
            assertEquals(setOf(valueType, "null"), documentedTypes.values().map { it.asString() }.toSet())
        } else {
            assertEquals(valueType, documentedTypes.asString())
            assertTrue(property.path("nullable").asBoolean(), "$valueType 필드는 null일 수 있어야 합니다.")
        }
    }
}
