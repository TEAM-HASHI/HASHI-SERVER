package org.sopt.hashi.auth.internal.app;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.sopt.hashi.auth.code.AuthErrorCode;
import org.sopt.hashi.auth.code.AuthSuccessCode;
import org.sopt.hashi.auth.internal.token.StoreReviewLoginAttempts;
import org.sopt.hashi.shared.response.SuccessResponse;
import org.sopt.hashi.shared.swagger.ApiException;
import org.sopt.hashi.shared.swagger.ApiSuccess;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@RestController
@ConditionalOnProperty(name = "hashi.auth.review.enabled", havingValue = "true")
class StoreReviewController {
    private final StoreReviewLogin login;
    private final StoreReviewLoginAttempts attempts;

    StoreReviewController(StoreReviewLogin login, StoreReviewLoginAttempts attempts) {
        this.login = login;
        this.attempts = attempts;
    }

    /** 심사 전용 계정으로 가입이 완료된 앱 세션을 발급한다. */
    @ApiSuccess(value = AuthSuccessCode.class, codes = {"REVIEW_LOGIN_SUCCESS"})
    @ApiException(value = AuthErrorCode.class, codes = {"INVALID_CREDENTIALS", "REVIEW_LOGIN_RATE_LIMITED",
            "APP_AUTH_UNAVAILABLE", "SESSION_LIMIT_EXCEEDED", "SESSION_WRITE_FENCED"})
    @PostMapping(value = "/api/v1/auth/app/review/login", consumes = MediaType.APPLICATION_JSON_VALUE)
    public SuccessResponse<AppAuthService.AppLoginResponse> login(@Valid @RequestBody ReviewLoginRequest body,
                                                                  HttpServletRequest request) {
        attempts.check(request.getRemoteAddr());
        return SuccessResponse.of(AuthSuccessCode.REVIEW_LOGIN_SUCCESS, login.login(body.loginId(), body.password()));
    }

    public record ReviewLoginRequest(@NotBlank @Size(max = 64) String loginId,
                                     @NotBlank @Size(max = 72) String password) {
        @Override public String toString() { return "ReviewLoginRequest[redacted]"; }
    }
}
