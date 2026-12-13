package org.sopt.hashi.admin.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;

/** 활성 배너 전체를 노출할 순서대로 나열한다. */
public record ReorderEventBannersRequest(
        @Schema(description = "현재 활성 배너 ID 전체. 배열 순서가 노출 순서입니다.")
        @NotEmpty(message = "배너 순서 목록은 필수입니다")
        @Size(max = 5, message = "활성 배너는 5개 이하여야 합니다")
        List<@NotNull(message = "배너 ID는 비어 있을 수 없습니다") Long> bannerIds) {
}
