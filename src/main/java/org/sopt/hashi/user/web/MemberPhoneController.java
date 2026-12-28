package org.sopt.hashi.user.web;

import io.swagger.v3.oas.annotations.Operation;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.util.List;
import org.sopt.hashi.shared.error.CommonSuccessCode;
import org.sopt.hashi.shared.response.SuccessResponse;
import org.sopt.hashi.shared.swagger.ApiException;
import org.sopt.hashi.user.code.UserErrorCode;
import org.sopt.hashi.user.dto.ConfirmMemberPhoneRequest;
import org.sopt.hashi.user.dto.IssueMemberPhoneChallengeRequest;
import org.sopt.hashi.user.dto.SignupPhoneChallengeResponse;
import org.sopt.hashi.user.dto.SignupPhoneConfirmationResponse;
import org.sopt.hashi.user.service.MemberPhoneService;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.web.HttpMediaTypeNotSupportedException;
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

    @PostMapping(value = "/challenges", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Operation(summary = "내 프로필 연락처 인증 문자 발급",
            description = "본문이 없으면 저장된 번호를 인증한다. 저장된 번호와 다른 phone을 보내면 변경할 새 번호의 인증을 발급하며, "
                    + "프로필 번호는 인증을 마치고 내 정보 수정으로 저장할 때 바뀐다.")
    @ApiException(value = UserErrorCode.class, codes = {"NOT_FOUND", "DUPLICATE_MEMBER_PHONE", "UNSUPPORTED_MEMBER_PHONE", "PHONE_PROOF_LIMIT", "PHONE_PROOF_UNAVAILABLE"})
    public SuccessResponse<SignupPhoneChallengeResponse> issue(
            @Valid @RequestBody(required = false) IssueMemberPhoneChallengeRequest request) {
        return SuccessResponse.of(CommonSuccessCode.OK, phone.issue(request == null ? null : request.phone()));
    }

    /**
     * 본문을 읽지 않던 이전 계약을 유지한다. Content-Type이 없거나 JSON이 아닌 본문 없는 호출은 저장된 번호로 발급한다.
     * 본문을 받는 매핑 하나만 두면 이런 호출이 415로 거절된다. 본문이 있으면 새 번호를 보내려던 요청일 수 있으므로
     * 저장된 번호로 발급하지 않고 415로 거절한다.
     */
    @PostMapping(value = "/challenges", consumes = "!" + MediaType.APPLICATION_JSON_VALUE)
    @Operation(hidden = true)
    public SuccessResponse<SignupPhoneChallengeResponse> issueForStoredPhone(HttpServletRequest request)
            throws HttpMediaTypeNotSupportedException {
        if (request.getContentLengthLong() > 0 || request.getHeader(HttpHeaders.TRANSFER_ENCODING) != null) {
            throw new HttpMediaTypeNotSupportedException(
                    request.getContentType() == null ? null : MediaType.parseMediaType(request.getContentType()),
                    List.of(MediaType.APPLICATION_JSON));
        }
        return SuccessResponse.of(CommonSuccessCode.OK, phone.issue(null));
    }

    @PostMapping("/confirm")
    @Operation(summary = "내 프로필 연락처 인증 확인",
            description = "새 번호를 인증할 때는 발급에 사용한 phone을 함께 보낸다. 새 번호는 verified가 true여도 저장 전까지 프로필에 반영되지 않는다.")
    @ApiException(value = UserErrorCode.class, codes = {"NOT_FOUND", "UNSUPPORTED_MEMBER_PHONE", "PHONE_PROOF_REQUIRED", "PHONE_PROOF_LIMIT", "PHONE_PROOF_UNAVAILABLE"})
    public SuccessResponse<SignupPhoneConfirmationResponse> confirm(@Valid @RequestBody ConfirmMemberPhoneRequest request) {
        return SuccessResponse.of(CommonSuccessCode.OK, new SignupPhoneConfirmationResponse(phone.confirm(request.challengeId(), request.phone())));
    }
}
