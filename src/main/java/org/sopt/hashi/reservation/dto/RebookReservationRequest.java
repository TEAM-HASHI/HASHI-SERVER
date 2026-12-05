package org.sopt.hashi.reservation.dto;

import com.fasterxml.jackson.annotation.JsonIgnore;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Future;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.LocalDateTime;
import java.util.stream.Stream;
import org.sopt.hashi.reservation.domain.Reservation;

/**
 * 실패한 예약과 같은 식당에 다시 요청한다. 예약자명·인원·요청사항을 함께 보내면 그 값으로 접수하고, 넷 다 생략하면
 * (이전 버전 앱) 실패한 예약의 값을 그대로 쓴다. 예약자명과 세 인원은 함께 보내거나 함께 생략해야 하고,
 * 생략할 때는 요청사항도 보내지 않는다.
 */
public record RebookReservationRequest(
        @Schema(description = "새 방문 일시(미래). 같은 재요청 흐름에서 거절된 날짜·시간은 불가", example = "2030-08-01T19:00:00")
        @NotNull(message = "예약 일시는 필수입니다")
        @Future(message = "예약 일시는 미래여야 합니다") LocalDateTime reservedAt,
        @Schema(description = "이번 요청에 사용할 포인트. 실패한 예약의 포인트는 자동 적용하지 않는다", example = "0")
        @NotNull(message = "사용 포인트는 필수입니다")
        @Min(value = 0, message = "사용 포인트는 0 이상이어야 합니다")
        @Max(value = Reservation.BASE_FEE, message = "사용 포인트는 결제 수수료를 초과할 수 없습니다") Long usedPoint,
        @Schema(description = "최종 결제 금액(선택). 보내면 기본 수수료(4,000) − usedPoint와 일치해야 함", example = "4000")
        @Min(value = 0, message = "결제 금액은 0 이상이어야 합니다")
        @Max(value = Reservation.BASE_FEE, message = "결제 금액은 기본 수수료를 초과할 수 없습니다") Long amount,
        @Schema(description = "예약자 이름(선택, 생략 시 실패한 예약의 값)", example = "김하람")
        @Size(max = 50, message = "예약자 이름은 50자 이내입니다") String reserverName,
        @Schema(description = "성인 인원(선택)", example = "2")
        @Min(value = 0, message = "인원은 0명 이상입니다")
        @Max(value = 100, message = "인원은 최대 100명입니다") Integer adultCount,
        @Schema(description = "청소년 인원(선택)", example = "0")
        @Min(value = 0, message = "인원은 0명 이상입니다")
        @Max(value = 100, message = "인원은 최대 100명입니다") Integer teenCount,
        @Schema(description = "아동 인원(선택)", example = "0")
        @Min(value = 0, message = "인원은 0명 이상입니다")
        @Max(value = 100, message = "인원은 최대 100명입니다") Integer childCount,
        @Schema(description = "요청사항. 예약자명과 인원을 보낸 요청에서는 생략·null이면 요청사항 없음", example = "창가 자리 부탁드립니다")
        @Size(max = 1000, message = "요청사항은 1000자 이내입니다") String requestNote) {

    /** 이전 버전 요청 — 방문 일시와 포인트만 보낸다. */
    public RebookReservationRequest(LocalDateTime reservedAt, Long usedPoint) {
        this(reservedAt, usedPoint, null, null, null, null, null, null);
    }

    /** 예약자명·인원을 함께 보낸 요청인지. 생략했으면 실패한 예약의 값을 그대로 쓴다. */
    @JsonIgnore
    public boolean hasReservationInfo() {
        return reserverName != null;
    }

    @JsonIgnore
    @AssertTrue(message = "예약자 이름·인원·요청사항은 함께 보내거나 함께 생략해야 합니다")
    public boolean isReservationInfoComplete() {
        long present = Stream.of(reserverName, adultCount, teenCount, childCount).filter(v -> v != null).count();
        // 요청사항만 보내면 실패한 예약의 값으로 조용히 바뀌므로 거절한다
        return present == 4 || (present == 0 && requestNote == null);
    }

    @JsonIgnore
    @AssertTrue(message = "예약자 이름은 공백일 수 없습니다")
    public boolean isReserverNameValid() {
        return reserverName == null || !reserverName.isBlank();
    }

    @JsonIgnore
    @AssertTrue(message = "예약 인원은 최소 1명 이상이어야 합니다")
    public boolean isPartyCountValid() {
        if (adultCount == null || teenCount == null || childCount == null) {
            return true;
        }
        return adultCount + teenCount + childCount >= 1;
    }
}
