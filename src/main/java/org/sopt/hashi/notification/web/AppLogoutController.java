package org.sopt.hashi.notification.web;

import io.swagger.v3.oas.annotations.Operation;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.sopt.hashi.auth.code.AuthErrorCode;
import org.sopt.hashi.auth.code.AuthSuccessCode;
import org.sopt.hashi.notification.service.NotificationDeviceService;
import org.sopt.hashi.shared.response.SuccessResponse;
import org.sopt.hashi.shared.swagger.ApiException;
import org.sopt.hashi.shared.swagger.ApiSuccess;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class AppLogoutController {

    private final NotificationDeviceService devices;

    public AppLogoutController(NotificationDeviceService devices) {
        this.devices = devices;
    }

    @Operation(operationId = "logout_1", summary = "앱과 연결된 WebView 세션 폐기",
            description = "설치 ID를 보내면 세션이 종료된 뒤에도 해당 기기의 회원 연결을 해제합니다.")
    @ApiException(value = AuthErrorCode.class, codes = {
        "INVALID_TOKEN", "EXPIRED_TOKEN", "REFRESH_TOKEN_NOT_FOUND", "TOKEN_REUSE_DETECTED", "SESSION_WRITE_FENCED"
    })
    @ApiSuccess(value = AuthSuccessCode.class, codes = {"LOGOUT_SUCCESS"})
    @PostMapping(value = "/api/v1/auth/app/logout", consumes = MediaType.APPLICATION_JSON_VALUE)
    public SuccessResponse<Void> logout(
            @RequestHeader(value = NotificationDeviceController.INSTALLATION_ID_HEADER, required = false) String installationId,
            @Valid @RequestBody AppLogoutRequest request) {
        devices.logoutApp(request.refreshToken(), installationId);
        return SuccessResponse.of(AuthSuccessCode.LOGOUT_SUCCESS);
    }

    public record AppLogoutRequest(@NotBlank @Size(max = 4096) String refreshToken) {
        @Override public String toString() { return "AppLogoutRequest[redacted]"; }
    }
}
