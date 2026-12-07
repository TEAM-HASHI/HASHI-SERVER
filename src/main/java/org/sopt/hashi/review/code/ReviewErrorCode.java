package org.sopt.hashi.review.code;

import lombok.Getter;
import org.sopt.hashi.shared.error.ErrorCode;
import org.springframework.http.HttpStatus;

@Getter
public enum ReviewErrorCode implements ErrorCode {

    ALREADY_REVIEWED(HttpStatus.CONFLICT, "REVIEW-001", "이미 리뷰를 작성한 예약입니다."),
    NOT_VISITED(HttpStatus.CONFLICT, "REVIEW-002", "방문 완료된 예약만 리뷰를 작성할 수 있습니다."),
    UNSUPPORTED_STATUS(HttpStatus.BAD_REQUEST, "REVIEW-003", "지원하지 않는 리뷰 상태입니다."),
    UNSUPPORTED_SORT(HttpStatus.BAD_REQUEST, "REVIEW-004", "지원하지 않는 리뷰 정렬 기준입니다."),
    UNSUPPORTED_KEYWORD(HttpStatus.BAD_REQUEST, "REVIEW-005", "지원하지 않는 리뷰 키워드입니다."),
    NOT_FOUND(HttpStatus.NOT_FOUND, "REVIEW-006", "리뷰를 찾을 수 없습니다."),
    UNSUPPORTED_RESERVATION_TYPE(
            HttpStatus.CONFLICT,
            "REVIEW-007",
            "등록 식당 예약만 리뷰를 작성할 수 있습니다."),
    RESTAURANT_NOT_FOUND(HttpStatus.NOT_FOUND, "RESTAURANT-004", "식당을 찾을 수 없습니다."),
    // 회원 탈퇴(#243) — 작성 시점에 탈퇴한 회원(활성 회원 잠금 조회 실패)
    REVIEWER_NOT_FOUND(HttpStatus.NOT_FOUND, "REVIEW-008", "작성자를 찾을 수 없습니다."),
    // 리뷰 신고(#325)
    UNSUPPORTED_REPORT_REASON(HttpStatus.BAD_REQUEST, "REVIEW-009", "지원하지 않는 리뷰 신고 사유입니다."),
    CANNOT_REPORT_OWN_REVIEW(HttpStatus.FORBIDDEN, "REVIEW-010", "본인이 작성한 리뷰는 신고할 수 없습니다."),
    ALREADY_REPORTED(HttpStatus.CONFLICT, "REVIEW-011", "이미 신고한 리뷰입니다."),
    REPORTER_NOT_FOUND(HttpStatus.NOT_FOUND, "REVIEW-012", "신고한 회원을 찾을 수 없습니다."),
    // 리뷰 작성자 차단(#334)
    CANNOT_BLOCK_SELF(HttpStatus.FORBIDDEN, "REVIEW-013", "본인은 차단할 수 없습니다."),
    BLOCKER_NOT_FOUND(HttpStatus.NOT_FOUND, "REVIEW-014", "차단한 회원을 찾을 수 없습니다."),
    // 리뷰 사진 상세보기(#338)
    REVIEW_PHOTO_NOT_FOUND(HttpStatus.NOT_FOUND, "REVIEW-015", "리뷰 사진을 찾을 수 없습니다.");

    private final HttpStatus status;
    private final String code;
    private final String message;

    ReviewErrorCode(HttpStatus status, String code, String message) {
        this.status = status;
        this.code = code;
        this.message = message;
    }
}
