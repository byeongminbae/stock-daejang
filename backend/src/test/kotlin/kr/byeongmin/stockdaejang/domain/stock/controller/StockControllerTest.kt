package kr.byeongmin.stockdaejang.domain.stock.controller

import kr.byeongmin.stockdaejang.domain.stock.provider.ExternalStockProvider
import kr.byeongmin.stockdaejang.domain.stock.service.StockService
import kr.byeongmin.stockdaejang.external.naver.dto.MarketPriceSnapshotDto
import kr.byeongmin.stockdaejang.external.naver.dto.StockSearchResultDto
import kr.byeongmin.stockdaejang.global.error.CommonError
import kr.byeongmin.stockdaejang.global.exception.BusinessException
import kr.byeongmin.stockdaejang.global.exception.GlobalExceptionHandler
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import org.springframework.test.web.servlet.setup.MockMvcBuilders
import kotlin.test.assertEquals

class StockControllerTest {
	@Test
	fun `검색어가 두 글자 미만이면 종목을 검색하지 않고 입력값 오류를 반환한다`() {
		// Given
		val provider = FakeExternalStockProvider { emptyList() }

		// When
		val result = mockMvc(provider).perform(get(SEARCH_PATH).param("stockName", "삼"))

		// Then
		result
			.andExpect(status().isBadRequest)
			.andExpect(jsonPath("$.success").value(false))
			.andExpect(jsonPath("$.statusCode").value(CommonError.INVALID_INPUT_VALUE.statusCode))
		assertEquals(0, provider.searchCount)
	}

	@Test
	fun `검색어가 80자를 넘으면 종목을 검색하지 않고 입력값 오류를 반환한다`() {
		// Given
		val provider = FakeExternalStockProvider { emptyList() }

		// When
		val result = mockMvc(provider).perform(get(SEARCH_PATH).param("stockName", "가".repeat(81)))

		// Then
		result
			.andExpect(status().isBadRequest)
			.andExpect(jsonPath("$.success").value(false))
			.andExpect(jsonPath("$.statusCode").value(CommonError.INVALID_INPUT_VALUE.statusCode))
		assertEquals(0, provider.searchCount)
	}

	@Test
	fun `종목을 찾으면 성공 응답에 종목 정보를 담아 반환한다`() {
		// Given
		val provider = FakeExternalStockProvider { listOf(stockSearchResult()) }

		// When
		val result = mockMvc(provider).perform(get(SEARCH_PATH).param("stockName", "삼성"))

		// Then
		result
			.andExpect(status().isOk)
			.andExpect(jsonPath("$.success").value(true))
			.andExpect(jsonPath("$.data[0].code").value("005930"))
			.andExpect(jsonPath("$.data[0].isEtf").value(false))
			.andExpect(jsonPath("$.data[0].market").value("코스피"))
			.andExpect(jsonPath("$.data[0].name").value("삼성전자"))
	}

	@Test
	fun `외부 종목 검색이 실패하면 외부 API 오류 응답을 반환한다`() {
		// Given
		val provider = FakeExternalStockProvider { throw BusinessException(CommonError.EXTERNAL_API_ERROR) }

		// When
		val result = mockMvc(provider).perform(get(SEARCH_PATH).param("stockName", "삼성"))

		// Then
		result
			.andExpect(status().isBadGateway)
			.andExpect(jsonPath("$.success").value(false))
			.andExpect(jsonPath("$.statusCode").value(CommonError.EXTERNAL_API_ERROR.statusCode))
	}

	private fun mockMvc(provider: ExternalStockProvider): MockMvc {
		return MockMvcBuilders
			.standaloneSetup(StockController(StockService(provider)))
			.setControllerAdvice(GlobalExceptionHandler())
			.build()
	}

	private class FakeExternalStockProvider(
		private val onSearch: (String) -> List<StockSearchResultDto>
	) : ExternalStockProvider {
		override val maxBatchSize: Int = 50
		var searchCount = 0

		override fun searchStock(stockName: String): List<StockSearchResultDto> {
			searchCount += 1
			return onSearch(stockName)
		}

		override fun getMarketPrices(stockCodes: List<String>): List<MarketPriceSnapshotDto> {
			error("not used in this test")
		}
	}

	private fun stockSearchResult(): StockSearchResultDto {
		return StockSearchResultDto(
			code = "005930",
			isEtf = false,
			isStock = true,
			isKorean = true,
			hasDomesticStockPage = true,
			market = "코스피",
			name = "삼성전자"
		)
	}

	private companion object {
		const val SEARCH_PATH = "/api/v1/stocks"
	}
}
