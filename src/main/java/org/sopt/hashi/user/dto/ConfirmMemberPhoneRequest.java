package org.sopt.hashi.user.dto;

import jakarta.validation.constraints.NotNull;
import java.util.UUID;

public record ConfirmMemberPhoneRequest(@NotNull(message = "인증 요청 ID를 입력해주세요") UUID challengeId) {}
