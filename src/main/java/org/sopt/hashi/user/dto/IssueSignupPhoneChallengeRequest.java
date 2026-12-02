package org.sopt.hashi.user.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;

@Schema(name = "Issue")
public record IssueSignupPhoneChallengeRequest(
        @NotNull(message = "휴대폰 번호를 입력해 주세요")
        @Pattern(regexp = "010[0-9]{8}", message = "휴대폰 번호는 010으로 시작하는 숫자 11자리로 입력해 주세요") String phone) {}
