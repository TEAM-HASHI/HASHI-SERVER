package org.sopt.hashi.support;

import java.util.List;
import java.util.UUID;

/**
 * 관리자 저장 명령. 수정은 전체 교체이며 imageAssetIds 순서가 표시 순서다.
 * type이 null이면 등록은 공지 유형으로, 수정은 기존 유형을 유지한다.
 */
public record NoticeCommand(NoticeType type, String title, List<NoticeBlock> body, List<UUID> imageAssetIds) {

    /** 유형을 지정하지 않는 저장 명령. */
    public NoticeCommand(String title, List<NoticeBlock> body, List<UUID> imageAssetIds) {
        this(null, title, body, imageAssetIds);
    }
}
