package org.sopt.hashi.support.domain;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import org.sopt.hashi.shared.error.BusinessException;
import org.sopt.hashi.support.code.SupportErrorCode;

/**
 * 활성 배너의 편성. 앞에서부터 노출 순서 1, 2, ...다.
 * 활성 배너는 최대 5개이며, 하나라도 노출 중이면 마지막 배너는 내릴 수 없다.
 * 배너가 아직 하나도 활성화되지 않은 출시 전 상태(빈 편성)는 허용한다.
 */
public record EventBannerLineup(List<Long> bannerIds) {
    public static final int MAX_ACTIVE = 5;

    public EventBannerLineup {
        bannerIds = List.copyOf(bannerIds);
        if (bannerIds.size() > MAX_ACTIVE || new HashSet<>(bannerIds).size() != bannerIds.size()) {
            throw new IllegalArgumentException("invalid event banner lineup: " + bannerIds);
        }
    }

    /** 맨 뒤 순서로 활성화한다. 이미 활성이면 그대로 둔다. */
    public EventBannerLineup activate(Long bannerId) {
        if (bannerIds.contains(bannerId)) {
            return this;
        }
        if (bannerIds.size() == MAX_ACTIVE) {
            throw new BusinessException(SupportErrorCode.EVENT_BANNER_ACTIVE_LIMIT);
        }
        List<Long> next = new ArrayList<>(bannerIds);
        next.add(bannerId);
        return new EventBannerLineup(next);
    }

    /** 비활성화하고 뒤 배너의 순서를 당긴다. 이미 비활성이면 그대로 둔다. */
    public EventBannerLineup deactivate(Long bannerId) {
        if (!bannerIds.contains(bannerId)) {
            return this;
        }
        if (bannerIds.size() == 1) {
            throw new BusinessException(SupportErrorCode.LAST_ACTIVE_EVENT_BANNER);
        }
        return new EventBannerLineup(bannerIds.stream().filter(id -> !id.equals(bannerId)).toList());
    }

    /** 현재 활성 배너 전체를 새 순서로 다시 나열한다. 활성 배너와 구성이 다르면 거절한다. */
    public EventBannerLineup reorder(List<Long> orderedBannerIds) {
        if (orderedBannerIds.size() != bannerIds.size() || !new HashSet<>(orderedBannerIds).equals(new HashSet<>(bannerIds))) {
            throw new BusinessException(SupportErrorCode.EVENT_BANNER_ORDER_MISMATCH);
        }
        return new EventBannerLineup(orderedBannerIds);
    }

    /** 배너의 노출 순서(1부터). 활성이 아니면 null이다. */
    public Integer orderOf(Long bannerId) {
        int index = bannerIds.indexOf(bannerId);
        return index < 0 ? null : index + 1;
    }
}
