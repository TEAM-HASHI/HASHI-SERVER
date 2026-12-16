package org.sopt.hashi.support.service;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import lombok.extern.slf4j.Slf4j;
import org.sopt.hashi.auth.CurrentUserProvider;
import org.sopt.hashi.auth.StoreReviewAccount;
import org.sopt.hashi.media.MediaAssetPurpose;
import org.sopt.hashi.media.MediaAssetUse;
import org.sopt.hashi.media.MediaImage;
import org.sopt.hashi.media.MediaImageRequest;
import org.sopt.hashi.media.MediaImageRole;
import org.sopt.hashi.media.MediaPort;
import org.sopt.hashi.shared.error.BusinessException;
import org.sopt.hashi.support.NoticeCommand;
import org.sopt.hashi.support.NoticeInfo;
import org.sopt.hashi.support.NoticePushCommand;
import org.sopt.hashi.support.NoticePushRequestedEvent;
import org.sopt.hashi.support.NoticeSummaryInfo;
import org.sopt.hashi.support.code.SupportErrorCode;
import org.sopt.hashi.support.domain.Notice;
import org.sopt.hashi.support.domain.NoticeCursor;
import org.sopt.hashi.support.domain.NoticeRepository;
import org.sopt.hashi.support.dto.NoticeListResponse;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.Limit;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Slf4j
@Service
@Transactional(readOnly = true)
public class NoticeService {

    /** 푸시 본문 길이 한도. */
    static final int PUSH_BODY_MAX_LENGTH = 200;

    /** 같은 공지의 푸시를 다시 보낼 수 있는 최소 간격. 연속 클릭이나 동시 요청으로 같은 푸시가 두 번 나가는 것을 막는다. */
    static final Duration PUSH_RESEND_INTERVAL = Duration.ofMinutes(1);

    private final NoticeRepository repository;
    private final NoticeContentCodec codec;
    private final MediaPort mediaPort;
    private final CurrentUserProvider currentUserProvider;
    private final Clock clock;
    private final ApplicationEventPublisher eventPublisher;

    public NoticeService(NoticeRepository repository, NoticeContentCodec codec, MediaPort mediaPort,
                         CurrentUserProvider currentUserProvider, Clock clock,
                         ApplicationEventPublisher eventPublisher) {
        this.repository = repository;
        this.codec = codec;
        this.mediaPort = mediaPort;
        this.currentUserProvider = currentUserProvider;
        this.clock = clock;
        this.eventPublisher = eventPublisher;
    }

    public NoticeListResponse list(String cursorValue) {
        NoticeCursor cursor = NoticeCursor.parse(cursorValue);
        List<NoticeSummaryInfo> found = repository.findPublished(cursor.publishedAt(), cursor.id(), Limit.of(11));
        boolean hasNext = found.size() > 10;
        List<NoticeSummaryInfo> page = found.subList(0, Math.min(10, found.size()));
        String next = hasNext ? new NoticeCursor(page.getLast().publishedAt(), page.getLast().noticeId()).encode() : null;
        Set<Long> readIds = readNoticeIds(page);
        return new NoticeListResponse(page.stream()
                .map(n -> new NoticeListResponse.Item(n.noticeId(), n.type(), n.title(), n.lastModifiedAt(),
                        readIds.contains(n.noticeId()))).toList(),
                next, hasNext);
    }

    /** 로그인 회원이 이 페이지에서 읽은 공지. 비로그인이면 조회하지 않고 모두 읽지 않음으로 둔다. */
    private Set<Long> readNoticeIds(List<NoticeSummaryInfo> page) {
        if (page.isEmpty() || !currentUserProvider.isAuthenticatedUser()) {
            return Set.of();
        }
        return Set.copyOf(repository.findReadNoticeIds(currentUserProvider.currentUserId(),
                page.stream().map(NoticeSummaryInfo::noticeId).toList()));
    }

    /**
     * 게시된 공지 상세. 로그인 회원이 조회하면 읽음으로 기록한다(목록 조회만으로는 기록하지 않는다).
     * 비로그인 조회는 기록하지 않는다.
     */
    @Transactional
    public NoticeInfo detail(Long id) {
        Notice notice = repository.findByIdAndDeletedFalseAndPublishedAtIsNotNull(id)
                .orElseThrow(this::notFound);
        Long userId = currentUserProvider.isAuthenticatedUser() ? currentUserProvider.currentUserId() : null;
        if (userId != null && userId != StoreReviewAccount.USER_ID) {
            repository.markRead(userId, notice.getId(), now());
        }
        return info(notice);
    }

    public NoticeInfo adminDetail(Long id) {
        return info(repository.findByIdAndDeletedFalse(id).orElseThrow(this::notFound));
    }

    public Page<NoticeSummaryInfo> adminList(int page, int size) {
        PageRequest pageable = PageRequest.of(Math.max(page, 0), size < 1 ? 20 : Math.min(size, 100));
        return repository.findAdminPage(pageable);
    }

    @Transactional
    public NoticeInfo create(NoticeCommand command) {
        String json = codec.validateAndEncode(command);
        reconcile(command.imageAssetIds(), List.of());
        return info(repository.save(new Notice(command.type(), command.title(), json, command.imageAssetIds())));
    }

    @Transactional
    public NoticeInfo update(Long id, NoticeCommand command) {
        String json = codec.validateAndEncode(command);
        Notice notice = locked(id);
        List<UUID> old = List.copyOf(notice.getImageAssetIds());
        reconcile(command.imageAssetIds().stream().filter(asset -> !old.contains(asset)).toList(),
                old.stream().filter(asset -> !command.imageAssetIds().contains(asset)).toList());
        // 순서 교체에서 image_asset_id unique 충돌을 피한다. 두 flush는 동일 transaction이다.
        notice.clearImages();
        repository.flush();
        notice.update(command.type(), command.title(), json, command.imageAssetIds(), now(),
                !old.equals(command.imageAssetIds()));
        repository.flush();
        return info(notice);
    }

    @Transactional
    public NoticeInfo publish(Long id) {
        Notice notice = locked(id);
        // 기존 초안을 재검증해 게시 시에도 입력 계약을 유지한다.
        codec.validateAndEncode(new NoticeCommand(notice.getType(), notice.getTitle(), codec.decode(notice.getBodyJson()),
                List.copyOf(notice.getImageAssetIds())));
        notice.publish(now());
        repository.flush();
        return info(notice);
    }

    /**
     * 게시된 공지의 푸시 발송을 요청한다(NOTIFICATION_NOTICE §4.3). 게시·수정만으로는 보내지 않고, 운영자가 이 요청을
     * 할 때마다 한 번 보낸다. 제목은 요청 시점의 공지 제목이고 본문은 운영자가 입력한다. 실제 발송은 요청이 커밋된 뒤
     * 알림 모듈이 한다.
     *
     * <p>같은 공지는 마지막 요청 뒤 {@link #PUSH_RESEND_INTERVAL}이 지나야 다시 요청할 수 있다. 전체 기기에 나간 푸시는
     * 되돌릴 수 없어, 버튼을 두 번 누르거나 운영자 두 명이 동시에 요청해도 한 번만 받아들인다.
     */
    @Transactional
    public void requestPush(Long id, NoticePushCommand command) {
        // 공지 행을 잠가, 확인한 뒤 기록하기 전에 다른 요청이 공지를 지우지 못하게 한다.
        Notice notice = locked(id);
        if (notice.getPublishedAt() == null) {
            throw new BusinessException(SupportErrorCode.NOTICE_NOT_PUBLISHED);
        }
        String body = command.body() == null ? "" : command.body().strip();
        if (body.isEmpty() || body.length() > PUSH_BODY_MAX_LENGTH) {
            throw new BusinessException(SupportErrorCode.INVALID_NOTICE);
        }
        LocalDateTime now = now();
        if (repository.markPushRequested(notice.getId(), now, now.minus(PUSH_RESEND_INTERVAL)) == 0) {
            throw new BusinessException(SupportErrorCode.NOTICE_PUSH_RECENTLY_REQUESTED);
        }
        UUID requestId = UUID.randomUUID();
        eventPublisher.publishEvent(new NoticePushRequestedEvent(requestId, notice.getId(), notice.getTitle(), body,
                command.advertising(), Instant.now(clock)));
        log.info("공지 푸시 발송 요청. noticeId={}, requestId={}, advertising={}", notice.getId(), requestId,
                command.advertising());
    }

    @Transactional
    public void delete(Long id) {
        Notice notice = locked(id);
        reconcile(List.of(), List.copyOf(notice.getImageAssetIds()));
        notice.delete();
    }

    private Notice locked(Long id) {
        return repository.findForUpdate(id).orElseThrow(this::notFound);
    }

    private BusinessException notFound() {
        return new BusinessException(SupportErrorCode.NOTICE_NOT_FOUND);
    }

    private LocalDateTime now() {
        return LocalDateTime.now(clock).truncatedTo(ChronoUnit.MICROS);
    }

    private void reconcile(List<UUID> claims, List<UUID> retires) {
        if (!claims.isEmpty() || !retires.isEmpty()) {
            mediaPort.reconcileBindings(
                    claims.stream().map(id -> new MediaAssetUse(id, MediaAssetPurpose.NOTICE)).toList(),
                    retires.stream().map(id -> new MediaAssetUse(id, MediaAssetPurpose.NOTICE)).toList());
        }
    }

    private NoticeInfo info(Notice notice) {
        return infos(List.of(notice)).getFirst();
    }

    private List<NoticeInfo> infos(List<Notice> notices) {
        List<MediaImageRequest> requests = notices.stream().flatMap(n -> n.getImageAssetIds().stream())
                .distinct().map(id -> new MediaImageRequest(id, MediaImageRole.NOTICE_DETAIL)).toList();
        Map<MediaImageRequest, MediaImage> images = requests.isEmpty() ? Map.of() : mediaPort.findImages(requests);
        return notices.stream().map(n -> new NoticeInfo(n.getId(), n.getType(), n.getTitle(), codec.decode(n.getBodyJson()),
                n.getPublishedAt() == null ? "DRAFT" : "PUBLISHED", n.getPublishedAt(), n.lastModifiedAt(),
                n.getImageAssetIds().stream().map(id -> new NoticeInfo.Attachment(id,
                        images.get(new MediaImageRequest(id, MediaImageRole.NOTICE_DETAIL)))).toList(),
                n.getCreatedAt(), n.getUpdatedAt())).toList();
    }
}
