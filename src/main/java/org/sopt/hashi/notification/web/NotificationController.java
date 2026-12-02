package org.sopt.hashi.notification.web;

import jakarta.validation.constraints.Positive;
import org.sopt.hashi.notification.code.NotificationErrorCode;
import org.sopt.hashi.notification.dto.NotificationListResponse;
import org.sopt.hashi.notification.dto.NotificationUnreadResponse;
import org.sopt.hashi.notification.service.NotificationService;
import org.sopt.hashi.shared.error.CommonErrorCode;
import org.sopt.hashi.shared.error.CommonSuccessCode;
import org.sopt.hashi.shared.response.SuccessResponse;
import org.sopt.hashi.shared.swagger.ApiException;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 소식 알림함 API — 로그인 회원 전용. 비로그인 사용자에게는 클라이언트가 로그인 유도 화면을 보여준다.
 */
@Validated
@RestController
@RequestMapping("/api/v1/notifications")
public class NotificationController {

    private final NotificationService notificationService;

    public NotificationController(NotificationService notificationService) {
        this.notificationService = notificationService;
    }

    /** 소식 알림 목록 조회 — 최신순 커서 페이지네이션(기본 10개). 목록을 조회해도 읽음 처리하지 않는다. */
    @GetMapping
    public SuccessResponse<NotificationListResponse> getNotifications(
            @RequestParam(required = false) Long cursor,
            @RequestParam(required = false) Integer size) {
        return SuccessResponse.of(CommonSuccessCode.OK, notificationService.getNotifications(cursor, size));
    }

    /** 읽지 않은 소식 알림 존재 여부 조회 — 홈 알림 아이콘의 빨간 점 표시에 쓴다. */
    @GetMapping("/unread")
    public SuccessResponse<NotificationUnreadResponse> getUnreadStatus() {
        return SuccessResponse.of(CommonSuccessCode.OK, notificationService.getUnreadStatus());
    }

    /**
     * 소식 알림 읽음 처리 — 알림함에서 알림을 선택하거나 푸시를 눌러 연결된 화면으로 이동할 때 호출한다.
     * 이미 읽은 알림에 다시 호출해도 성공한다.
     */
    @ApiException(value = NotificationErrorCode.class, codes = {"NOTIFICATION_NOT_FOUND"})
    @ApiException(value = CommonErrorCode.class, codes = {"INVALID_INPUT"})
    @PostMapping("/{notificationId}/read")
        public SuccessResponse<Void> read(@Positive @PathVariable Long notificationId) {
        notificationService.read(notificationId);
        return SuccessResponse.of(CommonSuccessCode.OK);
    }
}
