package org.sopt.hashi.notification.code;

import lombok.Getter;
import org.sopt.hashi.shared.error.ErrorCode;
import org.springframework.http.HttpStatus;

/**
 * 알림 관련 에러 코드. 번호는 순번식(error-handling.md §3).
 */
@Getter
public enum NotificationErrorCode implements ErrorCode {

    INVALID_INSTALLATION_ID(HttpStatus.BAD_REQUEST, "NOTIFICATION-001", "기기 식별자가 없거나 UUID v4 형식이 아닙니다"),
    DEVICE_NOT_FOUND(HttpStatus.NOT_FOUND, "NOTIFICATION-002", "등록되지 않은 기기입니다"),
    NOTIFICATION_NOT_FOUND(HttpStatus.NOT_FOUND, "NOTIFICATION-003", "알림을 찾을 수 없습니다");

    private final HttpStatus status;
    private final String code;
    private final String message;

    NotificationErrorCode(HttpStatus status, String code, String message) {
        this.status = status;
        this.code = code;
        this.message = message;
    }
}
