package org.sopt.hashi.user.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import java.util.UUID;

/** phone은 발급할 때 보낸 값과 같게 보낸다. 생략하면 프로필에 저장된 번호의 인증을 확인한다. */
public record ConfirmMemberPhoneRequest(
        @NotNull(message = "인증 요청 ID를 입력해주세요") UUID challengeId,
        @Schema(description = "발급할 때 보낸 번호(선택). 새 번호를 인증할 때는 반드시 보낸다", example = "01078757856")
        @Pattern(regexp = "010[0-9]{8}", message = "휴대폰 번호는 010으로 시작하는 숫자 11자리로 입력해 주세요") String phone) {}
