package org.sopt.hashi.admin.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.UUID;
import org.sopt.hashi.support.NoticeBlock;
import org.sopt.hashi.support.NoticeCommand;
import org.sopt.hashi.support.NoticeType;

/** 전체 저장 입력. 상세 서식·중복 이미지 검증은 support가 소유한다. */
public record SaveNoticeRequest(
        @Schema(description = "공지 유형. NOTICE(공지), EVENT(이벤트), UPDATE(업데이트). 생략하면 등록은 NOTICE, 수정은 기존 유형을 유지합니다.",
                nullable = true)
        NoticeType type,
        @NotBlank(message = "제목은 필수입니다")
        @Size(max = 100, message = "제목은 100자 이하여야 합니다") String title,
        @NotEmpty(message = "본문은 필수입니다") List<NoticeBlock> body,
        @NotNull(message = "이미지 목록은 필수입니다")
        @Size(max = 10, message = "이미지는 10개 이하여야 합니다")
        List<@NotNull(message = "이미지 ID는 비어 있을 수 없습니다") UUID> imageAssetIds) {
    public NoticeCommand toCommand() { return new NoticeCommand(type, title, body, imageAssetIds); }
}
