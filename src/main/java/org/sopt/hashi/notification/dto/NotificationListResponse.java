package org.sopt.hashi.notification.dto;

import java.util.List;

/**
 * 소식 알림 목록(최신순 커서 페이지네이션). nextCursor는 다음 페이지 요청에 그대로 넘기고,
 * hasNext가 false면 마지막 페이지라 nextCursor는 null이다.
 */
public record NotificationListResponse(List<NotificationResponse> notifications, Long nextCursor,
                                       boolean hasNext) {
}
