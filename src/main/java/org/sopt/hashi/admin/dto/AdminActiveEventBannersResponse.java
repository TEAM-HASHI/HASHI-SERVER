package org.sopt.hashi.admin.dto;

import java.util.List;
import org.sopt.hashi.support.EventBannerInfo;

/** 순서 변경이 반영된 활성 배너 전체(최대 5개). 배열 순서가 노출 순서다. */
public record AdminActiveEventBannersResponse(List<AdminEventBannerResponse> banners) {
    public static AdminActiveEventBannersResponse from(List<EventBannerInfo> banners) {
        return new AdminActiveEventBannersResponse(banners.stream().map(AdminEventBannerResponse::from).toList());
    }
}
