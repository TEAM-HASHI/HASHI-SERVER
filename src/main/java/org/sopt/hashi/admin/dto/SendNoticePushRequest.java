package org.sopt.hashi.admin.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.sopt.hashi.support.NoticePushCommand;

/** 공지 푸시 발송 입력. 푸시 제목은 공지 제목을 그대로 쓴다. */
public record SendNoticePushRequest(
        @Schema(description = "푸시 본문", example = "12월 연말 이벤트가 시작됐어요. 지금 확인해 보세요.")
        @NotBlank(message = "푸시 본문은 필수입니다")
        @Size(max = 200, message = "푸시 본문은 200자 이하여야 합니다") String body,
        @Schema(description = "광고성 정보 여부. true면 광고성 정보 수신에 동의한 기기에만 보냅니다.")
        @NotNull(message = "광고성 여부는 필수입니다") Boolean advertising) {

    public NoticePushCommand toCommand() {
        return new NoticePushCommand(body, advertising);
    }
}
