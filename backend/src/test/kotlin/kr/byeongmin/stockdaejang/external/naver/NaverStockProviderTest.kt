package kr.byeongmin.stockdaejang.external.naver

import kr.byeongmin.stockdaejang.domain.stock.types.DomesticMarketSession
import kr.byeongmin.stockdaejang.external.naver.dto.MarketPriceSnapshotDto
import kr.byeongmin.stockdaejang.external.naver.provider.NaverStockProvider
import kr.byeongmin.stockdaejang.global.config.RestClientConfig
import kr.byeongmin.stockdaejang.global.error.CommonError
import kr.byeongmin.stockdaejang.global.exception.BusinessException
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.springframework.http.HttpMethod
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.http.client.ClientHttpRequest
import org.springframework.http.client.ClientHttpRequestFactory
import org.springframework.test.web.client.ExpectedCount
import org.springframework.test.web.client.MockRestServiceServer
import org.springframework.test.web.client.match.MockRestRequestMatchers.method
import org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo
import org.springframework.test.web.client.response.MockRestResponseCreators.withStatus
import org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess
import org.springframework.web.client.RestClient
import org.springframework.web.util.UriComponentsBuilder
import java.io.IOException
import java.math.BigDecimal
import java.net.URI
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class NaverStockProviderTest {
	private val builder = RestClient.builder()
	private val server = MockRestServiceServer.bindTo(builder).build()
	private val provider = NaverStockProvider(RestClientConfig().configureRestClient(builder, BASE_URL))

	@Test
	fun `종목을 검색하면 네이버 검색 결과를 도메인 필터 없이 그대로 옮긴다`() {
		// Given
		server.expect(ExpectedCount.once(), requestTo(searchUri("삼성")))
			.andExpect(method(HttpMethod.GET))
			.andRespond(withSuccess(searchResponse(), MediaType.APPLICATION_JSON))

		// When
		val results = provider.searchStock("삼성")

		// Then
		server.verify()
		assertEquals(2, results.size)
		assertTrue(results[0].isStock)
		assertTrue(results[0].isKorean)
		assertTrue(results[0].hasDomesticStockPage)
		assertEquals(false, results[0].isEtf)
		assertTrue(results[1].isStock)
		assertFalse(results[1].isKorean)
		assertFalse(results[1].hasDomesticStockPage)
		assertNull(results[1].isEtf)
	}

	@Test
	fun `여러 종목의 시세를 한 번에 요청하고 장 구분별 정규장 가격과 시간외 가격을 옮긴다`() {
		// Given
		server.expect(ExpectedCount.once(), requestTo(marketPriceUri("005930,000660,035420")))
			.andExpect(method(HttpMethod.GET))
			.andRespond(
				withSuccess(
					marketPriceResponse(
						priceItem("005930", "240000", "239,000", "REGULAR_MARKET"),
						priceItem("000660", "230000", "234,500", "PRE_MARKET"),
						priceItem("035420", "175000", "178,500", "AFTER_MARKET")
					),
					MediaType.APPLICATION_JSON
				)
			)

		// When
		val snapshots = provider.getMarketPrices(listOf("005930", "000660", "035420"))

		// Then
		server.verify()
		assertAmount(240000, snapshots[0].regularPrice)
		assertAmount(239000, snapshots[0].overPrice)
		assertEquals(DomesticMarketSession.REGULAR_MARKET, snapshots[0].marketSession)
		assertAmount(234500, snapshots[1].overPrice)
		assertEquals(DomesticMarketSession.PRE_MARKET, snapshots[1].marketSession)
		assertAmount(178500, snapshots[2].overPrice)
		assertEquals(DomesticMarketSession.AFTER_MARKET, snapshots[2].marketSession)
	}

	@Test
	fun `시간외 정보가 없으면 정규장 시세로 옮긴다`() {
		// Given
		server.expect(requestTo(marketPriceUri("005930")))
			.andRespond(withSuccess(marketPriceResponse(regularPriceItem("005930")), MediaType.APPLICATION_JSON))

		// When
		val snapshot = provider.getMarketPrices(listOf("005930")).single()

		// Then
		assertEquals(DomesticMarketSession.REGULAR_MARKET, snapshot.marketSession)
		assertNull(snapshot.overPrice)
		assertNull(snapshot.overTradedAt)
	}

	@Test
	fun `알 수 없는 장 구분이 오면 정규장으로 옮긴다`() {
		// Given
		server.expect(requestTo(marketPriceUri("005930")))
			.andRespond(
				withSuccess(marketPriceResponse(priceItem("005930", "255500", "258000", "UNKNOWN")), MediaType.APPLICATION_JSON)
			)

		// When
		val snapshot = provider.getMarketPrices(listOf("005930")).single()

		// Then
		assertEquals(DomesticMarketSession.REGULAR_MARKET, snapshot.marketSession)
	}

	@Test
	fun `요청한 종목 일부가 응답에 없으면 응답에 있는 종목만 반환한다`() {
		// Given
		server.expect(requestTo(marketPriceUri("005930,000660")))
			.andRespond(withSuccess(marketPriceResponse(regularPriceItem("005930")), MediaType.APPLICATION_JSON))

		// When
		val snapshots = provider.getMarketPrices(listOf("005930", "000660"))

		// Then
		assertEquals(listOf("005930"), snapshots.map(MarketPriceSnapshotDto::stockCode))
	}

	@Test
	fun `네이버 응답 형식이 다르면 외부 API 오류를 던진다`() {
		// Given
		server.expect(requestTo(searchUri("삼성")))
			.andRespond(withSuccess("{\"isSuccess\":true}", MediaType.APPLICATION_JSON))

		// When
		val exception = assertThrows<BusinessException> { provider.searchStock("삼성") }

		// Then
		assertEquals(CommonError.EXTERNAL_API_ERROR, exception.errorType)
	}

	@Test
	fun `네이버가 500을 응답하면 외부 API 오류를 던진다`() {
		// Given
		server.expect(requestTo(searchUri("삼성")))
			.andRespond(withStatus(HttpStatus.INTERNAL_SERVER_ERROR).contentType(MediaType.APPLICATION_JSON).body("{}"))

		// When
		val exception = assertThrows<BusinessException> { provider.searchStock("삼성") }

		// Then
		assertEquals(CommonError.EXTERNAL_API_ERROR, exception.errorType)
	}

	@Test
	fun `네이버에 연결하지 못하면 외부 API 오류를 던진다`() {
		// Given
		val failingBuilder = RestClient.builder().requestFactory(FailingRequestFactory())
		val failingProvider = NaverStockProvider(RestClientConfig().configureRestClient(failingBuilder, BASE_URL))

		// When
		val exception = assertThrows<BusinessException> { failingProvider.searchStock("삼성") }

		// Then
		assertEquals(CommonError.EXTERNAL_API_ERROR, exception.errorType)
	}

	@Test
	fun `네이버가 빈 본문을 응답하면 외부 API 오류를 던진다`() {
		// Given
		server.expect(requestTo(searchUri("삼성")))
			.andRespond(withSuccess("", MediaType.APPLICATION_JSON))

		// When
		val exception = assertThrows<BusinessException> { provider.searchStock("삼성") }

		// Then
		assertEquals(CommonError.EXTERNAL_API_ERROR, exception.errorType)
	}

	@Test
	fun `네이버가 실패 응답을 보내면 외부 API 오류를 던진다`() {
		// Given
		server.expect(requestTo(searchUri("삼성")))
			.andRespond(withSuccess("{\"isSuccess\":false,\"result\":{\"items\":[]}}", MediaType.APPLICATION_JSON))

		// When
		val exception = assertThrows<BusinessException> { provider.searchStock("삼성") }

		// Then
		assertEquals(CommonError.EXTERNAL_API_ERROR, exception.errorType)
	}

	private fun searchUri(query: String): URI {
		return UriComponentsBuilder.fromUriString("$BASE_URL/search")
			.queryParam("page", 1)
			.queryParam("q", query)
			.queryParam("size", 30)
			.queryParam("target", "stock")
			.build()
			.encode()
			.toUri()
	}

	private fun marketPriceUri(stockCodes: String): URI {
		return UriComponentsBuilder.fromUriString("$BASE_URL/realTime/marketPrice")
			.queryParam("endType", "stock")
			.queryParam("itemCodes", stockCodes)
			.queryParam("stockType", "domestic")
			.build()
			.encode()
			.toUri()
	}

	private fun searchResponse(): String {
		return """
			{"isSuccess":true,"result":{"items":[
			  {"category":"stock","code":"005930","isEtf":false,"name":"삼성전자","nationCode":"KOR","typeName":"코스피","url":"/domestic/stock/005930/total"},
			  {"category":"stock","code":"AAPL","name":"Apple","nationCode":"USA","typeName":"나스닥","url":"/worldstock/stock/AAPL/total"}
			]}}
		""".trimIndent()
	}

	private fun marketPriceResponse(vararg items: String): String {
		return """{"isSuccess":true,"result":{"datas":[${items.joinToString(",")}]}}"""
	}

	private fun regularPriceItem(stockCode: String): String {
		return """
			{"closePriceRaw":"255500","itemCode":"$stockCode","localTradedAt":"2026-08-11T15:30:00+09:00","stockName":"종목"}
		""".trimIndent()
	}

	private fun priceItem(stockCode: String, regularPrice: String, overPrice: String, session: String): String {
		return """
			{
			  "closePriceRaw":"$regularPrice","itemCode":"$stockCode","localTradedAt":"2026-08-11T15:30:00+09:00",
			  "stockName":"종목","overMarketPriceInfo":{
			    "localTradedAt":"2026-08-11T20:00:00+09:00","overPrice":"$overPrice","tradingSessionType":"$session"
			  }
			}
		""".trimIndent()
	}

	private fun assertAmount(expected: Long, actual: BigDecimal?) {
		assertEquals(0, BigDecimal.valueOf(expected).compareTo(actual), "expected $expected but was $actual")
	}

	private class FailingRequestFactory : ClientHttpRequestFactory {
		override fun createRequest(uri: URI, httpMethod: HttpMethod): ClientHttpRequest {
			throw IOException("Naver connection refused")
		}
	}

	private companion object {
		const val BASE_URL = "https://naver.test/front-api"
	}
}
