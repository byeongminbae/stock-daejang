package kr.byeongmin.stockdaejang.domain.stock.service

import kr.byeongmin.stockdaejang.domain.stock.dto.MarketStockCodesDto
import kr.byeongmin.stockdaejang.domain.stock.provider.ExternalStockProvider
import kr.byeongmin.stockdaejang.domain.stock.types.DomesticMarketSession
import kr.byeongmin.stockdaejang.external.naver.dto.MarketPriceSnapshotDto
import kr.byeongmin.stockdaejang.external.naver.dto.StockSearchResultDto
import kr.byeongmin.stockdaejang.global.error.CommonError
import kr.byeongmin.stockdaejang.global.exception.BusinessException
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.math.BigDecimal
import java.time.Clock
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneOffset
import kotlin.test.assertEquals

class DomesticMarketPriceServiceTest {
	@Test
	fun `요청한 종목이 없으면 시세 제공자를 부르지 않고 빈 결과를 반환한다`() {
		// Given
		val provider = FakeMarketPriceProvider(maxBatchSize = 0)

		// When
		val prices = DomesticMarketPriceService(provider).getMarketPrices(MarketStockCodesDto(emptyList()))

		// Then
		assertEquals(emptyMap(), prices)
		assertEquals(emptyList(), provider.requestedBatches)
	}

	@Test
	fun `시세 제공자의 배치 크기가 0 이하이면 내부 서버 오류를 던진다`() {
		// Given
		val provider = FakeMarketPriceProvider(maxBatchSize = 0)

		// When
		val exception = assertThrows<BusinessException> {
			DomesticMarketPriceService(provider).getMarketPrices(MarketStockCodesDto(listOf("005930")))
		}

		// Then
		assertEquals(CommonError.INTERNAL_SERVER_ERROR, exception.errorType)
	}

	@Test
	fun `종목이 배치 크기보다 많으면 중복을 뺀 종목을 배치로 나눠 요청하고 모든 시세를 반환한다`() {
		// Given
		val provider = FakeMarketPriceProvider(maxBatchSize = 2) { stockCodes ->
			stockCodes.map { stockCode -> snapshot(stockCode, DomesticMarketSession.REGULAR_MARKET) }
		}

		// When
		val prices = DomesticMarketPriceService(provider)
			.getMarketPrices(MarketStockCodesDto(listOf("005930", "000660", "005930", "035420")))

		// Then
		assertEquals(listOf(listOf("005930", "000660"), listOf("035420")), provider.requestedBatches)
		assertEquals(setOf("005930", "000660", "035420"), prices.keys)
	}

	@Test
	fun `배치 하나라도 외부 API 오류가 나면 전체 시세 조회가 실패한다`() {
		// Given
		val provider = FakeMarketPriceProvider(maxBatchSize = 2) { stockCodes ->
			if (stockCodes == listOf("035420")) {
				throw BusinessException(CommonError.EXTERNAL_API_ERROR)
			}
			stockCodes.map { stockCode -> snapshot(stockCode, DomesticMarketSession.REGULAR_MARKET) }
		}

		// When
		val exception = assertThrows<BusinessException> {
			DomesticMarketPriceService(provider).getMarketPrices(MarketStockCodesDto(listOf("005930", "000660", "035420")))
		}

		// Then
		assertEquals(CommonError.EXTERNAL_API_ERROR, exception.errorType)
	}

	@Test
	fun `장 시작 전과 정규장은 정규장 가격을, 시간외 거래 중에는 시간외 가격을 적용한다`() {
		// Given
		val provider = FakeMarketPriceProvider { stockCodes ->
			stockCodes.map { stockCode ->
				when (stockCode) {
					"005930" -> snapshot(stockCode, DomesticMarketSession.PREOPEN)
					"000660" -> snapshot(stockCode, DomesticMarketSession.REGULAR_MARKET)
					"035420" -> snapshot(stockCode, DomesticMarketSession.PRE_MARKET)
					else -> snapshot(stockCode, DomesticMarketSession.AFTER_MARKET)
				}
			}
		}
		val service = DomesticMarketPriceService(provider, fixedClock("2026-08-11T17:59:59Z"))

		// When
		val prices = service.getMarketPrices(MarketStockCodesDto(listOf("005930", "000660", "035420", "051910")))

		// Then
		assertAmount(REGULAR_PRICE, prices.getValue("005930").price)
		assertEquals(DomesticMarketSession.PREOPEN, prices.getValue("005930").marketSession)
		assertAmount(REGULAR_PRICE, prices.getValue("000660").price)
		assertAmount(OVER_PRICE, prices.getValue("035420").price)
		assertEquals(OffsetDateTime.parse(OVER_TRADED_AT), prices.getValue("035420").localTradedAt)
		assertAmount(OVER_PRICE, prices.getValue("051910").price)
		assertEquals(DomesticMarketSession.AFTER_MARKET, prices.getValue("051910").marketSession)
	}

	@Test
	fun `시간외 거래일 다음 날 새벽 3시가 지나면 시간외 대신 정규장 가격을 적용한다`() {
		// Given
		val provider = FakeMarketPriceProvider {
			listOf(snapshot("005930", DomesticMarketSession.AFTER_MARKET))
		}
		val service = DomesticMarketPriceService(provider, fixedClock("2026-08-11T18:00:00Z"))

		// When
		val price = service.getMarketPrices(MarketStockCodesDto(listOf("005930"))).getValue("005930")

		// Then
		assertAmount(REGULAR_PRICE, price.price)
		assertEquals(OffsetDateTime.parse(REGULAR_TRADED_AT), price.localTradedAt)
		assertEquals(DomesticMarketSession.REGULAR_MARKET, price.marketSession)
	}

	@Test
	fun `시간외 거래 중인데 시간외 가격이 없으면 널 캐스팅 오류를 던진다`() {
		// Given
		val provider = FakeMarketPriceProvider {
			listOf(snapshot("005930", DomesticMarketSession.PRE_MARKET).copy(overPrice = null))
		}

		// When
		val exception = assertThrows<BusinessException> {
			DomesticMarketPriceService(provider).getMarketPrices(MarketStockCodesDto(listOf("005930")))
		}

		// Then
		assertEquals(CommonError.NULL_CASTING_ERROR, exception.errorType)
	}

	private fun snapshot(stockCode: String, session: DomesticMarketSession): MarketPriceSnapshotDto {
		return MarketPriceSnapshotDto(
			stockCode = stockCode,
			stockName = "종목",
			regularPrice = BigDecimal.valueOf(REGULAR_PRICE),
			regularTradedAt = OffsetDateTime.parse(REGULAR_TRADED_AT),
			overPrice = BigDecimal.valueOf(OVER_PRICE),
			overTradedAt = OffsetDateTime.parse(OVER_TRADED_AT),
			marketSession = session
		)
	}

	private fun fixedClock(instant: String): Clock {
		return Clock.fixed(Instant.parse(instant), ZoneOffset.UTC)
	}

	private fun assertAmount(expected: Long, actual: BigDecimal) {
		assertEquals(0, BigDecimal.valueOf(expected).compareTo(actual), "expected $expected but was $actual")
	}

	private class FakeMarketPriceProvider(
		override val maxBatchSize: Int = 50,
		private val fetch: (List<String>) -> List<MarketPriceSnapshotDto> = { emptyList() }
	) : ExternalStockProvider {
		val requestedBatches = mutableListOf<List<String>>()

		override fun searchStock(stockName: String): List<StockSearchResultDto> {
			error("not used in this test")
		}

		override fun getMarketPrices(stockCodes: List<String>): List<MarketPriceSnapshotDto> {
			requestedBatches += stockCodes
			return fetch(stockCodes)
		}
	}

	private companion object {
		const val REGULAR_PRICE = 100L
		const val OVER_PRICE = 110L
		const val REGULAR_TRADED_AT = "2026-08-11T15:30:00+09:00"
		const val OVER_TRADED_AT = "2026-08-11T20:00:00+09:00"
	}
}
