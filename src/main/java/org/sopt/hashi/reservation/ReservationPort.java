package org.sopt.hashi.reservation;

import java.time.Instant;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.sopt.hashi.user.UserInfo;
import org.springframework.data.domain.Page;

/**
 * reservation 모듈의 공개 포트 — 타 도메인(review 등)이 예약을 참조하거나 진입점(admin)이
 * 예약을 관리할 때 쓰는 계약. 의존 모듈은 reservation 내부(엔티티·Repository·서비스)가 아니라
 * 이 포트에만 코딩한다.
 */
public interface ReservationPort {

    /** 예약을 실패 처리하고 대안 식당(0~3곳, 등록 순서)을 교체한다. 대안 식당이 없어도 같은 식당 재요청은 가능하다. */
    ReservationAlternativesInfo setAlternativesByAdmin(Long reservationId, List<Long> restaurantIds);

    ReservationAlternativesInfo getAlternativesByAdmin(Long reservationId);

    /** 예약 요약을 조회한다 — 없으면 empty. */
    Optional<ReservationInfo> findById(Long reservationId);

    /**
     * 리뷰 작성·조회에 필요한 현재 사용자의 예약 정보를 조회한다.
     * 예약이 없거나 해당 사용자의 예약이 아니면 BusinessException(RESERVATION-001 NOT_FOUND).
     */
    ReservationReviewInfo getReviewInfoByIdAndUserId(Long reservationId, Long userId);

    /** 여러 예약의 리뷰 화면용 정보를 한 번에 조회한다 — 목록 enrich용. */
    List<ReservationReviewInfo> findReviewInfos(Collection<Long> reservationIds);

    /** 사용자의 방문 완료 예약을 최신 방문순으로 조회한다. */
    List<ReservationReviewInfo> findVisitedReviewInfos(Long userId);

    /** 입금 대기 중이고 입금 기한이 {@code after} 뒤, {@code until} 이전(포함)인 예약 — 입금 기한 임박 안내 대상. */
    List<ReservationReminderInfo> findAwaitingPaymentByDeadline(Instant after, Instant until);

    /** 확정 상태이고 방문 일시가 {@code from} 이상 {@code to} 미만인 예약 — 방문 전날 안내 대상. */
    List<ReservationReminderInfo> findConfirmedByVisit(LocalDateTime from, LocalDateTime to);

    /** 방문을 마친 등록 식당 예약 중 방문 일시가 {@code from} 이상 {@code to} 미만인 예약 — 리뷰 작성 안내 대상. */
    List<ReservationReminderInfo> findVisitedStandardByVisit(LocalDateTime from, LocalDateTime to);

    /**
     * 어드민 예약 상태 변경 — 유상 예약은 입금 대기를 거쳐 확정한다. CANCELED 진입 시 진행중이던 예약의
     * 사용 포인트를 복원하며(유저 취소와 동일 규칙, 같은 트랜잭션 §8), 이미 복원된 출처는 재복원하지 않는다.
     * 예약이 없으면 BusinessException(RESERVATION-001 NOT_FOUND).
     */
    AdminReservationInfo changeStatusByAdmin(Long reservationId, ReservationStatus targetStatus);

    /**
     * 어드민 환불 완료 처리 — 운영이 송금을 마친 실제 환불 금액(원)과 처리 시각을 기록하고, 예약자에게 그 금액으로
     * 환불 완료를 알릴 진행 단계를 발행한다. 취소된 예약에 한 번만 기록할 수 있다.
     * 예약이 없으면 RESERVATION-001, 입금 안내 후 취소된 예약이 아니면 RESERVATION-016, 이미 처리했으면 RESERVATION-017,
     * 금액이 1원 미만이거나 예약 수수료보다 크면 RESERVATION-018.
     */
    AdminReservationInfo completeRefundByAdmin(Long reservationId, long refundedAmount);

    /**
     * 어드민 예약 목록 — 전체 사용자 대상 offset 페이지네이션(최신순), statusFilter가 null이면 전체.
     * (coding-style §4-2: 어드민 목록 = offset + 총건수)
     */
    Page<AdminReservationInfo> findPageByAdmin(ReservationStatus statusFilter, int page, int size);

    /**
     * 예약자(예약을 만든 회원) 정보 조회 — 교차 조회 담당 규칙(§5-3: 예약의 예약자 조회는 reservation 담당,
     * UserPort로 enrich). 예약이 없으면 RESERVATION-001, 예약자가 없으면(탈퇴 등) RESERVATION-007.
     */
    UserInfo findReserverByAdmin(Long reservationId);

    /**
     * 입금 안내 앱 알림을 알림함에 저장하는 지금을 결제 안내 시각으로 기록하고, 그로부터 24시간인 입금 기한을
     * 확정해 돌려준다(후불 결제 정책). 입금 대기 전환 때 둔 임시 기한(전환 시각 + 24시간)을 한 번만 바꾼다.
     * 시각은 서버 시계로 정한다. 부르지 않으면 임시 기한이 그대로 쓰인다.
     *
     * <p>입금 요청 알림(PAYMENT_REQUESTED)을 처음 저장하는 흐름 전용이다. 기한 임박 안내, 다른 모듈, 관리자 경로에서는
     * 부르지 않는다. 같은 예약의 입금 요청 알림이 이미 저장돼 있으면(이 기능 전에 보낸 안내 포함) 부르지 말고 저장된
     * 기한을 쓴다 — 고객이 이미 받은 기한을 바꾸지 않기 위해서다.
     *
     * <p>쓰기 가능한 호출자 트랜잭션 안에서만 부를 수 있다(없으면 IllegalTransactionStateException, 읽기 전용이면 IllegalStateException). 알림 저장과 함께
     * 커밋되고, 함께 롤백되면 임시 기한이 남는다. 확정 뒤에 다시 불러도 처음 기한을 돌려주고 늘리지 않는다.
     *
     * <p>호출 순서: {@code UserPort.lockActiveUser} → 이 메서드 → 받은 기한으로 알림 문구 생성 → 알림 저장. 예약 행을
     * 잠그므로 회원 행 잠금 뒤에 부른다. 같은 트랜잭션에서 이 예약을 먼저 읽어 두었어도 잠근 행의 최신 값으로 다시 읽어
     * 판단한다(먼저 읽은 엔티티의 반영 전 변경은 버려진다).
     * 이 메서드 뒤에 알림을 새로 저장하지 못하면(예외, 탈퇴 회원 등) 예외를 삼키지 말고 롤백한다.
     *
     * @return 입금 기한. 예약이 없거나 입금 대기 중이 아니면(확정·취소·실패 등) empty — 이때는 입금 안내를 보내지 않는다
     */
    Optional<Instant> recordPaymentNotice(Long reservationId);
}
