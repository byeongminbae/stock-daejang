package kr.byeongmin.stockdaejang.domain.dashboard.service

import kr.byeongmin.stockdaejang.domain.brokerage.entity.Brokerage
import kr.byeongmin.stockdaejang.domain.dashboard.dto.DashboardBrokerageResponseDto
import kr.byeongmin.stockdaejang.domain.dashboard.dto.DashboardOwnerResponseDto
import kr.byeongmin.stockdaejang.domain.dashboard.dto.DashboardResponseDto
import kr.byeongmin.stockdaejang.domain.dashboard.dto.DashboardStockResponseDto
import kr.byeongmin.stockdaejang.domain.dashboard.entity.DashboardPosition
import kr.byeongmin.stockdaejang.domain.dashboard.repository.DashboardPositionQuerydslRepository
import kr.byeongmin.stockdaejang.domain.owner.entity.Owner
import kr.byeongmin.stockdaejang.domain.stock.dto.MarketPriceDto
import kr.byeongmin.stockdaejang.domain.stock.dto.MarketStockCodesDto
import kr.byeongmin.stockdaejang.domain.stock.entity.Stock
import kr.byeongmin.stockdaejang.domain.stock.service.DomesticMarketPriceService
import kr.byeongmin.stockdaejang.domain.stock.types.DomesticMarketSession
import org.junit.jupiter.api.Test
import org.mockito.Mockito.*
import java.math.BigDecimal
import java.time.OffsetDateTime
import kotlin.test.assertEquals
import kotlin.test.assertNull

class DashboardServiceTest {
	private val owner = Owner(1, "병민")
	private val dashboardPositionQuerydslRepository = mock(DashboardPositionQuerydslRepository::class.java)
	private val domesticMarketPriceService = mock(DomesticMarketPriceService::class.java)
	private val dashboardService = DashboardService(dashboardPositionQuerydslRepository, domesticMarketPriceService)

	@Test
	fun `보유 포지션과 시세가 있으면 대시보드와 소유주와 증권사와 종목 단계의 금액과 종목 비중을 반환한다`() {
		// Given
		prepareDashboard(
			positions = listOf(
				position(quantity = 2, totalBuyAmount = 2_000),
				position(quantity = 2, totalBuyAmount = 4_000, stockCode = "000660", stockName = "SK하이닉스")
			),
			marketPrices = listOf(
				marketPrice("005930", 2_000, DomesticMarketSession.REGULAR_MARKET),
				marketPrice("000660", 2_500, DomesticMarketSession.REGULAR_MARKET)
			)
		)

		// When
		val dashboard = dashboardService.getDashboard().data

		// Then
		val owner = dashboard.owner("병민")
		val brokerage = owner.brokerages.single()
		val stock = brokerage.stocks.first()
		assertAmount("2", stock.quantity)
		assertAmount("1000", stock.averageBuyPrice)
		assertAmount("2000", stock.totalBuyAmount)
		assertAmount("33.33", stock.brokerageWeight)
		assertAmount("2000", stock.currentPrice)
		assertAmount("4000", stock.valuation)
		assertAmount("2000", stock.unrealizedProfit)
		assertAmount("100", stock.returnRate)
		assertEquals(2, owner.stockCount)
		assertAmount("6000", owner.totalBuyAmount)
		assertAmount("9000", owner.valuation)
		assertAmount("3000", owner.unrealizedProfit)
		assertEquals(2, brokerage.stockCount)
		assertAmount("6000", brokerage.totalBuyAmount)
		assertAmount("9000", brokerage.valuation)
		assertAmount("3000", brokerage.unrealizedProfit)
		assertEquals(2, dashboard.stockCount)
		assertAmount("6000", dashboard.totalBuyAmount)
		assertAmount("9000", dashboard.valuation)
		assertAmount("3000", dashboard.unrealizedProfit)
	}

	@Test
	fun `보유 포지션이 없으면 소유주도 없고 적용 시세 정보도 없다`() {
		// Given
		prepareDashboard(positions = emptyList(), marketPrices = emptyList())

		// When
		val dashboard = dashboardService.getDashboard().data

		// Then
		assertEquals(emptyList(), dashboard.owners)
		assertEquals(0, dashboard.stockCount)
		assertAmount("0", dashboard.totalBuyAmount)
		assertAmount("0", dashboard.valuation)
		assertAmount("0", dashboard.unrealizedProfit)
		assertNull(dashboard.quoteFetchedAt)
		assertNull(dashboard.valuationSession)
	}

	@Test
	fun `시세를 받지 못한 보유 종목은 빼고 나머지 종목만 반환한다`() {
		// Given
		prepareDashboard(
			positions = listOf(
				position(quantity = 1, totalBuyAmount = 1_000),
				position(quantity = 1, totalBuyAmount = 2_000, stockCode = "000660", stockName = "SK하이닉스")
			),
			marketPrices = listOf(marketPrice("005930", 1_500, DomesticMarketSession.PRE_MARKET))
		)

		// When
		val dashboard = dashboardService.getDashboard().data

		// Then
		val stocks = dashboard.owner("병민").brokerages.single().stocks
		assertEquals(listOf("005930"), stocks.map(DashboardStockResponseDto::stockCode))
	}

	@Test
	fun `가장 최근에 적용한 시세의 시각과 장 구분을 반환한다`() {
		// Given
		prepareDashboard(
			positions = listOf(
				position(quantity = 1, totalBuyAmount = 1_000),
				position(quantity = 1, totalBuyAmount = 2_000, stockCode = "000660", stockName = "SK하이닉스")
			),
			marketPrices = listOf(
				marketPrice("005930", 1_500, DomesticMarketSession.PRE_MARKET, "2026-08-14T08:30:00+09:00"),
				marketPrice("000660", 2_500, DomesticMarketSession.AFTER_MARKET, "2026-08-14T18:00:00+09:00")
			)
		)

		// When
		val dashboard = dashboardService.getDashboard().data

		// Then
		assertEquals("2026-08-14T18:00+09:00", dashboard.quoteFetchedAt)
		assertEquals(DomesticMarketSession.AFTER_MARKET, dashboard.valuationSession)
	}

	@Test
	fun `같은 종목을 두 증권사에 보유하면 증권사별 종목은 분리하고 종목 수는 중복 없이 센다`() {
		// Given
		prepareDashboard(
			positions = listOf(
				position(quantity = 2, totalBuyAmount = 2_000, brokerage = Brokerage(1, "264", "키움증권")),
				position(quantity = 1, totalBuyAmount = 1_000, brokerage = Brokerage(2, "238", "미래에셋증권"))
			),
			marketPrices = listOf(marketPrice("005930", 1_500, DomesticMarketSession.REGULAR_MARKET))
		)

		// When
		val dashboard = dashboardService.getDashboard().data

		// Then
		val owner = dashboard.owner("병민")
		assertEquals(setOf("264", "238"), owner.brokerages.map(DashboardBrokerageResponseDto::brokerageCode).toSet())
		owner.brokerages.forEach { brokerage -> assertAmount("100", brokerage.stocks.single().brokerageWeight) }
		assertEquals(1, owner.stockCount)
		assertEquals(1, dashboard.stockCount)
	}

	@Test
	fun `포지션의 수량과 총매입액으로 매수평균단가를 계산한다`() {
		// Given
		prepareDashboard(
			positions = listOf(position(quantity = 4, totalBuyAmount = 4_800)),
			marketPrices = listOf(marketPrice("005930", 1_000, DomesticMarketSession.REGULAR_MARKET))
		)

		// When
		val dashboard = dashboardService.getDashboard().data

		// Then
		val stock = dashboard.owner("병민").brokerages.single().stocks.single()
		assertAmount("4", stock.quantity)
		assertAmount("1200", stock.averageBuyPrice)
		assertAmount("4800", stock.totalBuyAmount)
	}

	@Test
	fun `보유 포지션은 증권사명 순서로 반환한다`() {
		// Given
		prepareDashboard(
			positions = listOf(
				position(quantity = 3, totalBuyAmount = 3_000, brokerage = Brokerage(2, "238", "미래에셋증권")),
				position(quantity = 2, totalBuyAmount = 2_000, brokerage = Brokerage(3, "279", "DB금융투자"))
			),
			marketPrices = listOf(marketPrice("005930", 1_000, DomesticMarketSession.REGULAR_MARKET))
		)

		// When
		val dashboard = dashboardService.getDashboard().data

		// Then
		val brokerages = dashboard.owner("병민").brokerages
		assertEquals(listOf("279", "238"), brokerages.map(DashboardBrokerageResponseDto::brokerageCode))
	}

	private fun prepareDashboard(positions: List<DashboardPosition>, marketPrices: List<MarketPriceDto>) {
		val heldStockCodes = positions.map { position -> position.stock.stockCode }.distinct()
		`when`(dashboardPositionQuerydslRepository.findAll()).thenReturn(positions)
		`when`(domesticMarketPriceService.getMarketPrices(MarketStockCodesDto(heldStockCodes)))
			.thenReturn(marketPrices.associateBy(MarketPriceDto::stockCode))
	}

	private fun position(
		quantity: Long,
		totalBuyAmount: Long,
		stockCode: String = "005930",
		stockName: String = "삼성전자",
		brokerage: Brokerage = Brokerage(1, "264", "키움증권")
	): DashboardPosition {
		return DashboardPosition(
			owner = owner,
			stock = Stock.of(stockCode, stockName, "코스피", false),
			brokerage = brokerage,
			quantity = BigDecimal.valueOf(quantity),
			totalBuyAmount = BigDecimal.valueOf(totalBuyAmount)
		)
	}

	private fun marketPrice(
		stockCode: String,
		price: Long,
		session: DomesticMarketSession,
		localTradedAt: String = "2026-08-14T10:00:00+09:00"
	): MarketPriceDto {
		return MarketPriceDto(
			stockCode = stockCode,
			localTradedAt = OffsetDateTime.parse(localTradedAt),
			price = BigDecimal.valueOf(price),
			marketSession = session,
			stockName = "종목"
		)
	}

	private fun DashboardResponseDto.owner(ownerName: String): DashboardOwnerResponseDto {
		return owners.single { owner -> owner.ownerName == ownerName }
	}

	private fun assertAmount(expected: String, actual: BigDecimal?) {
		assertEquals(0, BigDecimal(expected).compareTo(actual), "expected $expected but was $actual")
	}
}
