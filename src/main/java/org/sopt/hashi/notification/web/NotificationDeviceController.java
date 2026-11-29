package org.sopt.hashi.notification.web;

import jakarta.validation.Valid;
import org.sopt.hashi.notification.code.NotificationErrorCode;
import org.sopt.hashi.notification.dto.NotificationSettingsResponse;
import org.sopt.hashi.notification.dto.RegisterNotificationDeviceRequest;
import org.sopt.hashi.notification.dto.UpdateNotificationSettingsRequest;
import org.sopt.hashi.notification.service.NotificationDeviceService;
import org.sopt.hashi.shared.error.CommonErrorCode;
import org.sopt.hashi.shared.error.CommonSuccessCode;
import org.sopt.hashi.shared.response.SuccessResponse;
import org.sopt.hashi.shared.swagger.ApiException;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 기기별 알림 수신 설정 API. 비로그인 사용자도 호출할 수 있으며, 요청한 기기는 {@code X-Installation-Id} 헤더의
 * 설치 ID(앱 최초 실행 시 생성한 UUID)로 식별한다.
 */
@RestController
@RequestMapping("/api/v1/notification-devices/me")
public class NotificationDeviceController {

    /** 요청한 기기의 설치 ID를 담는 헤더. 누락·형식 오류는 서비스가 도메인 에러로 거부한다. */
    static final String INSTALLATION_ID_HEADER = "X-Installation-Id";

    private final NotificationDeviceService deviceService;

    public NotificationDeviceController(NotificationDeviceService deviceService) {
        this.deviceService = deviceService;
    }

    /**
     * 기기 등록·갱신 — 앱 실행·로그인·푸시 토큰 변경 때 호출한다. 처음 등록하면 전체 알림 ON, 광고성 동의 OFF이고
     * 로그인 상태면 기기를 현재 사용자에 연결한다. 연결은 로그아웃 요청에 같은 헤더를 보내면 끊긴다.
     */
    @ApiException(value = NotificationErrorCode.class, codes = {"INVALID_INSTALLATION_ID"})
    @ApiException(value = CommonErrorCode.class, codes = {"INVALID_INPUT"})
    @PutMapping
    public SuccessResponse<NotificationSettingsResponse> register(
            @RequestHeader(value = INSTALLATION_ID_HEADER, required = false) String installationId,
            @Valid @RequestBody RegisterNotificationDeviceRequest request) {
        return SuccessResponse.of(CommonSuccessCode.OK, deviceService.register(installationId, request));
    }

    /** 이 기기의 알림 설정 조회. */
    @ApiException(value = NotificationErrorCode.class, codes = {"INVALID_INSTALLATION_ID", "DEVICE_NOT_FOUND"})
    @GetMapping("/settings")
    public SuccessResponse<NotificationSettingsResponse> getSettings(
            @RequestHeader(value = INSTALLATION_ID_HEADER, required = false) String installationId) {
        return SuccessResponse.of(CommonSuccessCode.OK, deviceService.getSettings(installationId));
    }

    /** 이 기기의 알림 설정 변경 — 전체 알림과 광고성 수신 동의를 요청 값으로 맞춘다. */
    @ApiException(value = NotificationErrorCode.class, codes = {"INVALID_INSTALLATION_ID", "DEVICE_NOT_FOUND"})
    @ApiException(value = CommonErrorCode.class, codes = {"INVALID_INPUT"})
    @PutMapping("/settings")
    public SuccessResponse<NotificationSettingsResponse> updateSettings(
            @RequestHeader(value = INSTALLATION_ID_HEADER, required = false) String installationId,
            @Valid @RequestBody UpdateNotificationSettingsRequest request) {
        return SuccessResponse.of(CommonSuccessCode.OK, deviceService.updateSettings(installationId, request));
    }
}
