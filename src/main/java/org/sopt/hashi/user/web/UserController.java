package org.sopt.hashi.user.web;

import jakarta.validation.Valid;
import jakarta.servlet.http.HttpServletResponse;
import org.sopt.hashi.auth.OnboardingSessions;
import org.sopt.hashi.shared.swagger.ApiErrorResponse;
import org.sopt.hashi.shared.error.CommonErrorCode;
import org.sopt.hashi.shared.error.CommonSuccessCode;
import org.sopt.hashi.shared.response.SuccessResponse;
import org.sopt.hashi.shared.swagger.ApiException;
import org.sopt.hashi.shared.swagger.ApiSuccess;
import org.sopt.hashi.user.code.UserErrorCode;
import org.sopt.hashi.user.code.UserSuccessCode;
import org.sopt.hashi.user.dto.CheckProfileAvailabilityRequest;
import org.sopt.hashi.user.dto.CompleteOnboardingRequest;
import org.sopt.hashi.user.dto.MyInfoResponse;
import org.sopt.hashi.user.dto.OnboardingResponse;
import org.sopt.hashi.user.dto.ProfileAvailabilityResponse;
import org.sopt.hashi.user.dto.ProfileSummaryResponse;
import org.sopt.hashi.user.dto.UpdateMyInfoRequest;
import org.sopt.hashi.user.service.OnboardingService;
import org.sopt.hashi.user.service.UserProfileService;
import org.sopt.hashi.user.service.UserWithdrawalService;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** 회원 온보딩·프로필·탈퇴 API. */
@RestController
@RequestMapping("/api/v1/users")
public class UserController {

    private final OnboardingSessions onboardingSessions;
    private final OnboardingService onboardingService;
    private final UserProfileService userProfileService;
    private final UserWithdrawalService userWithdrawalService;

    public UserController(OnboardingService onboardingService,
                          UserProfileService userProfileService,
                          UserWithdrawalService userWithdrawalService, OnboardingSessions onboardingSessions) {
        this.onboardingSessions = onboardingSessions;
        this.onboardingService = onboardingService;
        this.userProfileService = userProfileService;
        this.userWithdrawalService = userWithdrawalService;
    }

    /** 온보딩(가입 완료) — 로그인 시 받은 signup_token 쿠키(또는 온보딩 토큰)로 인증. 성공 시 정식 JWT가 응답에 실려 즉시 로그인 상태가 된다. */
    @ApiException(value = CommonErrorCode.class, codes = {"INVALID_INPUT", "UNAUTHORIZED", "FORBIDDEN"})
    @ApiException(value = UserErrorCode.class,
            codes = {"DUPLICATE_NICKNAME", "RESERVED_NICKNAME", "DUPLICATE_EMAIL", "DUPLICATE_PHONE", "DUPLICATE_USER_INFO", "INVALID_INVITE_CODE", "PHONE_PROOF_REQUIRED", "PHONE_PROOF_UNAVAILABLE", "INVITE_REWARD_UNAVAILABLE"})
    @ApiErrorResponse(status = HttpStatus.NOT_FOUND, code = "MEDIA-001",
            message = "이미지 자산을 찾을 수 없습니다")
    @ApiErrorResponse(status = HttpStatus.FORBIDDEN, code = "MEDIA-002",
            message = "해당 용도의 이미지를 업로드할 권한이 없습니다")
    @ApiErrorResponse(status = HttpStatus.CONFLICT, code = "MEDIA-006",
            message = "현재 이미지 상태에서는 요청을 처리할 수 없습니다")
    @ApiErrorResponse(status = HttpStatus.CONFLICT, code = "MEDIA-007",
            message = "이미 사용 중이거나 사용이 끝난 이미지입니다")
    @ApiSuccess(value = UserSuccessCode.class, codes = {"ONBOARDING_COMPLETED"})
    @ResponseStatus(HttpStatus.CREATED)
    @PostMapping("/onboarding")
    public SuccessResponse<OnboardingResponse> completeOnboarding(
            @Valid @RequestBody CompleteOnboardingRequest request, HttpServletResponse response) {
        long userId = onboardingService.completeOnboarding(request).userId();
        var tokens = onboardingSessions.complete(userId, response);
        return SuccessResponse.of(UserSuccessCode.ONBOARDING_COMPLETED, new OnboardingResponse(userId, tokens));
    }

    /**
     * 닉네임·연락처·이메일 사용 가능 여부 — 온보딩(임시 토큰)·내 정보 수정 화면이 필드별 입력 시점에 전달한 필드만 검사한다.
     * 중복이어도 200이며 필드별 available·message로 구분한다. 회원이 호출하면 본인 값은 사용 가능으로 본다.
     */
    @ApiException(value = CommonErrorCode.class, codes = {"INVALID_INPUT", "UNAUTHORIZED", "FORBIDDEN"})
    @PostMapping("/availability")
    public SuccessResponse<ProfileAvailabilityResponse> checkAvailability(
            @Valid @RequestBody CheckProfileAvailabilityRequest request) {
        return SuccessResponse.of(CommonSuccessCode.OK, userProfileService.checkAvailability(request));
    }

    /** 내 정보 조회 — 프로필 사진 미등록이면 profileImageUrl은 null. */
    @ApiException(value = CommonErrorCode.class, codes = {"UNAUTHORIZED", "FORBIDDEN"})
    @ApiException(value = UserErrorCode.class, codes = {"NOT_FOUND"})
    @GetMapping("/me")
    public SuccessResponse<MyInfoResponse> getMyInfo() {
        return SuccessResponse.of(CommonSuccessCode.OK, userProfileService.getMyInfo());
    }

    /** 프로필 요약 조회 — 닉네임과 프로필 사진 URL. */
    @ApiException(value = CommonErrorCode.class, codes = {"UNAUTHORIZED", "FORBIDDEN"})
    @ApiException(value = UserErrorCode.class, codes = {"NOT_FOUND"})
    @GetMapping("/me/profile-summary")
    public SuccessResponse<ProfileSummaryResponse> getMyProfileSummary() {
        return SuccessResponse.of(CommonSuccessCode.OK, userProfileService.getMyProfileSummary());
    }

    /**
     * 내 정보 부분 수정 — null 필드는 유지한다. 중복이면 필드별 409(USER-001·002·003), 필드를 특정할 수 없는 저장 경합은 USER-004.
     * 회원 번호 인증이 켜져 있으면 저장된 번호와 다른 번호는 인증을 마친 뒤에만 저장한다(미인증 USER-020, 010 형식이 아니면 USER-024).
     */
    @ApiException(value = CommonErrorCode.class, codes = {"INVALID_INPUT", "UNAUTHORIZED", "FORBIDDEN"})
    @ApiException(value = UserErrorCode.class,
            codes = {"NOT_FOUND", "DUPLICATE_NICKNAME", "RESERVED_NICKNAME", "DUPLICATE_EMAIL", "DUPLICATE_MEMBER_PHONE", "DUPLICATE_USER_INFO",
                    "PHONE_PROOF_REQUIRED", "UNSUPPORTED_MEMBER_PHONE"})
    @ApiErrorResponse(status = HttpStatus.NOT_FOUND, code = "MEDIA-001",
            message = "이미지 자산을 찾을 수 없습니다")
    @ApiErrorResponse(status = HttpStatus.FORBIDDEN, code = "MEDIA-002",
            message = "해당 용도의 이미지를 업로드할 권한이 없습니다")
    @ApiErrorResponse(status = HttpStatus.CONFLICT, code = "MEDIA-006",
            message = "현재 이미지 상태에서는 요청을 처리할 수 없습니다")
    @ApiErrorResponse(status = HttpStatus.CONFLICT, code = "MEDIA-007",
            message = "이미 사용 중이거나 사용이 끝난 이미지입니다")
    @ApiSuccess(value = UserSuccessCode.class, codes = {"PROFILE_UPDATED"})
    @PatchMapping("/me")
    public SuccessResponse<MyInfoResponse> updateMyInfo(@Valid @RequestBody UpdateMyInfoRequest request) {
        return SuccessResponse.of(UserSuccessCode.PROFILE_UPDATED, userProfileService.updateMyInfo(request));
    }

    /** 프로필 사진 삭제 — 기본 프로필로 되돌린다. 사진이 없어도 성공한다(멱등). */
    @ApiException(value = CommonErrorCode.class, codes = {"UNAUTHORIZED", "FORBIDDEN"})
    @ApiException(value = UserErrorCode.class, codes = {"NOT_FOUND"})
    @ApiErrorResponse(status = HttpStatus.NOT_FOUND, code = "MEDIA-001",
            message = "이미지 자산을 찾을 수 없습니다")
    @ApiErrorResponse(status = HttpStatus.CONFLICT, code = "MEDIA-006",
            message = "현재 이미지 상태에서는 요청을 처리할 수 없습니다")
    @ApiSuccess(value = UserSuccessCode.class, codes = {"PROFILE_IMAGE_DELETED"})
    @DeleteMapping("/me/profile-image")
    public SuccessResponse<Void> deleteProfileImage() {
        userProfileService.deleteProfileImage();
        return SuccessResponse.of(UserSuccessCode.PROFILE_IMAGE_DELETED, null);
    }

    /**
     * 회원 탈퇴 — 방문 완료·취소가 아닌 예약이 있으면 거절한다(RESERVATION-008). 성공 즉시 토큰이 차단되므로 클라이언트는
     * 보관한 토큰을 버리고 로그인 화면으로 보낸다. 리뷰는 남고 작성자는 익명 닉네임으로 보인다.
     */
    @ApiException(value = CommonErrorCode.class, codes = {"UNAUTHORIZED", "FORBIDDEN"})
    @ApiException(value = UserErrorCode.class, codes = {"NOT_FOUND"})
    @ApiErrorResponse(status = HttpStatus.CONFLICT, code = "RESERVATION-008",
            message = "방문 완료나 취소되지 않은 예약이 있어 탈퇴할 수 없습니다")
    @ApiErrorResponse(status = HttpStatus.CONFLICT, code = "MEDIA-006",
            message = "현재 이미지 상태에서는 요청을 처리할 수 없습니다")
    @ApiSuccess(value = UserSuccessCode.class, codes = {"WITHDRAWN"})
    @DeleteMapping("/me")
    public SuccessResponse<Void> withdraw() {
        userWithdrawalService.withdraw();
        return SuccessResponse.of(UserSuccessCode.WITHDRAWN);
    }
}
