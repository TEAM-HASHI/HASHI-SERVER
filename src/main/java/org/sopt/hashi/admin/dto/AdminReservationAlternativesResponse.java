package org.sopt.hashi.admin.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import org.sopt.hashi.reservation.ReservationAlternativesInfo;

/**
 * @param times 사용 중단. 이전 어드민 화면 호환을 위해 항상 빈 목록
 * @param rebookedReservationId 재요청 자리를 차지한 예약 ID. 고객이 직접 취소해 자리가 풀렸으면 null
 */
public record AdminReservationAlternativesResponse(
        @Deprecated @Schema(deprecated = true, description = "사용 중단. 항상 빈 목록") List<LocalDateTime> times,
        List<Restaurant> restaurants, Long rebookedReservationId) {

    public static AdminReservationAlternativesResponse from(ReservationAlternativesInfo info) {
        var restaurants = info.restaurants().stream().map(Restaurant::from).toList();
        return new AdminReservationAlternativesResponse(List.of(), restaurants, info.rebookedReservationId());
    }

    public record Restaurant(Long restaurantId, String name, String area, String foodCategory,
                             BigDecimal rating, List<String> imageUrls) {
        private static Restaurant from(ReservationAlternativesInfo.Restaurant restaurant) {
            return new Restaurant(restaurant.restaurantId(), restaurant.name(), restaurant.area(),
                    restaurant.foodCategory(), restaurant.rating(), restaurant.imageUrls());
        }
    }
}
