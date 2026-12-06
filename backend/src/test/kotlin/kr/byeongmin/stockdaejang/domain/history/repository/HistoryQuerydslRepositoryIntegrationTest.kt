package kr.byeongmin.stockdaejang.domain.history.repository

import kr.byeongmin.stockdaejang.domain.dashboard.repository.DashboardPositionRepository
import kr.byeongmin.stockdaejang.domain.stock.repository.StockRepository
import kr.byeongmin.stockdaejang.domain.trade.dto.CreateTradeRequestDto
import kr.byeongmin.stockdaejang.domain.trade.entity.Trade
import kr.byeongmin.stockdaejang.domain.trade.repository.TradeRepository
import kr.byeongmin.stockdaejang.domain.trade.service.TradeService
import kr.byeongmin.stockdaejang.domain.trade.types.TradeType
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.testcontainers.service.connection.ServiceConnection
import org.springframework.data.domain.PageRequest
import org.testcontainers.junit.jupiter.Container
import org.testcontainers.junit.jupiter.Testcontainers
import org.testcontainers.postgresql.PostgreSQLContainer
import java.math.BigDecimal
import java.time.OffsetDateTime
import kotlin.test.assertEquals

@SpringBootTest
@Testcontainers
class HistoryQuerydslRepositoryIntegrationTest {
	@Autowired
	private lateinit var repository: HistoryQuerydslRepository

	@Autowired
	private lateinit var tradeService: TradeService

	@Autowired
	private lateinit var dashboardPositionRepository: DashboardPositionRepository

	@Autowired
	private lateinit var tradeRepository: TradeRepository

	@Autowired
	private lateinit var stockRepository: StockRepository

	@BeforeEach
	fun clearHistory() {
		dashboardPositionRepository.deleteAllInBatch()
		tradeRepository.deleteAllInBatch()
		stockRepository.deleteAllInBatch()
	}

	@Test
	fun `증권사로 거르면 그 증권사의 거래만 조회하고 개수도 그만큼 센다`() {
		// Given
		tradeService.createTrade(trade(stockCode = "HST001", brokerageCode = "264", executedAt = "2026-08-01T10:00"))
		tradeService.createTrade(trade(stockCode = "HST001", brokerageCode = "238", executedAt = "2026-08-01T11:00"))
		tradeService.createTrade(trade(stockCode = "HST002", brokerageCode = "264", executedAt = "2026-08-01T12:00"))

		// When
		val rows = findPage(brokerageCode = "238")
		val rowCount = count(brokerageCode = "238")

		// Then
		assertEquals(1L, rowCount)
		assertEquals(listOf("HST001"), rows.map { it.stock.stockCode })
		assertEquals("238", rows.single().brokerage.code)
	}

	@Test
	fun `같은 종목을 여러 번 매수해도 매수한 종목 목록에는 한 번만 나온다`() {
		// Given
		tradeService.createTrade(trade(stockCode = "HST001", brokerageCode = "264", executedAt = "2026-08-01T10:00"))
		tradeService.createTrade(trade(stockCode = "HST001", brokerageCode = "238", executedAt = "2026-08-01T11:00"))
		tradeService.createTrade(trade(stockCode = "HST002", brokerageCode = "264", executedAt = "2026-08-01T12:00"))

		// When
		val tradedStocks = repository.findTradedStocks(TradeType.BUY)

		// Then
		assertEquals(listOf("HST001", "HST002"), tradedStocks.map { it.stockCode }.sorted())
	}

	private fun findPage(brokerageCode: String? = null): List<Trade> {
		return repository.findPage(
			side = TradeType.BUY,
			stockNameOrCode = null,
			from = null,
			to = null,
			ownerId = null,
			brokerageCode = brokerageCode,
			pageable = PageRequest.of(0, 25)
		)
	}

	private fun count(brokerageCode: String? = null): Long {
		return repository.count(
			side = TradeType.BUY,
			stockNameOrCode = null,
			from = null,
			to = null,
			ownerId = null,
			brokerageCode = brokerageCode
		)
	}

	private fun trade(stockCode: String, brokerageCode: String, executedAt: String): CreateTradeRequestDto {
		return CreateTradeRequestDto(
			brokerageCode = brokerageCode,
			executedAt = OffsetDateTime.parse("$executedAt:00+09:00"),
			isEtf = false,
			stockCode = stockCode,
			market = "KRX",
			ownerId = 1,
			quantity = BigDecimal.ONE,
			stockName = "이력 테스트 종목",
			side = TradeType.BUY,
			unitPrice = 100
		)
	}

	companion object {
		@Container
		@ServiceConnection
		@JvmStatic
		val postgres = PostgreSQLContainer("postgres:17-alpine")
	}
}
