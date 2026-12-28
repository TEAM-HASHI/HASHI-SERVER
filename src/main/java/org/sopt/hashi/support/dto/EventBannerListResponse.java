package org.sopt.hashi.support.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;
import org.sopt.hashi.media.MediaImage;
import org.sopt.hashi.support.EventBannerInfo;

/** 마이페이지에 노출할 활성 배너. 배열 순서가 노출 순서이며 최대 5개다. */
public record EventBannerListResponse(List<Item> banners) {

    public record Item(
            Long bannerId,
            @Schema(description = "기본 이미지 주소. 이미지가 준비되지 않았으면 null입니다.", nullable = true)
            String imageUrl,
            @Schema(description = "화면 크기에 맞는 이미지 후보. 원본 비율을 유지합니다.", nullable = true)
            MediaImage image,
            @Schema(description = "선택 시 이동할 http(s) 주소. null이면 이동하지 않습니다.", nullable = true)
            String linkUrl) {

        public static Item from(EventBannerInfo info) {
            return new Item(info.bannerId(), info.imageUrl(), info.image(), info.linkUrl());
        }
    }
}
