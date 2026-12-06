package org.sopt.hashi.reservation.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/**
 * 실패한 예약의 대안 유효기간 안에 예약자가 재요청 작성 화면에 진입했다는 서버 기록. 실패 예약 한 건당 하나다.
 *
 * <p>진입 시각은 서버 시계로 남겨 클라이언트 시각을 믿지 않는다. 진입 때 발급한 작성 증명({@code token})을 그 작성 화면이
 * 들고 있다가 제출하면, 유효기간이 지난 뒤에도 그 재요청을 끝까지 제출할 수 있다. 유효기간이 지난 뒤에는 증명을 다시
 * 내주지 않으므로(새 진입 거절) 만료 뒤 새로 들어온 화면은 제출할 수 없다. 재요청은 실패 예약당 한 건
 * (original_reservation_id 유일)이라 증명이 다른 재요청에 다시 쓰이지 않고, 실패 예약이 지워지면 함께 지워진다(ON DELETE CASCADE).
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

    /** 작성 증명 — 추측할 수 없는 무작위 값(UUID v4, 122비트). 회원·실패 예약과 함께 검증한다. */
    @Column(name = "token", length = 36, nullable = false, updatable = false)
    private String token;

    private ReservationRebookEntry(Long reservationId, Long userId, Instant startedAt, String token) {
        this.reservationId = reservationId;
        this.userId = userId;
        this.startedAt = startedAt.truncatedTo(ChronoUnit.MICROS);
        this.token = token;
    }

    /** 제출된 작성 증명이 이 기록의 것인지 — 비교 시간이 값에 따라 달라지지 않게 비교한다. */
    public boolean provenBy(String candidate) {
        return candidate != null && MessageDigest.isEqual(
                token.getBytes(StandardCharsets.UTF_8), candidate.getBytes(StandardCharsets.UTF_8));
    }

    /** 유효기간 확인은 호출 측이 실패 예약을 잠근 상태에서 끝낸 뒤 만든다. */
    public static ReservationRebookEntry start(Reservation failed, Instant now) {
        return new ReservationRebookEntry(failed.getId(), failed.getUserId(), now, UUID.randomUUID().toString());
    }
}
