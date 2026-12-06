package kr.byeongmin.stockdaejang.domain.stock.dto

import kr.byeongmin.stockdaejang.global.error.CommonError
import kr.byeongmin.stockdaejang.global.exception.BusinessException
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import kotlin.test.assertEquals

class MarketStockCodesDtoTest {
	@Test
	fun `종목 코드가 500개를 넘으면 입력값 오류를 던진다`() {
		// Given
		val stockCodes = (0..500).map { stockCode -> "%06d".format(stockCode) }

		// When
		val exception = assertThrows<BusinessException> {
			MarketStockCodesDto(stockCodes)
		}

		// Then
		assertEquals(CommonError.INVALID_INPUT_VALUE, exception.errorType)
	}

	@Test
	fun `중복된 종목 코드는 처음 나온 순서대로 한 번씩만 남긴다`() {
		// Given
		val stockCodes = listOf("005930", "000660", "005930")

		// When
		val marketStockCodes = MarketStockCodesDto(stockCodes)

		// Then
		assertEquals(listOf("005930", "000660"), marketStockCodes.normalizedStockCodes)
	}
}
