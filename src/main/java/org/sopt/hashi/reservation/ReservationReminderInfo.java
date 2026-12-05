package org.sopt.hashi.reservation;

import java.time.Instant;
import java.time.LocalDateTime;

/**
 * 예정된 안내(입금 기한 임박·방문 전날·리뷰 작성)를 보낼 예약의 요약. 안내를 보내는 모듈이 조건에 맞는 예약을
 * 찾을 때 쓴다.
 *
 * @param restaurantName  조회 시점의 식당명. 등록 식당이 삭제돼 이름을 얻지 못하면 표시용 대체값
 * @param reservedAt      방문 일시(식당 현지 시각)
 * @param paymentDeadline 입금 기한. 입금 대기에 들어간 적이 없으면 null
 */
public record ReservationReminderInfo(
        Long reservationId,
        Long userId,
        String restaurantName,
        LocalDateTime reservedAt,
        Instant paymentDeadline
) {
}
