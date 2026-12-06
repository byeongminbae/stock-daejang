package kr.byeongmin.stockdaejang.domain.history

import kr.byeongmin.stockdaejang.domain.history.dto.GetHistoryRequestDto
import kr.byeongmin.stockdaejang.domain.trade.types.TradeType
import org.junit.jupiter.api.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class GetHistoryRequestDtoTest {
	@Test
	fun `아무 필터도 없으면 필터 미적용 상태가 된다`() {
		// Given
		val historyFilters = request()

		// When
		val hasFilters = historyFilters.hasFilters()

		// Then
		assertFalse(hasFilters)
	}

	@Test
	fun `필터 중 하나라도 채워지면 필터 적용 상태가 된다`() {
		// Given
		val historyFilters = request(brokerageCode = "264")

		// When
		val hasFilters = historyFilters.hasFilters()

		// Then
		assertTrue(hasFilters)
	}

	private fun request(brokerageCode: String? = null): GetHistoryRequestDto {
		return GetHistoryRequestDto(
			side = TradeType.BUY,
			stockNameOrCode = null,
			from = null,
			to = null,
			ownerId = null,
			brokerageCode = brokerageCode,
			page = 1,
			pageSize = 25
		)
	}
}
