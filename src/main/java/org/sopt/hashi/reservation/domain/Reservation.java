package org.sopt.hashi.reservation.domain;

import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.OrderColumn;
import jakarta.persistence.Convert;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import org.sopt.hashi.BaseTimeEntity;
import org.sopt.hashi.reservation.PaymentStatus;
import org.sopt.hashi.reservation.ReservationStatus;
import org.sopt.hashi.reservation.ReservationType;
import org.sopt.hashi.reservation.code.ReservationErrorCode;
import org.sopt.hashi.shared.error.BusinessException;

/**
 * 예약 애그리거트 루트. 예약자(userId)·대상 식당(restaurantId)은 타 모듈 소유이므로 FK·연관관계 없이
 * Long ID 값으로만 보관한다(§5).
 *
 * <p>유형(STANDARD/ANYWHERE)에 따라 식당 참조 방식이 다르다. STANDARD는 {@code restaurantId}로 참조하고
 * 식당명은 RestaurantPort로 조회한다. ANYWHERE는 미등록 식당이라 {@code restaurantName}·{@code restaurantAddress}를
 * 직접 보관하고 {@code restaurantId}는 null이다.
 *
 * <p>결제: 최종 수수료(amount)는 클라이언트가 계산해 보내되, 도메인 규칙({@code 기본 수수료(4,000) − usedPoint})과
 * 일치하는지 생성 시 검증한다. 결제 상태는 PENDING으로 시작하며, 포인트 차감/복원 자체는 point 모듈 소관(서비스가 PointPort로 호출).
 */
@Getter
@Entity
@Table(name = "reservation")
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Reservation extends BaseTimeEntity {

    /** 예약 기본 결제 수수료(원) — 도메인 규칙(2026-07 확정). 사용 포인트 상한이기도 하다. */
    public static final long BASE_FEE = 4_000L;
    /** 어디든 예약의 식당명·주소 입력 상한(ANYWHERE_RESERVATION). 주소 컬럼은 더 길어 과거 200자 초과 값을 보존한다. */
    public static final int ANYWHERE_TEXT_MAX_LENGTH = 200;

    /** 예약 접수 후 확정 예정까지의 고정 리드타임(일) — 도메인 규칙. */
    private static final long CONFIRM_LEAD_DAYS = 2;

    /** 실패 처리 후 대안 안내와 재요청 시작이 가능한 기간 — 도메인 규칙(RESERVATION_ALTERNATIVES). */
    public static final Duration ALTERNATIVES_VALIDITY = Duration.ofHours(24);

    /** 어드민이 제시할 수 있는 대안 식당 수 상한. */
    public static final int MAX_ALTERNATIVE_RESTAURANTS = 3;

    /** 결제 안내 시각부터 입금 기한까지의 기간 — 후불 결제 정책. */
    public static final Duration PAYMENT_WINDOW = Duration.ofHours(24);

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "user_id", nullable = false)
    private Long userId;

    /** 예약 당사자 이름(식당이 호명할 이름). 로그인 계정 닉네임과 별개로 예약마다 받는다. */
    @Column(name = "reserver_name", length = 50, nullable = false)
    private String reserverName;

    @Enumerated(EnumType.STRING)
    @Column(name = "reservation_type", length = 20, nullable = false)
    private ReservationType reservationType;

    /** 등록 식당(STANDARD) 참조. ANYWHERE면 null. */
    @Column(name = "restaurant_id")
    private Long restaurantId;

    /** 미등록 식당(ANYWHERE)의 식당명. STANDARD면 null(식당명은 RestaurantPort로 enrich). */
    @Column(name = "restaurant_name", length = 200)
    private String restaurantName;

    /** 미등록 식당(ANYWHERE)의 주소. STANDARD면 null. 새 입력은 200자로 제한하고, 컬럼은 과거 200자 초과 값을 보존한다. */
    @Column(name = "restaurant_address", length = 255)
    private String restaurantAddress;

    /** 예약 일시(방문 예정). DB에는 DATETIME으로 저장하고 응답은 ISO-8601로 내린다(coding-style §4-2). */
    @Column(name = "reserved_at", nullable = false)
    private LocalDateTime reservedAt;

    @Column(name = "adult_count", nullable = false)
    private int adultCount;

    @Column(name = "teen_count", nullable = false)
    private int teenCount;

    @Column(name = "child_count", nullable = false)
    private int childCount;

    @Enumerated(EnumType.STRING)
    @Column(name = "reservation_status", length = 20, nullable = false)
    private ReservationStatus reservationStatus;

    @Column(name = "request_note", length = 1000)
    private String requestNote;

    @Enumerated(EnumType.STRING)
    @Column(name = "payment_status", length = 20, nullable = false)
    private PaymentStatus paymentStatus;

    @Convert(converter = PaymentInstantConverter.class)
    @JdbcTypeCode(SqlTypes.LOCAL_DATE_TIME)
    @Column(name = "payment_wait_started_at")
    private Instant paymentWaitStartedAt;

    @Convert(converter = PaymentInstantConverter.class)
    @JdbcTypeCode(SqlTypes.LOCAL_DATE_TIME)
    @Column(name = "payment_deadline")
    private Instant paymentDeadline;

    /** 결제 금액 — 기본 수수료(4,000) − 사용 포인트. 생성 시점에 확정된다. */
    @Column(name = "amount", precision = 15, scale = 2, nullable = false)
    private BigDecimal amount;

    @Column(name = "used_point", nullable = false)
    private long usedPoint;

    @Column(name = "original_reservation_id", updatable = false)
    private Long originalReservationId;

    /**
     * 재요청으로 만든 예약을 고객이 직접 취소해 원 실패 예약의 재요청 자리를 비운 시각(UTC). 확정·입금 전에 고객이 취소한
     * 재요청만 기록한다(관리자 취소·확정 뒤 취소는 비우지 않는다). 비어 있지 않은 재요청은 원 실패 예약당 하나다
     * (uk_reservation_active_original).
     */
    @Convert(converter = PaymentInstantConverter.class)
    @JdbcTypeCode(SqlTypes.LOCAL_DATE_TIME)
    @Column(name = "rebook_released_at")
    private Instant rebookReleasedAt;

    /** 실패 처리 시각(UTC 기록). 대안 안내와 재요청의 유효기간은 이 시각부터 {@link #ALTERNATIVES_VALIDITY}다. */
    @Convert(converter = PaymentInstantConverter.class)
    @JdbcTypeCode(SqlTypes.LOCAL_DATE_TIME)
    @Column(name = "failed_at")
    private Instant failedAt;

    /**
     * 실패한 예약에서 대안으로 제시한 식당에 새로 낸 예약이면 그 실패한 예약. 대안 시간 재예약이 쓰는
     * {@code originalReservationId}와 달리 예약자가 일반 예약 화면으로 만든 예약을 서버가 연결한 것이다.
     */
    @Column(name = "alternative_source_reservation_id", updatable = false)
    private Long alternativeSourceReservationId;

    /** 운영이 예약자에게 실제로 송금한 환불 금액(원). 어드민이 환불 완료 처리하기 전에는 null. */
    @Column(name = "refunded_amount", precision = 15, scale = 2)
    private BigDecimal refundedAmount;

    /** 어드민이 환불 완료 처리한 시각(UTC 기록). 송금 시각이 아니라 처리 시각이다. */
    @Convert(converter = PaymentInstantConverter.class)
    @JdbcTypeCode(SqlTypes.LOCAL_DATE_TIME)
    @Column(name = "refunded_at")
    private Instant refundedAt;

    @ElementCollection
    @CollectionTable(name = "reservation_alternative_restaurant", joinColumns = @JoinColumn(name = "reservation_id"))
    @OrderColumn(name = "display_order")
    @Column(name = "restaurant_id", nullable = false)
    private List<Long> alternativeRestaurantIds = new ArrayList<>();

    /** 실패한 예약의 대안 식당을 등록 순서대로 0~3곳으로 교체한다. 원래 식당과 중복 식당은 제시하지 않는다. */
    public void replaceAlternatives(List<Long> restaurantIds) {
        requireTransition(reservationStatus == ReservationStatus.FAILED);
        if (restaurantIds.size() > MAX_ALTERNATIVE_RESTAURANTS
                || new HashSet<>(restaurantIds).size() != restaurantIds.size()
                || (restaurantId != null && restaurantIds.contains(restaurantId))) {
            throw new BusinessException(ReservationErrorCode.INVALID_ALTERNATIVES);
        }
        alternativeRestaurantIds.clear();
        alternativeRestaurantIds.addAll(restaurantIds);
    }

    /** 대안 안내·재요청 시작이 가능한 마지막 시각(미포함). 실패 시각이 없으면 null. */
    public Instant alternativesExpiresAt() {
        return failedAt == null ? null : failedAt.plus(ALTERNATIVES_VALIDITY);
    }

    /** 실패 예약의 대안 안내가 아직 유효한지 — 실패 처리 후 24시간 미만. 실패 시각을 모르면 만료로 본다. */
    public boolean alternativesOpenAt(Instant now) {
        return reservationStatus == ReservationStatus.FAILED && failedAt != null
                && now.isBefore(alternativesExpiresAt());
    }

    /**
     * 실패한 예약과 같은 식당에 새 예약 요청을 만든다. 식당·유형은 그대로 두고 예약자명·인원·일시·요청사항·사용 포인트는
     * 사용자가 다시 입력한 값을 쓴다. 유효기간·거절 시간 검증은 재요청 흐름 전체를 아는 서비스가 먼저 수행한다.
     */
    public Reservation rebook(RebookDraft draft, LocalDateTime now) {
        requireTransition(reservationStatus == ReservationStatus.FAILED);
        if (!draft.reservedAt().isAfter(now)) {
            throw new BusinessException(ReservationErrorCode.INVALID_ALTERNATIVES);
        }
        Reservation child = new Reservation(reservationType, userId, draft.reserverName(), restaurantId,
                restaurantName, restaurantAddress, draft.reservedAt(), draft.adultCount(), draft.teenCount(),
                draft.childCount(), draft.requestNote(), draft.usedPoint(), draft.amount());
        child.originalReservationId = id;
        return child;
    }

    /** 재요청으로 이미 만든 예약이 이번 요청과 같은 내용인지 — 중복 클릭·재전송 판별용. */
    public boolean sameRequestAs(RebookDraft draft) {
        return reservedAt.equals(draft.reservedAt()) && reserverName.equals(draft.reserverName())
                && adultCount == draft.adultCount() && teenCount == draft.teenCount()
                && childCount == draft.childCount() && Objects.equals(requestNote, draft.requestNote())
                && usedPoint == draft.usedPoint();
    }

    /** 재요청 입력값. amount는 기본 수수료 − 사용 포인트와 일치해야 한다(생성자가 검증). */
    public record RebookDraft(String reserverName, LocalDateTime reservedAt, int adultCount, int teenCount,
                              int childCount, String requestNote, long usedPoint, long amount) {}

    /** 저장 전의 새 예약을, 이 식당을 대안으로 제시한 실패 예약에 연결한다. */
    public void linkAlternativeSource(Long failedReservationId) {
        this.alternativeSourceReservationId = failedReservationId;
    }

    /** 이 예약에 어드민이 제시한 대안 식당이 있는지. */
    public boolean hasAlternatives() {
        return !alternativeRestaurantIds.isEmpty();
    }

    /** 대안으로 제시받은 식당에 낸 예약인지. */
    public boolean bookedFromAlternative() {
        return alternativeSourceReservationId != null;
    }

    private Reservation(ReservationType reservationType, Long userId, String reserverName,
                        Long restaurantId, String restaurantName, String restaurantAddress,
                        LocalDateTime reservedAt, int adultCount, int teenCount, int childCount,
                        String requestNote, long usedPoint, long amount) {
        validateUsedPoint(usedPoint);
        validateAmount(amount, usedPoint);
        this.reservationType = reservationType;
        this.userId = userId;
        this.reserverName = reserverName;
        this.restaurantId = restaurantId;
        this.restaurantName = restaurantName;
        this.restaurantAddress = restaurantAddress;
        this.reservedAt = reservedAt;
        this.adultCount = adultCount;
        this.teenCount = teenCount;
        this.childCount = childCount;
        this.requestNote = requestNote;
        this.reservationStatus = ReservationStatus.REQUESTED;
        this.usedPoint = usedPoint;
        this.amount = BigDecimal.valueOf(amount);
        this.paymentStatus = PaymentStatus.PENDING;
    }

    /** 등록 식당 예약을 생성한다(초기 상태 REQUESTED). 식당 존재 검증은 호출 측 서비스가 포트로 수행한다. */
    public static Reservation standard(Long userId, String reserverName, Long restaurantId,
                                       LocalDateTime reservedAt,
                                       int adultCount, int teenCount, int childCount, String requestNote,
                                       long usedPoint, long amount) {
        return new Reservation(ReservationType.STANDARD, userId, reserverName,
                restaurantId, null, null,
                reservedAt, adultCount, teenCount, childCount, requestNote, usedPoint, amount);
    }

    /** 미등록 식당(어디든) 예약을 생성한다. 식당명·주소를 직접 받아 보관한다. */
    public static Reservation anywhere(Long userId, String reserverName,
                                       String restaurantName, String restaurantAddress,
                                       LocalDateTime reservedAt,
                                       int adultCount, int teenCount, int childCount, String requestNote,
                                       long usedPoint, long amount) {
        return new Reservation(ReservationType.ANYWHERE, userId, reserverName,
                null, restaurantName, restaurantAddress,
                reservedAt, adultCount, teenCount, childCount, requestNote, usedPoint, amount);
    }

    /** 사용 포인트는 0 이상, 결제 수수료 이하(결제 금액 음수 불가) — 요청 검증의 도메인 측 방어선. */
    private static void validateUsedPoint(long usedPoint) {
        if (usedPoint < 0 || usedPoint > BASE_FEE) {
            throw new BusinessException(ReservationErrorCode.USED_POINT_EXCEEDS_FEE);
        }
    }

    /** 클라가 계산해 보낸 최종 수수료는 도메인 규칙(기본 수수료 − 사용 포인트)과 일치해야 한다(돈 값 위변조·계산 실수 방어). */
    private static void validateAmount(long amount, long usedPoint) {
        if (amount != BASE_FEE - usedPoint) {
            throw new BusinessException(ReservationErrorCode.AMOUNT_MISMATCH);
        }
    }

    /** 주어진 사용자가 이 예약의 소유자인지 확인한다(본인 리소스 접근 검증용). */
    public boolean ownedBy(Long userId) {
        return this.userId.equals(userId);
    }

    /** 예약 확정 예정 일시 — 접수(생성) 시각 + {@value #CONFIRM_LEAD_DAYS}일 고정. 미영속 상태면 null. */
    public LocalDateTime confirmExpectedAt() {
        LocalDateTime receivedAt = getCreatedAt();
        return (receivedAt == null) ? null : receivedAt.plusDays(CONFIRM_LEAD_DAYS);
    }

    /**
     * 확정 예정일까지 남은 일수(D-day) — 진행중(REQUESTED·CONTACTING) 예약만, 그 외 null.
     * 예정일이 지났는데 아직 진행중이면 0에서 멈추지 않고 음수로 계속 감소한다(도메인 확정 규칙).
     */
    public Long confirmDDay() {
        if (!reservationStatus.isInProgress()) {
            return null;
        }
        LocalDateTime expectedAt = confirmExpectedAt();
        if (expectedAt == null) {
            return null;
        }
        return ChronoUnit.DAYS.between(LocalDate.now(), expectedAt.toLocalDate());
    }

    /**
     * 고객이 직접 취소한다. 재요청으로 만든 예약을 확정·입금 전(신청·연락·입금 대기)에 취소하면 원 실패 예약의 재요청 자리를
     * 비워, 원 실패 예약의 유효기간 안에서 다시 재요청할 수 있게 한다. 취소한 예약과 그 시간은 그대로 남고 거절 시간으로 보지 않는다.
     */
    public void cancelByCustomer(Instant now) {
        boolean releasesRebook = originalReservationId != null && refundableOnCancel();
        cancel();
        if (releasesRebook) {
            rebookReleasedAt = now.truncatedTo(ChronoUnit.MICROS);
        }
    }

    /**
     * 예약을 취소한다 — 진행중·확정 상태에서만 가능. 방문 완료된 예약은 취소할 수 없고,
     * 이미 취소된 예약의 재취소는 거부한다(사용 포인트 복원은 서비스가 PointPort로 수행).
     */
    public void cancel() {
        if (reservationStatus == ReservationStatus.CANCELED) {
            throw new BusinessException(ReservationErrorCode.ALREADY_CANCELED);
        }
        if (reservationStatus == ReservationStatus.VISITED || reservationStatus == ReservationStatus.FAILED) {
            throw new BusinessException(ReservationErrorCode.CANNOT_CANCEL);
        }
        this.reservationStatus = ReservationStatus.CANCELED;
        this.paymentStatus = PaymentStatus.CANCELED;
    }

    /**
     * 어드민 상태 변경. 같은 상태 요청은 재실행하지 않는다.
     *
     * <p>입금 대기로 바꾸면 전환 시각부터 24시간을 임시 입금 기한으로 둔다. 입금 안내 앱 알림이 저장되면
     * {@link #recordPaymentNotice(Instant)}가 그 시각부터 24시간으로 한 번 확정한다(후불 결제 정책). 알림 모듈이 아직
     * 확정 호출을 하지 않는 배포에서도 기존처럼 기한이 보이도록 임시 기한을 남기는 하위 호환 단계다.
     *
     * <p>취소(CANCELED)는 종료 상태라 다른 상태로 되돌리지 않는다. 고객이 직접 취소한 재요청 예약은
     * {@code rebook_released_at}으로 재요청 자리를 내주므로, 되살리면 같은 원래 예약에 진행 중 재요청이 둘 생길 수 있다.
     */
    public void changeStatusByAdmin(ReservationStatus targetStatus, Instant now) {
        if (reservationStatus == targetStatus) {
            return;
        }
        requireTransition(reservationStatus != ReservationStatus.FAILED);
        boolean correctingPaidReservation = paymentStatus == PaymentStatus.PAID
                && reservationStatus != ReservationStatus.CANCELED;
        switch (targetStatus) {
            case AWAITING_PAYMENT -> {
                requireTransition(reservationStatus.isInProgress() && paymentStatus == PaymentStatus.PENDING
                        && amount.signum() > 0);
                paymentWaitStartedAt = now.truncatedTo(ChronoUnit.MICROS);
                paymentDeadline = paymentWaitStartedAt.plus(PAYMENT_WINDOW);
            }
            case CONFIRMED -> {
                boolean pendingConfirmation = paymentStatus == PaymentStatus.PENDING
                        && (reservationStatus == ReservationStatus.AWAITING_PAYMENT
                            || (reservationStatus.isInProgress() && amount.signum() == 0));
                requireTransition(pendingConfirmation || correctingPaidReservation);
                paymentStatus = PaymentStatus.PAID;
            }
            case REQUESTED, CONTACTING -> requireTransition(
                    (reservationStatus.isInProgress() && paymentStatus == PaymentStatus.PENDING)
                            || correctingPaidReservation);
            case VISITED -> requireTransition(reservationStatus == ReservationStatus.CONFIRMED
                    && paymentStatus == PaymentStatus.PAID);
            case FAILED -> {
                requireTransition(reservationStatus.isInProgress() && paymentStatus == PaymentStatus.PENDING);
                paymentStatus = PaymentStatus.CANCELED;
                failedAt = now.truncatedTo(ChronoUnit.MICROS);
            }
            case CANCELED -> paymentStatus = PaymentStatus.CANCELED;
        }
        reservationStatus = targetStatus;
    }

    /**
     * 입금 안내 앱 알림이 알림함에 처음 저장된 시각(결제 안내 시각)을 받아 입금 기한을 확정한다.
     *
     * <p>입금 대기 전환 때 둔 임시 기한(전환 시각 + 24시간)을 안내 시각 + 24시간으로 한 번만 바꾼다. 확정한 뒤에는
     * 같은 입금 안내가 재제출·재발송돼 다시 불러도 처음 확정한 기한을 돌려주고 늘리지 않는다. 기한 임박 안내 등 다른
     * 경로는 이 메서드를 부르지 않는다.
     *
     * <p>안내 시각은 전환 시각보다 늦게 맞춘다 — 안내는 전환 뒤에만 나갈 수 있고, 확정 기한이 임시 기한과 겹치지 않아야
     * 확정 여부를 구분할 수 있다. 안내가 얼마나 늦게 성공했든, 임시 기한이 이미 지난 뒤라도 최초 성공 시각부터 24시간으로
     * 확정한다 — 정책상 기한은 최초 안내 성공 시각에서만 시작하고, 기한이 늦춰지는 쪽은 고객에게 불리하지 않다.
     * 입금 대기 중인 유상 예약이 아니면(확정·취소·실패·0원) 아무것도 바꾸지 않고 empty다.
     *
     * @param noticedAt 입금 안내 알림을 알림함에 저장한 시각(푸시 발송 시각이 아니다)
     * @return 이 예약의 입금 기한. 입금 대기 중이 아니면 empty
     */
    public Optional<Instant> recordPaymentNotice(Instant noticedAt) {
        if (noticedAt == null) {
            throw new IllegalArgumentException("noticedAt must not be null");
        }
        if (reservationStatus != ReservationStatus.AWAITING_PAYMENT || paymentStatus != PaymentStatus.PENDING) {
            return Optional.empty();
        }
        if (paymentWaitStartedAt == null || paymentDeadline == null || paymentNoticeRecorded()) {
            // 전환 경로를 거치지 않은 비정상 행은 손대지 않는다(호출자 트랜잭션을 깨지 않도록 예외 없이)
            return Optional.ofNullable(paymentDeadline);
        }
        Instant noticed = noticedAt.truncatedTo(ChronoUnit.MICROS);
        Instant earliest = paymentWaitStartedAt.plus(1, ChronoUnit.MICROS);
        paymentDeadline = (noticed.isBefore(earliest) ? earliest : noticed).plus(PAYMENT_WINDOW);
        return Optional.of(paymentDeadline);
    }

    /** 입금 안내 성공으로 기한을 확정했는지 — 기한이 아직 전환 시각 기준 임시 기한이면 false. */
    public boolean paymentNoticeRecorded() {
        return paymentDeadline != null && paymentWaitStartedAt != null
                && !paymentDeadline.equals(paymentWaitStartedAt.plus(PAYMENT_WINDOW));
    }

    /**
     * 운영이 송금을 마친 환불을 기록한다. 환불 금액은 어드민이 입력한 실제 송금액이고, 처리 시각은 이 메서드를 부른 시각이다.
     *
     * <p>입금 안내가 나간 뒤 취소된 예약에만 한 번 기록한다 — 입금을 받았을 수 있는 예약이 끝나는 경로가 취소뿐이고(실패는 입금 요청 전에만
     * 가능하다), 기록과 함께 예약자에게 환불 금액 알림이 나가 되돌릴 수 없기 때문이다. 금액은 1원 이상, 이 예약이 입금할
     * 수수료({@code amount}) 이하여야 한다. 입금 안내가 나간 적 없는 예약({@code paymentWaitStartedAt}이 없음)은
     * 받은 돈이 없으므로 거부한다. 입금 안내 뒤 실제로 입금했는지는 취소하면 남지 않아 서버가 확인하지 못한다.
     */
    public void completeRefund(long refundedAmount, Instant now) {
        if (refundedAt != null) {
            throw new BusinessException(ReservationErrorCode.ALREADY_REFUNDED);
        }
        if (reservationStatus != ReservationStatus.CANCELED) {
            throw new BusinessException(ReservationErrorCode.REFUND_NOT_ALLOWED);
        }
        BigDecimal refunded = BigDecimal.valueOf(refundedAmount);
        if (refundedAmount <= 0 || refunded.compareTo(amount) > 0) {
            throw new BusinessException(ReservationErrorCode.INVALID_REFUND_AMOUNT);
        }
        // 입금 안내가 나간 적 없는 예약은 받은 돈이 없다 — 예약을 잘못 골라 환불 알림이 나가는 것을 막는다
        if (paymentWaitStartedAt == null) {
            throw new BusinessException(ReservationErrorCode.REFUND_NOT_ALLOWED);
        }
        this.refundedAmount = refunded;
        this.refundedAt = now.truncatedTo(ChronoUnit.MICROS);
    }

    private void requireTransition(boolean allowed) {
        if (!allowed) {
            throw new BusinessException(ReservationErrorCode.INVALID_PAYMENT_TRANSITION);
        }
    }

    /** 이 예약이 포인트를 사용했는지 — 취소 시 복원 필요 여부 판단용. */
    public boolean usedPointExists() {
        return usedPoint > 0;
    }

    /**
     * 취소 시 사용 포인트 환불 가능 여부 — 신청·연락·입금 대기 단계에서 취소하면 환불하고,
     * 식당이 방문을 확정(CONFIRMED)한 뒤의 취소는 환불하지 않는다(도메인 확정 규칙).
     * 상태 전이 전에 판정해야 하므로 {@link #cancel()} 호출 전에 확인한다.
     */
    public boolean refundableOnCancel() {
        return paymentStatus == PaymentStatus.PENDING
                && (reservationStatus.isInProgress() || reservationStatus == ReservationStatus.AWAITING_PAYMENT);
    }
}
