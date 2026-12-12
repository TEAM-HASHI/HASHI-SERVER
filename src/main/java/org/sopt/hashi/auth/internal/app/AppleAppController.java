package org.sopt.hashi.auth.internal.app;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.sopt.hashi.auth.code.AuthErrorCode;
import org.sopt.hashi.auth.code.AuthSuccessCode;
import org.sopt.hashi.auth.internal.account.AuthProvider;
import org.sopt.hashi.auth.internal.apple.AppleProviderClient;
import org.sopt.hashi.shared.error.CommonErrorCode;
import org.sopt.hashi.shared.response.SuccessResponse;
import org.sopt.hashi.shared.swagger.ApiException;
import org.sopt.hashi.shared.swagger.ApiSuccess;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@RestController
@ConditionalOnProperty(name = "apple.enabled", havingValue = "true")
class AppleAppController {
    private final AppleProviderClient apple;
    private final AppAuthService service;

    AppleAppController(AppleProviderClient apple, AppAuthService service) {
        this.apple = apple;
        this.service = service;
    }

    /** Apple 인증 코드로 앱 로그인을 진행한다. 미가입자에게는 가입 전용 Bearer 토큰을 발급한다. */
    @ApiException(value = CommonErrorCode.class, codes = {"INVALID_INPUT"})
    @ApiException(value = AuthErrorCode.class, codes = {"APPLE_AUTH_FAILED", "APPLE_SERVER_ERROR",
            "APPLE_AUTH_UNAVAILABLE", "APP_AUTH_UNAVAILABLE", "SESSION_LIMIT_EXCEEDED", "INVALID_TOKEN"})
    @ApiSuccess(value = AuthSuccessCode.class, codes = {"APPLE_LOGIN_SUCCESS", "ONBOARDING_REQUIRED"})
    @PostMapping(value = "/api/v1/auth/app/apple/login", consumes = MediaType.APPLICATION_JSON_VALUE)
    public SuccessResponse<AppAuthService.AppLoginResponse> login(@Valid @RequestBody AppleLoginRequest request) {
        String subject = apple.exchange(request.authorizationCode());
        var result = service.loginVerifiedAccount(AuthProvider.APPLE, subject);
        return SuccessResponse.of(result.registered() ? AuthSuccessCode.APPLE_LOGIN_SUCCESS
                : AuthSuccessCode.ONBOARDING_REQUIRED, result);
    }

    public record AppleLoginRequest(@NotBlank @Size(max = 4096) String authorizationCode) {
        @Override public String toString() { return "AppleLoginRequest[redacted]"; }
    }
}
