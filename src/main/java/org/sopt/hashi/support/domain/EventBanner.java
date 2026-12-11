package org.sopt.hashi.support.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.util.Objects;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import org.sopt.hashi.BaseTimeEntity;

/** 마이페이지 이벤트 배너. 노출 순서가 있으면 활성, 없으면 비활성이다. */
@Getter
@Entity
@Table(name = "support_event_banner")
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class EventBanner extends BaseTimeEntity {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @JdbcTypeCode(SqlTypes.CHAR)
    @Column(name = "image_asset_id", length = 36, nullable = false)
    private UUID imageAssetId;

    /** 선택 시 이동할 주소. 없으면 앱은 이동하지 않는다. */
    @Column(name = "link_url", length = EventBannerLink.MAX_LENGTH)
    private String linkUrl;

    /** 활성 배너의 노출 순서(1부터). 비활성이면 null이다. */
    @Column(name = "display_order")
    private Integer displayOrder;

    /** 새 배너는 비활성으로 등록한다. 노출은 활성화로 따로 정한다. */
    public EventBanner(UUID imageAssetId, EventBannerLink link) {
        this.imageAssetId = Objects.requireNonNull(imageAssetId, "imageAssetId must not be null");
        this.linkUrl = Objects.requireNonNull(link, "link must not be null").url();
    }

    public void change(UUID imageAssetId, EventBannerLink link) {
        this.imageAssetId = Objects.requireNonNull(imageAssetId, "imageAssetId must not be null");
        this.linkUrl = Objects.requireNonNull(link, "link must not be null").url();
    }

    public boolean isActive() {
        return displayOrder != null;
    }

    /** 편성이 정한 노출 순서를 반영한다. 순서가 없으면(null) 비활성이 된다. */
    public void applyDisplayOrder(Integer order) {
        if (order != null && (order < 1 || order > EventBannerLineup.MAX_ACTIVE)) {
            throw new IllegalArgumentException("display order out of range: " + order);
        }
        this.displayOrder = order;
    }
}
