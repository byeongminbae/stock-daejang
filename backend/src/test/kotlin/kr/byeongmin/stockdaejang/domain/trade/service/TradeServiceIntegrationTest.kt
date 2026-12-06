package kr.byeongmin.stockdaejang.domain.trade.service

import com.querydsl.core.Tuple
import com.querydsl.jpa.impl.JPAQueryFactory
import kr.byeongmin.stockdaejang.domain.brokerage.entity.QBrokerage.brokerage
import kr.byeongmin.stockdaejang.domain.dashboard.entity.QDashboardPosition.dashboardPosition
import kr.byeongmin.stockdaejang.domain.dashboard.repository.DashboardPositionRepository
import kr.byeongmin.stockdaejang.domain.owner.dto.CreateOwnerRequestDto
import kr.byeongmin.stockdaejang.domain.owner.service.OwnerService
import kr.byeongmin.stockdaejang.domain.stock.entity.QStock.stock
import kr.byeongmin.stockdaejang.domain.stock.repository.StockRepository
import kr.byeongmin.stockdaejang.domain.trade.dto.CreateTradeRequestDto
import kr.byeongmin.stockdaejang.domain.trade.dto.DeleteTradesRequestDto
import kr.byeongmin.stockdaejang.domain.trade.dto.GetPositionAverageRequestDto
import kr.byeongmin.stockdaejang.domain.trade.dto.TradePreviewRequestDto
import kr.byeongmin.stockdaejang.domain.trade.dto.UpdateTradeRequestDto
import kr.byeongmin.stockdaejang.domain.trade.entity.Trade
import kr.byeongmin.stockdaejang.domain.trade.repository.TradeRepository
import kr.byeongmin.stockdaejang.domain.trade.types.TradeErrorType
import kr.byeongmin.stockdaejang.domain.trade.types.TradeType
import kr.byeongmin.stockdaejang.global.exception.BusinessException
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.testcontainers.service.connection.ServiceConnection
import org.testcontainers.junit.jupiter.Container
import org.testcontainers.junit.jupiter.Testcontainers
import org.testcontainers.postgresql.PostgreSQLContainer
import java.math.BigDecimal
import java.time.OffsetDateTime
import kotlin.test.assertEquals
import kotlin.test.assertNull

@SpringBootTest
@Testcontainers
class TradeServiceIntegrationTest {
	@Autowired
	private lateinit var tradeService: TradeService

	@Autowired
	private lateinit var positionService: PositionService

	@Autowired
	private lateinit var ownerService: OwnerService

	@Autowired
	private lateinit var queryFactory: JPAQueryFactory

	@Autowired
	private lateinit var dashboardPositionRepository: DashboardPositionRepository

	@Autowired
	private lateinit var tradeRepository: TradeRepository

	@Autowired
	private lateinit var stockRepository: StockRepository

	@BeforeEach
	fun clearLedger() {
		dashboardPositionRepository.deleteAllInBatch()
		tradeRepository.deleteAllInBatch()
		stockRepository.deleteAllInBatch()
	}

	@Test
	fun `과거 매수 단가를 수정하면 후속 매도의 실현 손익과 포지션을 다시 계산한다`() {
		// Given
		tradeService.createTrade(trade(quantity = 3, unitPrice = 100, executedAt = "2026-08-01T10:00"))
		val secondBuyId = tradeService.createTrade(trade(quantity = 2, unitPrice = 200, executedAt = "2026-08-01T11:00")).data
		val sellId = tradeService.createTrade(
			trade(side = TradeType.SELL, quantity = 2, unitPrice = 200, executedAt = "2026-08-02T10:00")
		).data

		// When
		tradeService.updateTrade(secondBuyId, update(quantity = 2, unitPrice = 300, executedAt = "2026-08-01T11:00"))

		// Then
		assertAmount(40, savedTrade(sellId).realizedProfit)
		assertPosition(quantity = 3, totalBuyAmount = 540)
	}

	@Test
	fun `매수를 후속 매도보다 늦은 시각으로 옮기면 원래 시각부터 다시 계산한다`() {
		// Given
		tradeService.createTrade(trade(quantity = 10, unitPrice = 50, executedAt = "2026-08-01T10:00"))
		val movableBuyId = tradeService.createTrade(trade(quantity = 10, unitPrice = 40, executedAt = "2026-08-03T10:00")).data
		val sellId = tradeService.createTrade(
			trade(side = TradeType.SELL, quantity = 5, unitPrice = 70, executedAt = "2026-08-05T10:00")
		).data

		// When
		tradeService.updateTrade(movableBuyId, update(quantity = 10, unitPrice = 40, executedAt = "2026-08-09T10:00"))

		// Then
		assertAmount(100, savedTrade(sellId).realizedProfit)
		assertAmount(5, savedTrade(sellId).remainingQuantitySnapshot)
		assertAmount(15, heldQuantity())
		assertPosition(quantity = 15, totalBuyAmount = 650)
	}

	@Test
	fun `매도를 다른 소유주 증권사 종목으로 옮기면 원래 포지션과 옮긴 포지션을 모두 다시 계산한다`() {
		// Given
		tradeService.createTrade(trade(quantity = 2, unitPrice = 100, executedAt = "2026-08-01T10:00"))
		val sellId = tradeService.createTrade(
			trade(side = TradeType.SELL, quantity = 1, unitPrice = 200, executedAt = "2026-08-02T10:00")
		).data
		tradeService.createTrade(
			trade(quantity = 2, unitPrice = 50, executedAt = "2026-08-01T09:00", ownerId = 2, brokerageCode = "238", stockCode = "TST002")
		)

		// When
		tradeService.updateTrade(
			sellId,
			update(quantity = 1, unitPrice = 100, executedAt = "2026-08-02T10:00", ownerId = 2, brokerageCode = "238", stockCode = "TST002")
		)

		// Then
		assertAmount(50, savedTrade(sellId).realizedProfit)
		assertAmount(2, heldQuantity())
		assertPosition(quantity = 2, totalBuyAmount = 200)
		assertAmount(1, heldQuantity(ownerId = 2, brokerageCode = "238", stockCode = "TST002"))
		assertPosition(ownerId = 2, brokerageCode = "238", stockCode = "TST002", quantity = 1, totalBuyAmount = 50)
	}

	@Test
	fun `매도를 보유가 없는 포지션으로 옮기면 보유 부족 오류를 던지고 거래를 그대로 둔다`() {
		// Given
		tradeService.createTrade(trade(quantity = 2, unitPrice = 100, executedAt = "2026-08-01T10:00"))
		val sellId = tradeService.createTrade(
			trade(side = TradeType.SELL, quantity = 1, unitPrice = 200, executedAt = "2026-08-02T10:00")
		).data

		// When
		val exception = assertThrows<BusinessException> {
			tradeService.updateTrade(
				sellId,
				update(quantity = 1, unitPrice = 200, executedAt = "2026-08-02T10:00", ownerId = 3, brokerageCode = "218")
			)
		}

		// Then
		assertEquals(TradeErrorType.INSUFFICIENT_HOLDING, exception.errorType)
		assertAmount(100, savedTrade(sellId).realizedProfit)
		assertAmount(1, heldQuantity())
		assertPosition(quantity = 1, totalBuyAmount = 100)
	}

	@Test
	fun `후속 매도가 남은 매수를 지우면 보유 부족 오류를 던지고 삭제를 되돌린다`() {
		// Given
		val buyId = tradeService.createTrade(trade(quantity = 3, unitPrice = 100, executedAt = "2026-08-01T10:00")).data
		val sellId = tradeService.createTrade(
			trade(side = TradeType.SELL, quantity = 2, unitPrice = 200, executedAt = "2026-08-02T10:00")
		).data

		// When
		val exception = assertThrows<BusinessException> {
			tradeService.deleteTrades(DeleteTradesRequestDto(listOf(buyId)))
		}

		// Then
		assertEquals(TradeErrorType.INSUFFICIENT_HOLDING, exception.errorType)
		assertEquals(TradeErrorType.INSUFFICIENT_HOLDING.message, exception.fieldErrors["quantity"])
		assertEquals(2L, tradeRepository.count())
		assertAmount(200, savedTrade(sellId).realizedProfit)
		assertPosition(quantity = 1, totalBuyAmount = 100)
	}

	@Test
	fun `포지션의 거래를 모두 지우면 대시보드 포지션도 사라진다`() {
		// Given
		val firstBuyId = tradeService.createTrade(trade(quantity = 1, unitPrice = 100, executedAt = "2026-08-01T10:00")).data
		val secondBuyId = tradeService.createTrade(trade(quantity = 1, unitPrice = 200, executedAt = "2026-08-01T11:00")).data

		// When
		tradeService.deleteTrades(DeleteTradesRequestDto(listOf(firstBuyId, secondBuyId)))

		// Then
		assertEquals(0L, tradeRepository.count())
		assertNull(position())
	}

	@Test
	fun `다른 증권사에만 보유한 종목을 매도하면 보유 부족 오류를 던진다`() {
		// Given
		tradeService.createTrade(trade(quantity = 2, unitPrice = 100, executedAt = "2026-08-01T10:00"))

		// When
		val exception = assertThrows<BusinessException> {
			tradeService.createTrade(
				trade(side = TradeType.SELL, quantity = 1, unitPrice = 200, executedAt = "2026-08-02T10:00", brokerageCode = "238")
			)
		}

		// Then
		assertEquals(TradeErrorType.INSUFFICIENT_HOLDING, exception.errorType)
		assertEquals(1L, tradeRepository.count())
	}

	@Test
	fun `같은 종목을 여러 증권사에 보유하면 매도한 증권사의 매입 원가로 손익을 계산한다`() {
		// Given
		tradeService.createTrade(trade(quantity = 2, unitPrice = 100, executedAt = "2026-08-01T10:00"))
		tradeService.createTrade(trade(quantity = 2, unitPrice = 50, executedAt = "2026-08-01T11:00", brokerageCode = "238"))

		// When
		val sellId = tradeService.createTrade(
			trade(side = TradeType.SELL, quantity = 1, unitPrice = 200, executedAt = "2026-08-02T10:00", brokerageCode = "238")
		).data

		// Then
		assertAmount(150, savedTrade(sellId).realizedProfit)
		assertAmount(2, heldQuantity())
		assertAmount(1, heldQuantity(brokerageCode = "238"))
	}

	@Test
	fun `보유 수량보다 많이 매도하는 미리보기는 보유 부족 오류를 던진다`() {
		// Given
		tradeService.createTrade(trade(quantity = 3, unitPrice = 100, executedAt = "2026-08-01T10:00"))

		// When
		val exception = assertThrows<BusinessException> {
			tradeService.previewTrade(preview(quantity = 4))
		}

		// Then
		assertEquals(TradeErrorType.INSUFFICIENT_HOLDING, exception.errorType)
	}

	@Test
	fun `매도 미리보기는 그 시점 매수평균단가로 매도액과 예상 손익을 계산한다`() {
		// Given
		tradeService.createTrade(trade(quantity = 2, unitPrice = 180, executedAt = "2026-08-01T10:00"))

		// When
		val preview = tradeService.previewTrade(preview(quantity = 2)).data

		// Then
		assertAmount(400, preview.amount)
		assertAmount(40, preview.expectedProfit)
	}

	@Test
	fun `전량 매도하면 대시보드 포지션을 지운다`() {
		// Given
		tradeService.createTrade(trade(quantity = 10, unitPrice = 100, executedAt = "2026-08-01T10:00"))

		// When
		tradeService.createTrade(trade(side = TradeType.SELL, quantity = 10, unitPrice = 100, executedAt = "2026-08-02T10:00"))

		// Then
		assertNull(position())
	}

	@Test
	fun `전량 매도한 뒤 다시 매수하면 새 매입액으로 대시보드 포지션을 만든다`() {
		// Given
		tradeService.createTrade(trade(quantity = 10, unitPrice = 100, executedAt = "2026-08-01T10:00"))
		tradeService.createTrade(trade(side = TradeType.SELL, quantity = 10, unitPrice = 100, executedAt = "2026-08-02T10:00"))

		// When
		tradeService.createTrade(trade(quantity = 10, unitPrice = 200, executedAt = "2026-08-03T10:00"))

		// Then
		assertPosition(quantity = 10, totalBuyAmount = 2_000)
	}

	@Test
	fun `매수 단가를 수정하면 대시보드 포지션의 매입액을 바꾼다`() {
		// Given
		val buyId = tradeService.createTrade(trade(quantity = 10, unitPrice = 200, executedAt = "2026-08-03T10:00")).data

		// When
		tradeService.updateTrade(buyId, update(quantity = 10, unitPrice = 300, executedAt = "2026-08-03T10:00"))

		// Then
		assertPosition(quantity = 10, totalBuyAmount = 3_000)
	}

	@Test
	fun `같은 종목을 다른 이름으로 다시 거래해도 처음 등록한 종목명을 유지한다`() {
		// Given
		tradeService.createTrade(
			trade(quantity = 1, unitPrice = 100, executedAt = "2026-08-01T10:00", stockCode = "TST004", stockName = "최초 한국어 종목명")
		)

		// When
		tradeService.createTrade(
			trade(quantity = 1, unitPrice = 200, executedAt = "2026-08-01T11:00", stockCode = "TST004", stockName = "English renamed stock")
		)

		// Then
		assertEquals("최초 한국어 종목명", stockRepository.findByStockCode("TST004")?.stockName)
	}

	@Test
	fun `새로 추가한 소유주도 거래할 수 있다`() {
		// Given
		val ownerId = ownerService.createOwner(CreateOwnerRequestDto("새 소유주")).data

		// When
		tradeService.createTrade(trade(quantity = 1, unitPrice = 100, executedAt = "2026-08-01T10:00", ownerId = ownerId))

		// Then
		assertAmount(1, heldQuantity(ownerId = ownerId))
	}

	private fun assertAmount(expected: Long, actual: BigDecimal?) {
		assertEquals(0, BigDecimal.valueOf(expected).compareTo(actual), "expected $expected but was $actual")
	}

	private fun savedTrade(id: Long): Trade {
		return tradeRepository.findByIdIfNullThrow(id)
	}

	private fun heldQuantity(ownerId: Long = 1, brokerageCode: String = "264", stockCode: String = "TST001"): BigDecimal {
		return positionService.getPositionAverage(GetPositionAverageRequestDto(ownerId, brokerageCode, stockCode)).data.heldQuantity
	}

	private fun assertPosition(
		ownerId: Long = 1,
		brokerageCode: String = "264",
		stockCode: String = "TST001",
		quantity: Long,
		totalBuyAmount: Long
	) {
		val position = position(ownerId, brokerageCode, stockCode)
		assertAmount(quantity, position?.get(dashboardPosition.quantity))
		assertAmount(totalBuyAmount, position?.get(dashboardPosition.totalBuyAmount))
	}

	private fun position(ownerId: Long = 1, brokerageCode: String = "264", stockCode: String = "TST001"): Tuple? {
		return queryFactory
			.select(dashboardPosition.quantity, dashboardPosition.totalBuyAmount)
			.from(dashboardPosition)
			.join(dashboardPosition.brokerage, brokerage)
			.join(dashboardPosition.stock, stock)
			.where(
				dashboardPosition.owner.id.eq(ownerId),
				brokerage.code.eq(brokerageCode),
				stock.stockCode.eq(stockCode)
			)
			.fetchOne()
	}

	private fun trade(
		side: TradeType = TradeType.BUY,
		quantity: Long,
		unitPrice: Long,
		executedAt: String,
		ownerId: Long = 1,
		brokerageCode: String = "264",
		stockCode: String = "TST001",
		stockName: String = "통합 테스트 종목"
	): CreateTradeRequestDto {
		return CreateTradeRequestDto(
			brokerageCode = brokerageCode,
			executedAt = dateTime(executedAt),
			isEtf = false,
			stockCode = stockCode,
			market = "KRX",
			ownerId = ownerId,
			quantity = BigDecimal.valueOf(quantity),
			stockName = stockName,
			side = side,
			unitPrice = unitPrice
		)
	}

	private fun update(
		quantity: Long,
		unitPrice: Long,
		executedAt: String,
		ownerId: Long = 1,
		brokerageCode: String = "264",
		stockCode: String = "TST001"
	): UpdateTradeRequestDto {
		return UpdateTradeRequestDto(
			brokerageCode = brokerageCode,
			executedAt = dateTime(executedAt),
			stockCode = stockCode,
			ownerId = ownerId,
			quantity = BigDecimal.valueOf(quantity),
			unitPrice = unitPrice
		)
	}

	private fun preview(quantity: Long): TradePreviewRequestDto {
		return TradePreviewRequestDto(
			brokerageCode = "264",
			stockCode = "TST001",
			executedAt = dateTime("2026-08-03T10:00"),
			ownerId = 1,
			quantity = BigDecimal.valueOf(quantity),
			side = TradeType.SELL,
			unitPrice = BigDecimal.valueOf(200)
		)
	}

	private fun dateTime(value: String): OffsetDateTime {
		return OffsetDateTime.parse("$value:00+09:00")
	}

	companion object {
		@Container
		@ServiceConnection
		@JvmStatic
		val postgres = PostgreSQLContainer("postgres:17-alpine")
	}
}
