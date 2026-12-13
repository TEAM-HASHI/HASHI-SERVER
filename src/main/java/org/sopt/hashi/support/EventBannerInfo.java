package org.sopt.hashi.support;

import java.time.LocalDateTime;
import java.util.UUID;
import org.sopt.hashi.media.MediaImage;

/**
 * 공개된 포트 결과. entity를 노출하지 않는다.
 * imageUrl은 이미지가 READY일 때만 있고, displayOrder는 활성 배너에만 있다(1부터).
 */
public record EventBannerInfo(Long bannerId, UUID imageAssetId, String imageUrl, MediaImage image, String linkUrl,
        boolean active, Integer displayOrder, LocalDateTime createdAt, LocalDateTime updatedAt) {
}
