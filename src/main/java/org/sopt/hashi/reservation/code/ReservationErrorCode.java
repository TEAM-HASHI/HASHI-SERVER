package org.sopt.hashi.reservation.code;

import lombok.Getter;
import org.sopt.hashi.shared.error.ErrorCode;
import org.springframework.http.HttpStatus;

/**
 * 예약 관련 에러 코드. 번호는 순번식(HTTP 상태와 무관한 안정 식별자, error-handling.md §3).
 */
@Getter
public enum ReservationErrorCode implements ErrorCode {

    NOT_FOUND(HttpStatus.NOT_FOUND, "RESERVATION-001", "예약을 찾을 수 없습니다"),
    RESTAURANT_NOT_FOUND(HttpStatus.NOT_FOUND, "RESERVATION-002", "예약하려는 식당을 찾을 수 없습니다"),
    USED_POINT_EXCEEDS_FEE(HttpStatus.BAD_REQUEST, "RESERVATION-003", "사용 포인트가 결제 수수료를 초과했습니다"),
    ALREADY_CANCELED(HttpStatus.CONFLICT, "RESERVATION-004", "이미 취소된 예약입니다"),
    CANNOT_CANCEL(HttpStatus.CONFLICT, "RESERVATION-005", "취소할 수 없는 상태의 예약입니다"),
    AMOUNT_MISMATCH(HttpStatus.BAD_REQUEST, "RESERVATION-006", "결제 금액이 수수료 계산과 일치하지 않습니다"),
    RESERVER_NOT_FOUND(HttpStatus.NOT_FOUND, "RESERVATION-007", "예약자를 찾을 수 없습니다"),
    // 회원 탈퇴 조건(#243) — 방문 완료·취소가 아닌 예약이 남아 있으면 탈퇴를 막는다
    UNFINISHED_RESERVATION_EXISTS(HttpStatus.CONFLICT, "RESERVATION-008", "방문 완료나 취소되지 않은 예약이 있어 탈퇴할 수 없습니다"),
    INVALID_PAYMENT_TRANSITION(HttpStatus.CONFLICT, "RESERVATION-009", "현재 상태에서는 요청한 예약 상태로 변경할 수 없습니다"),
    INVALID_ALTERNATIVES(HttpStatus.BAD_REQUEST, "RESERVATION-011", "대안 식당 또는 예약 일시를 확인해 주세요"),
    REBOOKING_CONFLICT(HttpStatus.CONFLICT, "RESERVATION-012", "이미 다른 조건으로 다시 예약한 건입니다"),
    // 실패 처리 후 24시간이 지나 대안 안내와 새 재요청 시작을 제공하지 않는다(이미 작성을 시작한 요청은 제출 가능)
    ALTERNATIVES_EXPIRED(HttpStatus.GONE, "RESERVATION-013", "대안 선택 기간이 지났습니다"),
    REJECTED_TIME(HttpStatus.BAD_REQUEST, "RESERVATION-014", "이전에 예약이 어려웠던 날짜와 시간은 다시 요청할 수 없습니다"),
    // 고객이 취소한 재요청 뒤에는 새로 작성을 시작해 받은 작성 증명이 있어야 새 재요청을 받는다(취소 전 요청의 늦은 재전송과 구분)
    REBOOK_RESTART_REQUIRED(HttpStatus.CONFLICT, "RESERVATION-015", "다시 예약하기를 처음부터 진행해 주세요"),
    // 어드민 환불 완료 처리(#347) — 취소된 예약에 한 번만, 입금할 수수료 이하의 금액으로 기록한다
    REFUND_NOT_ALLOWED(HttpStatus.CONFLICT, "RESERVATION-016", "입금 안내 후 취소된 예약만 환불 완료 처리할 수 있습니다"),
    ALREADY_REFUNDED(HttpStatus.CONFLICT, "RESERVATION-017", "이미 환불 완료 처리된 예약입니다"),
    INVALID_REFUND_AMOUNT(HttpStatus.BAD_REQUEST, "RESERVATION-018", "환불 금액은 1원 이상, 예약 수수료 이하여야 합니다"),
    REVIEW_LIMIT_REACHED(HttpStatus.TOO_MANY_REQUESTS, "RESERVATION-019", "테스트 예약 한도에 도달했습니다. 다시 로그인해 주세요"),
    REVIEW_UNAVAILABLE(HttpStatus.SERVICE_UNAVAILABLE, "RESERVATION-020", "테스트 예약을 처리할 수 없습니다");

    private final HttpStatus status;
    private final String code;
    private final String message;

    ReservationErrorCode(HttpStatus status, String code, String message) {
        this.status = status;
        this.code = code;
        this.message = message;
    }
}
