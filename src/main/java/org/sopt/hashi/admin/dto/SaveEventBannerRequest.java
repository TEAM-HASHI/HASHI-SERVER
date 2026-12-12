package org.sopt.hashi.admin.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.UUID;
import org.sopt.hashi.support.EventBannerCommand;

/** 배너 저장 입력. 이동 주소의 형식 검증은 support가 소유한다. */
public record SaveEventBannerRequest(
        @Schema(description = "media 업로드 API에서 purpose NOTICE로 발급받아 READY가 된 이미지 ID")
        @NotNull(message = "이미지는 필수입니다") UUID imageAssetId,
        @Schema(description = "선택 시 이동할 http(s) 주소. 생략하거나 비우면 이동하지 않는 배너가 됩니다.", nullable = true)
        @Size(max = 2000, message = "이동 주소는 2000자 이하여야 합니다") String linkUrl) {
    public EventBannerCommand toCommand() { return new EventBannerCommand(imageAssetId, linkUrl); }
}
