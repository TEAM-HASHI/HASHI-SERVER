package org.sopt.hashi.admin.dto;

import java.util.List;
import org.sopt.hashi.support.EventBannerInfo;
import org.springframework.data.domain.Page;

public record AdminEventBannerListResponse(List<AdminEventBannerResponse> banners,
        int page, int size, long totalCount, int totalPages) {
    public static AdminEventBannerListResponse from(Page<EventBannerInfo> banners) {
        return new AdminEventBannerListResponse(banners.getContent().stream().map(AdminEventBannerResponse::from).toList(),
                banners.getNumber(), banners.getSize(), banners.getTotalElements(), banners.getTotalPages());
    }
}
