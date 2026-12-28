package org.sopt.hashi.support.service;

import java.util.List;
import org.springframework.data.domain.Page;
import org.sopt.hashi.support.EventBannerCommand;
import org.sopt.hashi.support.EventBannerInfo;
import org.sopt.hashi.support.NoticeCommand;
import org.sopt.hashi.support.NoticeInfo;
import org.sopt.hashi.support.NoticePushCommand;
import org.sopt.hashi.support.NoticeSummaryInfo;
import org.sopt.hashi.support.SupportPort;
import org.sopt.hashi.support.TermsCommand;
import org.sopt.hashi.support.TermsInfo;
import org.sopt.hashi.support.TermsType;
import org.sopt.hashi.support.TermsTypeInfo;
import org.springframework.stereotype.Component;

@Component
class SupportPortImpl implements SupportPort {
    private final NoticeService notices;

    private final TermsService terms;

    private final EventBannerService eventBanners;

    SupportPortImpl(NoticeService notices, TermsService terms, EventBannerService eventBanners) {
        this.notices = notices;
        this.terms = terms;
        this.eventBanners = eventBanners;
    }

    @Override
    public TermsInfo createTerms(TermsCommand command) { return terms.create(command); }
    @Override
    public TermsInfo updateTerms(Long id, TermsCommand command) { return terms.update(id, command); }
    @Override
    public TermsInfo publishTerms(Long id) { return terms.publish(id); }
    @Override
    public void deleteTerms(Long id) { terms.delete(id); }
    @Override
    public TermsInfo findTermsByAdmin(Long id) { return terms.adminDetail(id); }
    @Override
    public Page<TermsInfo> findTermsHistory(TermsType type, int page, int size) { return terms.adminHistory(type, page, size); }
    @Override
    public List<TermsTypeInfo> findTermsTypesByAdmin() { return terms.adminTypes(); }
    @Override
    public NoticeInfo createNotice(NoticeCommand command) { return notices.create(command); }
    @Override
    public NoticeInfo updateNotice(Long id, NoticeCommand command) { return notices.update(id, command); }
    @Override
    public NoticeInfo publishNotice(Long id) { return notices.publish(id); }
    @Override
    public void requestNoticePush(Long id, NoticePushCommand command) { notices.requestPush(id, command); }
    @Override
    public void deleteNotice(Long id) { notices.delete(id); }
    @Override
    public NoticeInfo findNoticeByAdmin(Long id) { return notices.adminDetail(id); }
    @Override
    public Page<NoticeSummaryInfo> findNoticesByAdmin(int page, int size) { return notices.adminList(page, size); }
    @Override
    public EventBannerInfo createEventBanner(EventBannerCommand command) { return eventBanners.create(command); }
    @Override
    public EventBannerInfo updateEventBanner(Long id, EventBannerCommand command) { return eventBanners.update(id, command); }
    @Override
    public EventBannerInfo activateEventBanner(Long id) { return eventBanners.activate(id); }
    @Override
    public EventBannerInfo deactivateEventBanner(Long id) { return eventBanners.deactivate(id); }
    @Override
    public List<EventBannerInfo> reorderEventBanners(List<Long> orderedBannerIds) { return eventBanners.reorder(orderedBannerIds); }
    @Override
    public EventBannerInfo findEventBannerByAdmin(Long id) { return eventBanners.adminDetail(id); }
    @Override
    public Page<EventBannerInfo> findEventBannersByAdmin(int page, int size) { return eventBanners.adminList(page, size); }
}
