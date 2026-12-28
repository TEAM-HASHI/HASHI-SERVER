package org.sopt.hashi.support;

import java.util.List;
import org.springframework.data.domain.Page;

/** 관리자 진입점이 사용하는 support 공개 facade. */
public interface SupportPort {
    TermsInfo createTerms(TermsCommand command);
    TermsInfo updateTerms(Long id, TermsCommand command);
    TermsInfo publishTerms(Long id);
    void deleteTerms(Long id);
    TermsInfo findTermsByAdmin(Long id);
    Page<TermsInfo> findTermsHistory(TermsType type, int page, int size);
    List<TermsTypeInfo> findTermsTypesByAdmin();

    NoticeInfo createNotice(NoticeCommand command);
    NoticeInfo updateNotice(Long id, NoticeCommand command);
    NoticeInfo publishNotice(Long id);
    /**
     * 게시된 공지의 푸시 발송을 요청한다. 부를 때마다 한 번 보낸다. 게시 전이면 SUPPORT-013, 같은 공지를 마지막 요청 뒤
     * 1분 안에 다시 요청하면 SUPPORT-014.
     */
    void requestNoticePush(Long id, NoticePushCommand command);
    void deleteNotice(Long id);
    NoticeInfo findNoticeByAdmin(Long id);
    Page<NoticeSummaryInfo> findNoticesByAdmin(int page, int size);

    /** 새 배너는 비활성으로 등록된다. */
    EventBannerInfo createEventBanner(EventBannerCommand command);
    EventBannerInfo updateEventBanner(Long id, EventBannerCommand command);
    /** 맨 뒤 순서로 활성화한다. 활성 배너가 이미 5개면 거절한다. */
    EventBannerInfo activateEventBanner(Long id);
    /** 마지막 활성 배너는 비활성화할 수 없다. */
    EventBannerInfo deactivateEventBanner(Long id);
    /** 현재 활성 배너 전체를 주어진 순서로 다시 나열하고, 반영된 활성 배너를 순서대로 반환한다. */
    List<EventBannerInfo> reorderEventBanners(List<Long> orderedBannerIds);
    EventBannerInfo findEventBannerByAdmin(Long id);
    /** 활성 배너를 노출 순서대로, 이어서 비활성 배너를 최근 등록순으로 반환한다. */
    Page<EventBannerInfo> findEventBannersByAdmin(int page, int size);
}
