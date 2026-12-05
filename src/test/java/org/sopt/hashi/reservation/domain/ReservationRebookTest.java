package org.sopt.hashi.reservation.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.time.LocalDateTime;
import org.junit.jupiter.api.Test;
import org.sopt.hashi.reservation.ReservationStatus;
import org.sopt.hashi.reservation.ReservationType;
import org.sopt.hashi.reservation.domain.Reservation.RebookDraft;

/** 재요청은 실패 예약의 식당 정보를 다시 검증하지 않고 그대로 옮긴다 — 입력 제한 이전의 긴 주소도 유지한다. */
class ReservationRebookTest {

    private static final LocalDateTime NOW = LocalDateTime.of(2026, 12, 5, 12, 0);

    @Test
    void 어디든_예약의_예전_긴_식당명과_주소를_재요청에_그대로_옮긴다() {
        String legacyName = "가".repeat(100);
        String legacyAddress = "주".repeat(255);
        Reservation failed = Reservation.anywhere(1L, "예약자", legacyName, legacyAddress,
                NOW.plusDays(1), 2, 0, 0, null, 0, Reservation.BASE_FEE);
        failed.changeStatusByAdmin(ReservationStatus.FAILED, Instant.parse("2026-12-05T03:00:00Z"));

        Reservation child = failed.rebook(new RebookDraft("예약자", NOW.plusDays(2), 2, 0, 0, null, 0,
                Reservation.BASE_FEE), NOW);

        assertThat(child.getReservationType()).isEqualTo(ReservationType.ANYWHERE);
        assertThat(child.getRestaurantId()).isNull();
        assertThat(child.getRestaurantName()).isEqualTo(legacyName);
        assertThat(child.getRestaurantAddress()).isEqualTo(legacyAddress).hasSize(255);
    }
}
