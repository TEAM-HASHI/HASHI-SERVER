package org.sopt.hashi.reservation.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/**
 * 실패한 예약의 대안 유효기간 안에 예약자가 재요청 작성 화면에 진입했다는 서버 기록. 실패 예약 한 건당 하나다.
 *
 * <p>진입 시각은 서버 시계로 남겨 클라이언트 시각을 믿지 않는다. 이 기록이 있으면 유효기간이 지난 뒤에도 그 실패 예약의
 * 재요청을 끝까지 제출할 수 있다. 재요청은 실패 예약당 한 건(original_reservation_id 유일)이라 기록을 다시 쓸 일이 없고,
 * 실패 예약이 지워지면 함께 지워진다(ON DELETE CASCADE).
 */
@Getter
@Entity
@Table(name = "reservation_rebook_entry")
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class ReservationRebookEntry {

    @Id
    @Column(name = "reservation_id")
    private Long reservationId;

    @Column(name = "user_id", nullable = false, updatable = false)
    private Long userId;

    @Convert(converter = PaymentInstantConverter.class)
    @JdbcTypeCode(SqlTypes.LOCAL_DATE_TIME)
    @Column(name = "started_at", nullable = false, updatable = false)
    private Instant startedAt;

    private ReservationRebookEntry(Long reservationId, Long userId, Instant startedAt) {
        this.reservationId = reservationId;
        this.userId = userId;
        this.startedAt = startedAt.truncatedTo(ChronoUnit.MICROS);
    }

    /** 유효기간 확인은 호출 측이 실패 예약을 잠근 상태에서 끝낸 뒤 만든다. */
    public static ReservationRebookEntry start(Reservation failed, Instant now) {
        return new ReservationRebookEntry(failed.getId(), failed.getUserId(), now);
    }
}
