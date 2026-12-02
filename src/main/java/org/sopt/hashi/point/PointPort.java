package org.sopt.hashi.point;

import java.util.Collection;
import java.util.Map;

/**
 * point 모듈의 공개 포트 — 타 도메인(reservation·review 등)이 포인트를 조작·조회할 때 쓰는 계약.
 * 모든 변동 연산은 호출자의 트랜잭션에 참여한다(§8 — 예약 저장과 포인트 차감이 함께 커밋/롤백).
 * 신규 계정 생성이 가능한 earn, earnReviewReward, use는 호출자가 같은 트랜잭션에서
 * 대상 회원을 최초 일반 조회 전에 잠그거나 그 회원을 새로 생성한 상태에서 호출한다.
 * 변동은 반드시 출처(sourceType·sourceId)와 함께 기록되어 원장 추적·복원의 근거가 된다.
 */
public interface PointPort {

    /** 포인트를 적립한다(예: 리뷰 작성 보상). 계정이 없으면 생성한다. */
    void earn(Long userId, long amount, String reason, PointSourceType sourceType, Long sourceId);

    /**
     * 예약 1건의 최초 리뷰 보상을 적립한다. 같은 reservationId로 이미 적립된 이력이 있으면
     * 추가 적립하지 않고 0을 반환한다.
     */
    long earnReviewReward(Long userId, Long reservationId);

    /** 해당 예약의 리뷰 적립금을 회수하고 부족액은 이후 적립에서 상계한다. */
    void reclaimReviewReward(Long userId, Long reservationId);

    /** 해당 출처로 적립된 포인트를 조회한다 — 이력이 없으면 0. */
    long findEarnedAmount(PointSourceType sourceType, Long sourceId);

    /** 여러 출처의 적립 포인트를 한 번에 조회한다 — 적립 이력이 없는 출처는 결과에 포함하지 않는다. */
    Map<Long, Long> findEarnedAmounts(PointSourceType sourceType, Collection<Long> sourceIds);

    /** 포인트를 차감한다(예: 예약 수수료). 잔액이 부족하면 BusinessException(INSUFFICIENT_BALANCE). */
    void use(Long userId, long amount, String reason, PointSourceType sourceType, Long sourceId);

    /**
     * 해당 출처(sourceType·sourceId)로 차감했던 포인트를 되돌린다(예: 예약 취소).
     * 복원 금액은 원장의 차감 기록에서 찾으므로 호출자가 금액을 기억할 필요가 없다.
     * 차감 기록이 없으면 RESTORE_TARGET_NOT_FOUND, 이미 복원했으면 ALREADY_RESTORED.
     */
    void restore(Long userId, PointSourceType sourceType, Long sourceId);

    /**
     * 해당 출처의 차감이 이미 복원되었는지 확인한다 — 취소로 복원받은 예약을 어드민이 되살린 뒤
     * 다시 취소하는 흐름에서 중복 복원 시도(ALREADY_RESTORED)를 사전에 거르는 용도.
     */
    boolean isRestored(PointSourceType sourceType, Long sourceId);

    /** 현재 잔액을 조회한다. 계정이 없으면 0. */
    long getBalance(Long userId);
}
