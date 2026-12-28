package org.sopt.hashi.admin.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import java.time.LocalDateTime;
import java.util.UUID;
import org.sopt.hashi.media.MediaImage;
import org.sopt.hashi.support.EventBannerInfo;

public record AdminEventBannerResponse(Long bannerId, UUID imageAssetId,
        @Schema(nullable = true) String imageUrl, @Schema(nullable = true) MediaImage image,
        @Schema(description = "이동 주소. 없으면 null입니다.", nullable = true) String linkUrl,
        boolean active,
        @Schema(description = "활성 배너의 노출 순서(1부터). 비활성이면 null입니다.", nullable = true) Integer displayOrder,
        LocalDateTime createdAt, LocalDateTime updatedAt) {
    public static AdminEventBannerResponse from(EventBannerInfo info) {
        return new AdminEventBannerResponse(info.bannerId(), info.imageAssetId(), info.imageUrl(), info.image(),
                info.linkUrl(), info.active(), info.displayOrder(), info.createdAt(), info.updatedAt());
    }
}
