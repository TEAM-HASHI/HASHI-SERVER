package org.sopt.hashi.reservation.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 재요청 작성 시작 응답 — 예약하기 화면을 채울 실패 예약 정보(예약자명·인원·날짜·요청사항, 시간은 앱이 미선택으로 시작)와
 * 선택할 수 없는 일시를 준다.
 *
 * @param rejectedTimes 같은 재요청 흐름에서 거절된 방문 일시(정확한 날짜·시간 조합, 분 단위로 비교해 같은 분의 다른 초도 거절). 다른 날짜의 같은 시간은 포함하지 않는다
 */
public record RebookStartResponse(
        ReservationDetailResponse reservation,
        List<LocalDateTime> rejectedTimes,
        @Schema(description = "서버가 기록한 작성 시작 시각")
        Instant startedAt,
        @Schema(description = "작성 증명. 이 작성 화면의 재요청 제출(`rebook`)에 함께 보내면 유효기간이 지나도 제출할 수 있다. "
                + "재요청 한 건을 만들면 소진된다. 재요청을 취소한 뒤 다시 시작하면 새 값이 온다. "
                + "재요청 자리를 차지한 예약이 있으면 null", example = "3f2b8c1e-6a7d-4e0f-9b1a-2c3d4e5f6a7b")
        String rebookToken,
        @Schema(description = "대안 안내 만료 시각(실패 처리 + 24시간)") Instant expiresAt,
        @Schema(description = "재요청 자리를 차지한 예약 ID(진행 중·실패·관리자 취소 등). 있으면 새로 작성하지 않고 해당 "
                + "예약으로 이동한다. 고객이 확정·입금 전에 직접 취소했으면 null이고 유효기간 안에서 새로 작성할 수 있다")
        Long rebookedReservationId) {}
