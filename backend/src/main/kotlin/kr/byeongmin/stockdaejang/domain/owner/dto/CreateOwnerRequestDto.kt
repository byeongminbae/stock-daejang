package kr.byeongmin.stockdaejang.domain.owner.dto

import io.swagger.v3.oas.annotations.media.Schema
import jakarta.validation.constraints.NotBlank
import kr.byeongmin.stockdaejang.domain.owner.entity.Owner

@Schema(description = "거래를 기록할 새 소유주를 추가하는 요청")
data class CreateOwnerRequestDto(
	@field:Schema(
		description = "소유주명(고유해야함)",
		example = "병민",
	)
	@field:NotBlank
	val name: String
) {
	fun to(): Owner {
		return Owner(
			name = name
		)
	}
}