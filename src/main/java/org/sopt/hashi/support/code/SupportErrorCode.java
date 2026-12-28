package org.sopt.hashi.support.code;

import lombok.Getter;
import lombok.RequiredArgsConstructor;
import org.sopt.hashi.shared.error.ErrorCode;
import org.springframework.http.HttpStatus;

@Getter
@RequiredArgsConstructor
public enum SupportErrorCode implements ErrorCode {
    NOTICE_NOT_FOUND(HttpStatus.NOT_FOUND, "SUPPORT-001", "공지사항을 찾을 수 없습니다"),
    INVALID_NOTICE(HttpStatus.BAD_REQUEST, "SUPPORT-002", "공지사항 입력값이 올바르지 않습니다"),
    INVALID_CURSOR(HttpStatus.BAD_REQUEST, "SUPPORT-003", "공지사항 커서가 올바르지 않습니다"),
    TERMS_NOT_FOUND(HttpStatus.NOT_FOUND, "SUPPORT-004", "이용약관을 찾을 수 없습니다"),
    INVALID_TERMS(HttpStatus.BAD_REQUEST, "SUPPORT-005", "이용약관 입력값이 올바르지 않습니다"),
    DUPLICATE_TERMS_VERSION(HttpStatus.CONFLICT, "SUPPORT-006", "이미 사용 중인 약관 버전입니다"),
    TERMS_IMMUTABLE(HttpStatus.CONFLICT, "SUPPORT-007", "게시된 약관은 변경하거나 삭제할 수 없습니다"),
    EVENT_BANNER_NOT_FOUND(HttpStatus.NOT_FOUND, "SUPPORT-008", "이벤트 배너를 찾을 수 없습니다"),
    INVALID_EVENT_BANNER(HttpStatus.BAD_REQUEST, "SUPPORT-009", "이벤트 배너 입력값이 올바르지 않습니다"),
    EVENT_BANNER_ACTIVE_LIMIT(HttpStatus.CONFLICT, "SUPPORT-010", "활성 배너는 최대 5개입니다. 다른 배너를 비활성화한 뒤 다시 시도해주세요"),
    LAST_ACTIVE_EVENT_BANNER(HttpStatus.CONFLICT, "SUPPORT-011", "마지막 활성 배너는 비활성화할 수 없습니다. 다른 배너를 먼저 활성화해주세요"),
    EVENT_BANNER_ORDER_MISMATCH(HttpStatus.CONFLICT, "SUPPORT-012", "순서 목록이 현재 활성 배너와 일치하지 않습니다. 목록을 다시 조회해주세요"),
    NOTICE_NOT_PUBLISHED(HttpStatus.CONFLICT, "SUPPORT-013", "게시된 공지만 푸시를 보낼 수 있습니다"),
    NOTICE_PUSH_RECENTLY_REQUESTED(HttpStatus.CONFLICT, "SUPPORT-014",
            "방금 푸시 발송을 요청한 공지입니다. 1분 뒤에 다시 시도해주세요");
    private final HttpStatus status;
    private final String code;
    private final String message;
}
