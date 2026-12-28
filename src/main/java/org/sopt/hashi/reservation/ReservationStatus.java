package org.sopt.hashi.reservation;

import lombok.Getter;

/**
 * 예약 상태. 예약의 공개 계약(ReservationInfo)에 실려 타 모듈(리뷰 등)이 예약 진행 상태를 판단하는 데 쓰이므로
 * 모듈 루트에 공개한다.
 *
 * <p>식당에 자리를 확보하면 유상 예약은 {@link #AWAITING_PAYMENT}를 거쳐 확정하고,
 * 결제할 금액이 0원이면 바로 {@link #CONFIRMED}로 변경할 수 있다.
 */
@Getter
public enum ReservationStatus {

    REQUESTED("예약이 요청되어 식당 컨택을 기다리는 상태"),
    CONTACTING("식당에 예약 가능 여부를 확인하는 중인 상태"),
    AWAITING_PAYMENT("입금 확인을 기다리는 상태"),
    CONFIRMED("식당이 예약을 확정한 상태"),
    VISITED("방문이 완료된 상태"),
    FAILED("식당에서 자리를 확보하지 못한 상태"),
    CANCELED("예약이 취소된 상태");

    private final String description;

    ReservationStatus(String description) {
        this.description = description;
    }

    /** 식당에 자리 확보를 요청하는 단계인지 판단한다. 이 단계에서 확정 D-day를 노출한다. */
    public boolean isInProgress() {
        return this == REQUESTED || this == CONTACTING;
    }
}
