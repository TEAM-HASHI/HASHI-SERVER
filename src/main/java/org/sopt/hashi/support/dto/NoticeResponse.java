package org.sopt.hashi.support.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;
import org.sopt.hashi.media.MediaImage;
import org.sopt.hashi.support.NoticeBlock;
import org.sopt.hashi.support.NoticeInfo;
import org.sopt.hashi.support.NoticeType;

public record NoticeResponse(Long noticeId,
        @Schema(description = "공지 유형. NOTICE(공지), EVENT(이벤트), UPDATE(업데이트)") NoticeType type,
        String title, List<NoticeBlock> body,
        String status, LocalDateTime publishedAt, LocalDateTime lastModifiedAt,
        List<Attachment> images) {
    public static NoticeResponse from(NoticeInfo info) {
        return new NoticeResponse(info.noticeId(), info.type(), info.title(), info.body(), info.status(),
                info.publishedAt(), info.lastModifiedAt(), info.images().stream()
                        .map(image -> new Attachment(image.assetId(), image.image())).toList());
    }

    public record Attachment(UUID assetId, MediaImage image) {}
}
