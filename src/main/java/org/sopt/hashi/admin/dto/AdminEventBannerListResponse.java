package org.sopt.hashi.admin.dto;

import java.util.List;
import org.sopt.hashi.support.EventBannerInfo;

public record AdminEventBannerListResponse(List<AdminEventBannerResponse> banners) {
    public static AdminEventBannerListResponse from(List<EventBannerInfo> banners) {
        return new AdminEventBannerListResponse(banners.stream().map(AdminEventBannerResponse::from).toList());
    }
}
