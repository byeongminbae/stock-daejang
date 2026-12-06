package kr.byeongmin.stockdaejang.global.exception

import jakarta.validation.ConstraintViolationException
import jakarta.validation.Validation
import jakarta.validation.constraints.Positive
import kr.byeongmin.stockdaejang.global.error.CommonError
import org.hamcrest.Matchers.notNullValue
import org.junit.jupiter.api.Test
import org.springframework.http.MediaType
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import org.springframework.test.web.servlet.setup.MockMvcBuilders
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController

class GlobalExceptionHandlerTest {
    private val mockMvc: MockMvc = MockMvcBuilders
        .standaloneSetup(TestController())
        .setControllerAdvice(GlobalExceptionHandler())
        .build()

    @Test
    fun `JSON 형식이 잘못되었을 때 입력값 오류를 반환한다`() {
        // Given
        val malformedJson = "{"

        // When
        val result = mockMvc.perform(
            post("/test/body")
                .contentType(MediaType.APPLICATION_JSON)
                .content(malformedJson)
        )

        // Then
        result
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.success").value(false))
            .andExpect(jsonPath("$.statusCode").value(CommonError.INVALID_INPUT_VALUE.statusCode))
            .andExpect(jsonPath("$.message").value(CommonError.INVALID_INPUT_VALUE.message))
            .andExpect(jsonPath("$.fieldErrors.request").value(CommonError.INVALID_INPUT_VALUE.message))
            .andExpect(jsonPath("$.timestamp", notNullValue()))
    }

    @Test
    fun `요청 본문이 없을 때 입력값 오류를 반환한다`() {
        // Given
        val request = post("/test/body").contentType(MediaType.APPLICATION_JSON)

        // When
        val result = mockMvc.perform(request)

        // Then
        result
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.statusCode").value(CommonError.INVALID_INPUT_VALUE.statusCode))
            .andExpect(jsonPath("$.fieldErrors.request").exists())
    }

    @Test
    fun `쿼리 파라미터 타입이 다를 때 해당 필드 오류를 반환한다`() {
        // Given
        val request = get("/test/number").param("value", "not-a-number")

        // When
        val result = mockMvc.perform(request)

        // Then
        result
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.statusCode").value(CommonError.INVALID_INPUT_VALUE.statusCode))
            .andExpect(jsonPath("$.fieldErrors.value").exists())
    }

    @Test
    fun `필수 쿼리 파라미터가 없을 때 해당 필드 오류를 반환한다`() {
        // Given
        val request = get("/test/number")

        // When
        val result = mockMvc.perform(request)

        // Then
        result
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.statusCode").value(CommonError.INVALID_INPUT_VALUE.statusCode))
            .andExpect(jsonPath("$.fieldErrors.value").exists())
    }

    @Test
    fun `제약 조건을 위반했을 때 해당 필드 오류를 반환한다`() {
        // Given
        val request = get("/test/constraint")

        // When
        val result = mockMvc.perform(request)

        // Then
        result
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.statusCode").value(CommonError.INVALID_INPUT_VALUE.statusCode))
            .andExpect(jsonPath("$.fieldErrors.quantity").value(POSITIVE_MESSAGE))
    }

    @RestController
    private class TestController {
        @PostMapping("/test/body")
        fun body(@RequestBody request: TestRequest): TestRequest {
            return request
        }

        @GetMapping("/test/number")
        fun number(@RequestParam value: Long): Long {
            return value
        }

        @GetMapping("/test/constraint")
        fun constraint(): Nothing {
            val validator = Validation.buildDefaultValidatorFactory().validator
            throw ConstraintViolationException(validator.validate(InvalidQuantity(0)))
        }
    }

    private data class TestRequest(val name: String)

    private data class InvalidQuantity(
        @field:Positive(message = POSITIVE_MESSAGE)
        val quantity: Int
    )

    private companion object {
        const val POSITIVE_MESSAGE = "양수여야 합니다."
    }
}
