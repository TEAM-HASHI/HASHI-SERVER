package org.sopt.hashi.notification.internal.push;

/**
 * 푸시를 어느 기기에도 전달하지 못해 다시 시도해야 하는 실패. 발송 요청은 미완료로 남아 재제출된다.
 */
public class PushDeliveryException extends RuntimeException {

    public PushDeliveryException(String message, Throwable cause) {
        super(message, cause);
    }

    public PushDeliveryException(String message) {
        super(message);
    }
}
