package org.sopt.hashi.user.web;

import io.swagger.v3.oas.annotations.Operation;
import jakarta.validation.Valid;
import org.sopt.hashi.shared.error.CommonSuccessCode;
import org.sopt.hashi.shared.response.SuccessResponse;
import org.sopt.hashi.shared.swagger.ApiException;
import org.sopt.hashi.user.code.UserErrorCode;
import org.sopt.hashi.user.dto.ConfirmMemberPhoneRequest;
import org.sopt.hashi.user.dto.SignupPhoneChallengeResponse;
import org.sopt.hashi.user.dto.SignupPhoneConfirmationResponse;
import org.sopt.hashi.user.service.MemberPhoneService;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/users/me/phone")
public class MemberPhoneController {
    private final MemberPhoneService phone;

    public MemberPhoneController(MemberPhoneService phone) {
        this.phone = phone;
    }

    @PostMapping("/challenges")
    @Operation(summary = "내 프로필 연락처 인증 문자 발급")
    @ApiException(value = UserErrorCode.class, codes = {"NOT_FOUND", "UNSUPPORTED_MEMBER_PHONE", "PHONE_PROOF_LIMIT", "PHONE_PROOF_UNAVAILABLE"})
    public SuccessResponse<SignupPhoneChallengeResponse> issue() {
        return SuccessResponse.of(CommonSuccessCode.OK, phone.issue());
    }

    @PostMapping("/confirm")
    @Operation(summary = "내 프로필 연락처 인증 확인")
    @ApiException(value = UserErrorCode.class, codes = {"NOT_FOUND", "UNSUPPORTED_MEMBER_PHONE", "PHONE_PROOF_REQUIRED", "PHONE_PROOF_LIMIT", "PHONE_PROOF_UNAVAILABLE"})
    public SuccessResponse<SignupPhoneConfirmationResponse> confirm(@Valid @RequestBody ConfirmMemberPhoneRequest request) {
        return SuccessResponse.of(CommonSuccessCode.OK, new SignupPhoneConfirmationResponse(phone.confirm(request.challengeId())));
    }
}
