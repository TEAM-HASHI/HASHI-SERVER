package org.sopt.hashi.user.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

@Schema(name = "Code")
public record ValidateFriendInviteCodeRequest(
        @NotBlank(message = "초대 코드를 입력해 주세요")
        @Size(max = 10, message = "초대 코드는 10자 이하로 입력해 주세요") String inviteCode) {}
