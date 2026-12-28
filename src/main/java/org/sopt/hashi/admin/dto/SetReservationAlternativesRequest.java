package org.sopt.hashi.admin.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 빈 목록도 허용한다. 식당 ID는 어드민에 입력한 순서로 표시한다.
 *
 * @param times 사용 중단. 이전 어드민 화면이 보내도 요청은 받되 저장하지 않는다. 사용자가 시간을 직접 다시 고른다
 */
public record SetReservationAlternativesRequest(
        @Deprecated @Schema(deprecated = true, description = "사용 중단. 보내도 무시한다") List<LocalDateTime> times,
        @NotNull @Size(max = 3) List<@NotNull @Positive Long> restaurantIds) {}
