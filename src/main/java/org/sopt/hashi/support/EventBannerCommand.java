package org.sopt.hashi.support;

import java.util.Objects;
import java.util.UUID;

/** 관리자 배너 저장 명령. linkUrl이 없거나 공백이면 이동 주소 없는 배너로 저장한다. */
public record EventBannerCommand(UUID imageAssetId, String linkUrl) {

    public EventBannerCommand {
        Objects.requireNonNull(imageAssetId, "imageAssetId must not be null");
    }
}
