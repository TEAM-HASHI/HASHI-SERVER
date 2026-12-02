package org.sopt.hashi.user.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import java.util.UUID;

@Schema(name = "Confirm")
public record ConfirmSignupPhoneRequest(
        @NotNull(message = "휴대폰 번호를 입력해 주세요")
        @Pattern(regexp = "010[0-9]{8}", message = "휴대폰 번호는 010으로 시작하는 숫자 11자리로 입력해 주세요") String phone,
        @NotNull(message = "인증 요청 ID를 입력해 주세요") UUID challengeId) {}
