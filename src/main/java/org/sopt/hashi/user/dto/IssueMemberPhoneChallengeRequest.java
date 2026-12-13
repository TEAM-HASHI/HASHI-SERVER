package org.sopt.hashi.user.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Pattern;

/** 본문이나 phone이 없으면 프로필에 저장된 번호를, 저장된 번호와 다른 phone을 보내면 변경할 새 번호를 인증한다. */
public record IssueMemberPhoneChallengeRequest(
        @Schema(description = "인증할 번호(선택). 생략하면 저장된 번호, 저장된 번호와 다르면 변경할 새 번호로 발급한다",
                example = "01078757856")
        @Pattern(regexp = "010[0-9]{8}", message = "휴대폰 번호는 010으로 시작하는 숫자 11자리로 입력해 주세요") String phone) {}
