package org.sopt.hashi.reservation;

import java.math.BigDecimal;
import java.util.List;

/**
 * 어드민이 확인해 등록한 대안 식당(등록 순서, 최대 3곳)과 이 실패 예약의 재요청 자리를 차지한 예약 ID.
 * 고객이 확정·입금 전에 재요청 예약을 직접 취소해 자리가 풀렸으면 ID는 null이다(취소된 예약 기록은 남는다).
 */
public record ReservationAlternativesInfo(List<Restaurant> restaurants, Long rebookedReservationId) {
    public record Restaurant(Long restaurantId, String name, String area, String foodCategory,
                             BigDecimal rating, List<String> imageUrls) {}
}
