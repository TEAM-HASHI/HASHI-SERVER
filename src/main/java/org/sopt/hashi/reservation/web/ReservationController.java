package org.sopt.hashi.reservation.web;

import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.validation.Valid;
import org.sopt.hashi.reservation.code.ReservationErrorCode;
import org.sopt.hashi.reservation.code.ReservationSuccessCode;
import org.sopt.hashi.reservation.dto.CreateAnywhereReservationRequest;
import org.sopt.hashi.reservation.dto.CreateReservationRequest;
import org.sopt.hashi.reservation.dto.ReservationDetailResponse;
import org.sopt.hashi.reservation.dto.RebookReservationRequest;
import org.sopt.hashi.reservation.dto.RebookStartResponse;
import org.sopt.hashi.reservation.dto.ReservationAlternativesResponse;
import org.sopt.hashi.reservation.dto.ReservationListResponse;
import org.sopt.hashi.reservation.dto.ReservationResponse;
import org.sopt.hashi.reservation.dto.ReservationStatusFilter;
import org.sopt.hashi.reservation.service.MemberReservations;
import org.sopt.hashi.reservation.service.ReservationService;
import org.sopt.hashi.shared.error.CommonErrorCode;
import org.sopt.hashi.shared.error.CommonSuccessCode;
import org.sopt.hashi.shared.response.SuccessResponse;
import org.sopt.hashi.shared.swagger.ApiException;
import org.sopt.hashi.shared.swagger.ApiSuccess;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** 예약 생성(일반·어디든)·취소·조회 API. */
@RestController
@RequestMapping("/api/v1/reservations")
public class ReservationController {

    private final ReservationService reservationService;
    private final MemberReservations reservations;

    public ReservationController(ReservationService reservationService, MemberReservations reservations) {
        this.reservationService = reservationService;
        this.reservations = reservations;
    }

    /** 일반 예약 생성 — amount는 기본 수수료(4,000) − usedPoint와 일치해야 한다. */
    @ApiException(value = CommonErrorCode.class, codes = {"INVALID_INPUT", "UNAUTHORIZED"})
    @ApiException(value = ReservationErrorCode.class,
            codes = {"RESTAURANT_NOT_FOUND", "USED_POINT_EXCEEDS_FEE", "AMOUNT_MISMATCH",
                    "REVIEW_LIMIT_REACHED", "REVIEW_UNAVAILABLE"})
    @ApiSuccess(value = ReservationSuccessCode.class, codes = {"RESERVATION_CREATED"})
    @ResponseStatus(HttpStatus.CREATED)
    @PostMapping
    public SuccessResponse<ReservationResponse> create(
            @Valid @RequestBody CreateReservationRequest request) {
        return SuccessResponse.of(ReservationSuccessCode.RESERVATION_CREATED,
                reservations.create(request));
    }

    /** 어디든 예약 생성 — 미등록 식당의 식당명·주소를 직접 입력. amount 규칙은 일반 예약과 동일. */
    @ApiException(value = CommonErrorCode.class, codes = {"INVALID_INPUT", "UNAUTHORIZED"})
    @ApiException(value = ReservationErrorCode.class, codes = {"USED_POINT_EXCEEDS_FEE", "AMOUNT_MISMATCH",
            "REVIEW_LIMIT_REACHED", "REVIEW_UNAVAILABLE"})
    @ApiSuccess(value = ReservationSuccessCode.class, codes = {"RESERVATION_CREATED"})
    @ResponseStatus(HttpStatus.CREATED)
    @PostMapping("/anywhere")
    public SuccessResponse<ReservationResponse> createAnywhere(
            @Valid @RequestBody CreateAnywhereReservationRequest request) {
        return SuccessResponse.of(ReservationSuccessCode.RESERVATION_CREATED,
                reservations.createAnywhere(request));
    }

    /**
     * 실패한 내 예약의 대안 화면 정보 — 실패 정보, 대안 식당(0~3곳), 거절된 일시, 만료 여부. 실패 처리 후 24시간이 지나면
     * {@code expired=true}와 빈 대안 식당을 준다. 열람만으로는 재요청 작성 시작으로 보지 않는다.
     */
    @ApiException(value = CommonErrorCode.class, codes = {"UNAUTHORIZED"})
    @ApiException(value = ReservationErrorCode.class, codes = {"NOT_FOUND", "INVALID_PAYMENT_TRANSITION"})
    @GetMapping("/{reservationId}/alternatives")
    public SuccessResponse<ReservationAlternativesResponse> getAlternatives(@PathVariable Long reservationId) {
        return SuccessResponse.of(CommonSuccessCode.OK, reservationService.getMyAlternatives(reservationId));
    }

    /**
     * `다른 시간으로 예약하기` — 같은 식당 재요청 작성을 시작한다. 유효기간 안에서만 시작할 수 있고, 서버가 시작 시각을
     * 기록하며 작성 증명(rebookToken)을 준다. 이 증명을 제출에 함께 보내면 작성 중 만료돼도 제출할 수 있다. 유효기간 안에
     * 다시 호출하면 같은 기록과 증명을 준다. 재요청 자리를 차지한 예약이 있으면 만료 전후와 관계없이 200으로 증명 없이 그
     * 예약 ID를 준다(새 작성 시작이 아니다). 그런 예약이 없는데 만료됐으면 이전 기록이 있어도 410(RESERVATION-013)이다. 고객이 재요청을 확정·입금 전에 직접 취소했으면 유효기간
     * 안에서 새 시작 시각과 새 증명을 준다(24시간은 늘지 않는다).
     */
    @ApiException(value = CommonErrorCode.class, codes = {"UNAUTHORIZED"})
    @ApiException(value = ReservationErrorCode.class,
            codes = {"NOT_FOUND", "RESERVER_NOT_FOUND", "INVALID_PAYMENT_TRANSITION", "ALTERNATIVES_EXPIRED",
                    "RESTAURANT_NOT_FOUND"})
    @PostMapping("/{reservationId}/rebook/start")
    public SuccessResponse<RebookStartResponse> startRebook(@PathVariable Long reservationId) {
        return SuccessResponse.of(CommonSuccessCode.OK, reservationService.startRebook(reservationId));
    }

    /**
     * 같은 식당에 새 예약을 요청한다. 유효기간 안이거나, 유효기간 안에 받은 작성 증명(rebookToken)을 보내야 하며, 같은 흐름에서 거절된 날짜·시간은
     * 받지 않는다. 같은 내용을 재전송하면 이미 만든 예약을 반환한다. 새 예약이 다시 실패하면 그 예약으로 다시 요청한다.
     * 고객이 재요청을 확정·입금 전에 직접 취소했으면, 취소 뒤 rebook/start로 받은 새 증명을 보낸 요청만 새 예약을 만든다. 증명이
     * 없거나 이미 쓴 증명이면 취소 전 요청의 늦은 재전송으로 본다. 같은 내용이면 취소된 예약(reservationStatus=CANCELED)을 200으로
     * 돌려주므로 앱은 "요청 완료"로 보이지 말고 rebook/start부터 다시 진행한다. 그 뒤 새 재요청이 생겼으면 새 재요청과
     * 내용이 다를 때만 취소된 예약을 주고, 같은 내용이면 새 재요청 기준(진행 중이면 그 예약, 실패했으면 409 RESERVATION-012)이다. 다른 내용이면 유효기간 안에는
     * 409(RESERVATION-015), 만료 뒤에는 410(RESERVATION-013)이다.
     */
    @ApiException(value = ReservationErrorCode.class,
            codes = {"NOT_FOUND", "RESERVER_NOT_FOUND", "RESTAURANT_NOT_FOUND", "INVALID_ALTERNATIVES",
                    "INVALID_PAYMENT_TRANSITION", "REBOOKING_CONFLICT", "ALTERNATIVES_EXPIRED", "REJECTED_TIME",
                    "REBOOK_RESTART_REQUIRED", "USED_POINT_EXCEEDS_FEE", "AMOUNT_MISMATCH"})
    @ApiException(value = CommonErrorCode.class, codes = {"UNAUTHORIZED", "INVALID_INPUT"})
    @ApiResponse(responseCode = "400", description = "요청 형식, 방문 일시 또는 보유 포인트가 유효하지 않습니다. 잔액 부족 시 POINT-001을 반환합니다.")
    @PostMapping("/{reservationId}/rebook")
    public SuccessResponse<ReservationResponse> rebook(@PathVariable Long reservationId,
            @Valid @RequestBody RebookReservationRequest request) {
        return SuccessResponse.of(CommonSuccessCode.OK, reservationService.rebook(reservationId, request));
    }

    /** 내 예약 취소 — 진행중·확정 상태에서만 가능. 사용 포인트는 진행중 취소만 복원된다. */
    @ApiException(value = CommonErrorCode.class, codes = {"UNAUTHORIZED", "CONFLICT"})
    @ApiException(value = ReservationErrorCode.class, codes = {"NOT_FOUND", "ALREADY_CANCELED", "CANNOT_CANCEL",
            "REVIEW_UNAVAILABLE"})
    @ApiSuccess(value = ReservationSuccessCode.class, codes = {"RESERVATION_CANCELED"})
    @PostMapping("/{reservationId}/cancel")
    public SuccessResponse<ReservationResponse> cancel(@PathVariable Long reservationId) {
        return SuccessResponse.of(ReservationSuccessCode.RESERVATION_CANCELED,
                reservations.cancel(reservationId));
    }

    /** 내 예약 목록(커서 페이지네이션) — status(IN_PROGRESS/UPCOMING/CANCELED) 생략 시 전체. */
    @ApiException(value = CommonErrorCode.class, codes = {"UNAUTHORIZED"})
    @ApiException(value = ReservationErrorCode.class, codes = {"REVIEW_UNAVAILABLE"})
    @GetMapping("/me")
    public SuccessResponse<ReservationListResponse> getMyReservations(
            @RequestParam(required = false) ReservationStatusFilter status,
            @RequestParam(required = false) Long cursor,
            @RequestParam(required = false) Integer size) {
        return SuccessResponse.of(CommonSuccessCode.OK,
                reservations.getMyReservations(cursor, size, status));
    }

    /** 내 예약 상세 — 본인 소유가 아니면 404. */
    @ApiException(value = CommonErrorCode.class, codes = {"UNAUTHORIZED"})
    @ApiException(value = ReservationErrorCode.class, codes = {"NOT_FOUND", "REVIEW_UNAVAILABLE"})
    @GetMapping("/{reservationId}")
    public SuccessResponse<ReservationDetailResponse> getMyReservation(
            @PathVariable Long reservationId) {
        return SuccessResponse.of(CommonSuccessCode.OK, reservations.getMyReservation(reservationId));
    }
}
