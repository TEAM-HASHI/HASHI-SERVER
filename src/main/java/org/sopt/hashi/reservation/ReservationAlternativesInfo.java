package org.sopt.hashi.reservation;

import java.math.BigDecimal;
import java.util.List;

/** 어드민이 확인해 등록한 대안 식당(등록 순서, 최대 3곳)과 이 실패 예약에서 이미 접수한 재요청 ID. */
public record ReservationAlternativesInfo(List<Restaurant> restaurants, Long rebookedReservationId) {
    public record Restaurant(Long restaurantId, String name, String area, String foodCategory,
                             BigDecimal rating, List<String> imageUrls) {}
}
