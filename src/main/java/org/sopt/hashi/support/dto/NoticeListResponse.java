package org.sopt.hashi.support.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import java.time.LocalDateTime;
import java.util.List;
import org.sopt.hashi.support.NoticeType;

public record NoticeListResponse(List<Item> notices, String nextCursor, boolean hasNext) {
    public record Item(
            Long noticeId,
            @Schema(description = "공지 유형. NOTICE(공지), EVENT(이벤트), UPDATE(업데이트)") NoticeType type,
            String title,
            LocalDateTime lastModifiedAt,
            @Schema(description = "로그인 회원이 이 공지의 상세를 본 적이 있는지. 비로그인 조회는 항상 false입니다.")
            boolean read) {}
}
