package org.sopt.hashi.reservation.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;
import org.sopt.hashi.reservation.ReservationAlternativesInfo;

/**
 * 실패한 내 예약의 대안 화면 응답. {@code expired}가 true면 만료 안내 화면을 보여 주고 대안 식당은 비운다.
 *
 * @param rejectedTimes 같은 재요청 흐름에서 거절된 방문 일시(정확한 날짜·시간 조합, 분 단위로 비교). 예약하기 화면에서 비활성화한다
 */
public record ReservationAlternativesResponse(
        ReservationDetailResponse reservation,
        Alternatives alternatives,
        @Schema(description = "실패 처리 시각") Instant failedAt,
        @Schema(description = "대안 안내 만료 시각(실패 처리 + 24시간, 미포함). 실패 시각을 알 수 없으면 null")
        Instant expiresAt,
        @Schema(description = "대안 안내가 만료됐는지. true면 만료 안내 화면을 보여 준다(새 작성 시작 불가). "
                + "유효기간 안에 rebook/start로 받은, 아직 쓰지 않은 rebookToken을 가진 작성 화면만 만료 뒤에도 제출할 수 있다")
        boolean expired,
        @Schema(description = "유효기간 안에 재요청 작성을 가장 최근에 시작한 시각(참고용). 시작하지 않았으면 null. "
                + "화면 분기는 expired로 하며 이 값만으로 제출할 수 있는 것은 아니다")
        Instant rebookStartedAt,
        @Schema(description = "같은 식당에 다시 요청할 수 있는지. 등록 식당이 삭제·비활성화되면 false")
        boolean sameRestaurantAvailable,
        List<LocalDateTime> rejectedTimes) {

    /**
     * @param times 더 이상 쓰지 않는 어드민 대안 시간. 이전 버전 앱 호환을 위해 항상 빈 목록으로 내려준다
     */
    public record Alternatives(
            @Deprecated @Schema(deprecated = true, description = "사용 중단. 항상 빈 목록") List<LocalDateTime> times,
            List<ReservationAlternativesInfo.Restaurant> restaurants,
            @Schema(description = "재요청 자리를 차지한 예약 ID. 있으면 expired보다 먼저 보고 그 예약으로 이동한다. "
                    + "고객이 확정·입금 전에 직접 취소했으면 null") Long rebookedReservationId) {

        public static Alternatives from(ReservationAlternativesInfo info) {
            return new Alternatives(List.of(), info.restaurants(), info.rebookedReservationId());
        }
    }
}
