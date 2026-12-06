package kr.byeongmin.stockdaejang.global.util

import kr.byeongmin.stockdaejang.global.error.CommonError
import kr.byeongmin.stockdaejang.global.exception.BusinessException
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertSame

class GlobalExtensionsTest {
    @Test
    fun `값이 널이 아니면 원본 객체를 반환한다`() {
        // Given
        val expectedList = mutableListOf("값")

        // When
        val actualList = expectedList.ifNullThrow()

        // Then
        assertSame(expectedList, actualList)
    }

    @Test
    fun `값이 널이면 널 캐스팅 오류를 던진다`() {
        // Given
        val nullableText: String? = null

        // When
        val exception = assertFailsWith<BusinessException> {
            nullableText.ifNullThrow()
        }

        // Then
        assertEquals(CommonError.NULL_CASTING_ERROR, exception.errorType)
    }
}
