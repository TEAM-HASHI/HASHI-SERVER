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

    ReservationAlternativesInfo setAlternativesByAdmin(Long reservationId, List<LocalDateTime> times,
                                                        List<Long> restaurantIds);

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

    /**
     * 어드민 예약 상태 변경 — 유상 예약은 입금 대기를 거쳐 확정한다. CANCELED 진입 시 진행중이던 예약의
     * 사용 포인트를 복원하며(유저 취소와 동일 규칙, 같은 트랜잭션 §8), 이미 복원된 출처는 재복원하지 않는다.
     * 예약이 없으면 BusinessException(RESERVATION-001 NOT_FOUND).
     */
    AdminReservationInfo changeStatusByAdmin(Long reservationId, ReservationStatus targetStatus);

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
     * 입금 안내 앱 알림이 알림함에 처음 저장된 시각을 결제 안내 시각으로 기록하고, 그로부터 24시간인 입금 기한을
     * 돌려준다(후불 결제 정책). 알림을 저장하는 트랜잭션 안에서 불러, 저장이 실패해 롤백되면 기한도 남지 않게 한다.
     *
     * <p>기한은 처음 한 번만 정한다 — 재제출이나 재발송으로 다시 불러도 처음 기한을 돌려주고 늘리지 않는다.
     * 예약 행을 잠그므로 회원 행 잠금(UserPort.lockActiveUser) 뒤에 부른다(architecture.md §8 잠금 순서).
     *
     * @param noticedAt 입금 안내 알림을 알림함에 저장한 시각. 푸시 발송 시각이 아니다
     * @return 입금 기한. 예약이 입금 대기 중이 아니면(확정·취소·실패 등) empty — 이때는 입금 안내를 보내지 않는다
     * @throws org.sopt.hashi.shared.error.BusinessException 예약이 없으면(RESERVATION-001 NOT_FOUND)
     */
    Optional<Instant> recordPaymentNotice(Long reservationId, Instant noticedAt);
}
