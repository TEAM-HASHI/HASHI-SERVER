package org.sopt.hashi.notification.internal.event;

/**
 * 저장한 소식 알림의 푸시 발송 요청. 알림을 만든 트랜잭션이 커밋된 뒤 발송기가 받아 처리한다.
 *
 * <p>제목·본문 같은 알림 내용은 싣지 않는다 — 이벤트는 Event Publication Registry에 저장되므로 ID만 넘기고
 * 발송기가 알림을 다시 읽는다.
 */
public record NotificationPushRequestedEvent(Long notificationId) {
}
