package org.sopt.hashi.notification.dto;

/**
 * 읽지 않은 소식 알림 존재 여부 — 홈 알림 아이콘의 빨간 점 표시에 쓴다.
 */
public record NotificationUnreadResponse(boolean hasUnread) {
}
