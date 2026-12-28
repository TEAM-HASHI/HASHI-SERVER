package org.sopt.hashi.support.domain;

import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.CollectionTable;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.OrderColumn;
import jakarta.persistence.Table;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import org.sopt.hashi.BaseTimeEntity;
import org.sopt.hashi.support.NoticeType;

@Getter
@Entity
@Table(name = "support_notice")
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Notice extends BaseTimeEntity {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, length = 100)
    private String title;

    /** 공지 유형(공지·이벤트·업데이트). 목록·상세에 표시한다. */
    @Enumerated(EnumType.STRING)
    @Column(name = "notice_type", nullable = false, length = 20)
    private NoticeType type;

    @Column(name = "body_json", nullable = false, columnDefinition = "MEDIUMTEXT")
    private String bodyJson;

    @Column(nullable = false)
    private boolean deleted;

    @Column(name = "published_at")
    private LocalDateTime publishedAt;

    @Column(name = "modified_after_publication_at")
    private LocalDateTime modifiedAfterPublicationAt;

    /**
     * 마지막 푸시 발송 요청 시각. 같은 공지의 재발송 간격을 지키는 데만 쓴다. 공지 내용이 아니라서 저장소의 조건부 갱신으로만
     * 바꾸고, 엔티티 저장으로는 쓰지 않는다(공지 수정 시각을 건드리지 않고 다른 수정이 이 값을 되돌리지 않게 한다).
     */
    @Column(name = "last_push_requested_at", insertable = false, updatable = false)
    private LocalDateTime lastPushRequestedAt;

    @org.hibernate.annotations.BatchSize(size = 50)
    @ElementCollection
    @CollectionTable(name = "support_notice_image", joinColumns = @JoinColumn(name = "notice_id"))
    @OrderColumn(name = "display_order")
    @JdbcTypeCode(SqlTypes.CHAR)
    @Column(name = "image_asset_id", length = 36, nullable = false)
    private List<UUID> imageAssetIds = new ArrayList<>();

    /** 유형을 주지 않으면 공지 유형으로 만든다(유형 입력이 없는 이전 관리자 화면 호환). */
    public Notice(NoticeType type, String title, String bodyJson, List<UUID> images) {
        this.type = type == null ? NoticeType.NOTICE : type;
        this.title = title;
        this.bodyJson = bodyJson;
        this.imageAssetIds.addAll(images);
    }

    /** 유형을 주지 않으면 기존 유형을 유지한다. 유형만 바꿔도 수정으로 기록한다. */
    public void update(NoticeType type, String title, String bodyJson, List<UUID> images, LocalDateTime now,
                       boolean imagesChanged) {
        NoticeType nextType = type == null ? this.type : type;
        boolean changed = this.type != nextType || !this.title.equals(title) || !this.bodyJson.equals(bodyJson)
                || imagesChanged;
        this.type = nextType;
        this.title = title;
        this.bodyJson = bodyJson;
        imageAssetIds.clear();
        imageAssetIds.addAll(images);
        if (changed) {
            markUpdatedAt(now);
            if (publishedAt != null) {
                modifiedAfterPublicationAt = now;
            }
        }
    }

    public void clearImages() { imageAssetIds.clear(); }

    public void publish(LocalDateTime now) {
        if (publishedAt == null) {
            publishedAt = now;
        }
    }

    public void delete() {
        deleted = true;
        imageAssetIds.clear();
    }

    public LocalDateTime lastModifiedAt() {
        return modifiedAfterPublicationAt == null ? publishedAt : modifiedAfterPublicationAt;
    }
}
