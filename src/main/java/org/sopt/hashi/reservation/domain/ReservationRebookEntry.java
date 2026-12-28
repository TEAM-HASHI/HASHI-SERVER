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
 * 실패한 예약의 대안 유효기간 안에 예약자가 재요청 작성 화면에 진입했다는 서버 기록. 실패 예약 한 건당 하나이고, 그때 작성 중인
 * 화면 하나의 작성 증명({@code token})을 담는다.
 *
 * <p>진입 시각은 서버 시계로 남겨 클라이언트 시각을 믿지 않는다. 작성 화면이 증명을 들고 있다가 제출하면 유효기간이 지난 뒤에도
 * 그 재요청을 끝까지 제출할 수 있다. 증명은 재요청 한 건을 만들면 소진된다({@code consumedReservationId}). 고객이 그 재요청을
 * 취소한 뒤 유효기간 안에 다시 진입하면 새 증명을 발급하므로, 이미 제출하거나 취소한 요청의 증명으로는 새 예약이 생기지 않는다.
 * 유효기간이 지난 뒤에는 증명을 내주지 않는다(새 진입 거절). 실패 예약이 지워지면 함께 지워진다(ON DELETE CASCADE).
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
    @Column(name = "started_at", nullable = false)
    private Instant startedAt;

    /** 작성 증명 — 추측할 수 없는 무작위 값(UUID v4, 122비트). 회원·실패 예약과 함께 검증한다. */
    @Column(name = "token", length = 36, nullable = false)
    private String token;

    /** 이 증명으로(또는 증명 없이 유효기간 안에) 만든 재요청. 있으면 증명은 소진됐다. */
    @Column(name = "consumed_reservation_id")
    private Long consumedReservationId;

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

    /** 아직 재요청을 만들지 않은 지금 작성 화면의 증명인지. */
    public boolean usableBy(String candidate) {
        return consumedReservationId == null && provenBy(candidate);
    }

    public boolean consumed() {
        return consumedReservationId != null;
    }

    /** 이 작성으로 재요청을 만들었다 — 증명을 소진한다. */
    public void consume(Long rebookReservationId) {
        this.consumedReservationId = rebookReservationId;
    }

    /**
     * 소진된 증명의 재요청이 고객 취소로 비워진 뒤 유효기간 안에 다시 진입했다 — 새 작성 시각과 새 증명을 발급한다.
     * 유효기간 확인은 호출 측이 실패 예약을 잠근 상태에서 끝낸다.
     */
    public void restart(Instant now) {
        this.startedAt = now.truncatedTo(ChronoUnit.MICROS);
        this.token = UUID.randomUUID().toString();
        this.consumedReservationId = null;
    }

    /** 유효기간 확인은 호출 측이 실패 예약을 잠근 상태에서 끝낸 뒤 만든다. */
    public static ReservationRebookEntry start(Reservation failed, Instant now) {
        return new ReservationRebookEntry(failed.getId(), failed.getUserId(), now, UUID.randomUUID().toString());
    }
}
