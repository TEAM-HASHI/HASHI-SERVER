package org.sopt.hashi.admin.code;

import lombok.Getter;
import org.sopt.hashi.shared.error.SuccessCode;
import org.springframework.http.HttpStatus;

/**
 * 어드민(진입점) 성공 코드. 2xx 밴드 순번식(error-handling.md §3).
 * 단순 조회 성공은 CommonSuccessCode.OK를 쓰고, 의미 있는 액션만 여기에 둔다.
 */
@Getter
public enum AdminSuccessCode implements SuccessCode {

    RESERVATION_STATUS_CHANGED(HttpStatus.OK, "ADMIN-200", "예약 상태가 변경되었습니다"),
    MAGAZINE_CREATED(HttpStatus.CREATED, "ADMIN-201", "매거진이 등록되었습니다"),
    MAGAZINE_UPDATED(HttpStatus.OK, "ADMIN-202", "매거진이 수정되었습니다"),
    MAGAZINE_DELETED(HttpStatus.OK, "ADMIN-203", "매거진이 삭제되었습니다"),
    RESTAURANT_CREATED(HttpStatus.CREATED, "ADMIN-204", "식당이 등록되었습니다"),
    RESTAURANT_UPDATED(HttpStatus.OK, "ADMIN-205", "식당이 수정되었습니다"),
    RESTAURANT_DELETED(HttpStatus.OK, "ADMIN-206", "식당이 삭제되었습니다"),
    NOTICE_CREATED(HttpStatus.CREATED, "ADMIN-207", "공지사항 초안 저장 완료"),
    NOTICE_UPDATED(HttpStatus.OK, "ADMIN-208", "공지사항 수정 완료"),
    NOTICE_PUBLISHED(HttpStatus.OK, "ADMIN-209", "공지사항 게시 완료"),
    NOTICE_DELETED(HttpStatus.OK, "ADMIN-210", "공지사항 삭제 완료"),
    NOTICE_PUSH_REQUESTED(HttpStatus.ACCEPTED, "ADMIN-222", "공지사항 푸시 발송 요청 완료"),
    TERMS_CREATED(HttpStatus.CREATED, "ADMIN-211", "이용약관 초안 저장 완료"),
    TERMS_UPDATED(HttpStatus.OK, "ADMIN-212", "이용약관 초안 수정 완료"),
    TERMS_PUBLISHED(HttpStatus.OK, "ADMIN-213", "이용약관 게시 완료"),
    TERMS_DELETED(HttpStatus.OK, "ADMIN-214", "이용약관 초안 삭제 완료"),
    EXCHANGE_RATE_CORRECTED(HttpStatus.OK, "ADMIN-215", "엔화 환율 보정을 반영했습니다"),
    RESERVATION_REFUND_COMPLETED(HttpStatus.OK, "ADMIN-216", "환불 완료 처리되었습니다"),
    EVENT_BANNER_CREATED(HttpStatus.CREATED, "ADMIN-217", "이벤트 배너 등록 완료"),
    EVENT_BANNER_UPDATED(HttpStatus.OK, "ADMIN-218", "이벤트 배너 수정 완료"),
    EVENT_BANNER_ACTIVATED(HttpStatus.OK, "ADMIN-219", "이벤트 배너 활성화 완료"),
    EVENT_BANNER_DEACTIVATED(HttpStatus.OK, "ADMIN-220", "이벤트 배너 비활성화 완료"),
    EVENT_BANNER_REORDERED(HttpStatus.OK, "ADMIN-221", "이벤트 배너 순서 변경 완료");

    private final HttpStatus status;
    private final String code;
    private final String message;

    AdminSuccessCode(HttpStatus status, String code, String message) {
        this.status = status;
        this.code = code;
        this.message = message;
    }
}
