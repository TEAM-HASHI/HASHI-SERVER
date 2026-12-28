package org.sopt.hashi.notification.service;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;
import java.util.function.BiFunction;
import lombok.extern.slf4j.Slf4j;
import org.sopt.hashi.auth.CurrentUserProvider;
import org.sopt.hashi.notification.code.NotificationErrorCode;
import org.sopt.hashi.notification.domain.Notification;
import org.sopt.hashi.notification.domain.NotificationContent;
import org.sopt.hashi.notification.domain.NotificationRepository;
import org.sopt.hashi.notification.dto.NotificationListResponse;
import org.sopt.hashi.notification.dto.NotificationResponse;
import org.sopt.hashi.notification.dto.NotificationUnreadResponse;
import org.sopt.hashi.notification.internal.event.NotificationPushRequestedEvent;
import org.sopt.hashi.reservation.ReservationPort;
import org.sopt.hashi.shared.error.BusinessException;
import org.sopt.hashi.user.UserPort;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 소식 알림의 생성과 알림함 조회·읽음 처리. 알림 저장은 기기의 수신 설정과 무관하다 — 전체 알림을 꺼도 알림은
 * 생기고 알림함과 안 읽은 알림 표시에 반영되며, 푸시만 보내지 않는다(NOTIFICATION_NEWS §5.2·§5.4).
 */
@Slf4j
@Service
public class NotificationService {

    private static final int DEFAULT_PAGE_SIZE = 10;
    private static final int MAX_PAGE_SIZE = 50;
    private static final int DELETE_BATCH_SIZE = 500;

    private final NotificationRepository notificationRepository;
    private final CurrentUserProvider currentUserProvider;
    private final UserPort userPort;
    private final ReservationPort reservationPort;
    private final ApplicationEventPublisher eventPublisher;
    private final Clock clock;

    public NotificationService(NotificationRepository notificationRepository,
                               CurrentUserProvider currentUserProvider,
                               UserPort userPort,
                               ReservationPort reservationPort,
                               ApplicationEventPublisher eventPublisher,
                               @Qualifier("japanClock") Clock clock) {
        this.notificationRepository = notificationRepository;
        this.currentUserProvider = currentUserProvider;
        this.userPort = userPort;
        this.reservationPort = reservationPort;
        this.eventPublisher = eventPublisher;
        this.clock = clock;
    }

    /**
     * 소식 알림을 저장하고, 푸시를 보내는 유형이면 발송을 요청한다. 이벤트 리스너와 예정된 안내 스케줄러가 부르며,
     * 푸시는 알림을 저장한 트랜잭션이 커밋된 뒤에 따로 나간다.
     *
     * <p>회원 행을 잠그고 활성 회원일 때만 만든다(architecture.md §8) — 탈퇴 정리가 끝난 뒤 탈퇴 회원 명의의
     * 알림이 남지 않게 한다. 같은 회원에게 같은 사건 키로 다시 부르면 아무것도 하지 않는다(멱등).
     *
     * <p>회원 행 잠금이 먼저다(잠금 순서 users → 그 외). 부르는 쪽은 다른 행을 잠그기 전에 호출하고, 한 트랜잭션에서
     * 여러 회원에게 보낼 때는 회원 ID 순서로 호출한다.
     *
     * @param content 보낼 알림의 내용. 유형별 문구와 사건 키는 {@link NotificationContent}가 정한다
     * @return 알림을 새로 만들었으면 true, 탈퇴한 회원이거나 이미 만든 알림이면 false
     * @throws IllegalArgumentException 값이 알림의 형식에 맞지 않으면
     */
    @Transactional
    public boolean send(Long userId, NotificationContent content) {
        Notification notification = Notification.create(userId, content.type(), content.title(), content.body(),
                content.targetId(), content.dedupKey());
        if (!userPort.lockActiveUser(notification.getUserId())) {
            return false;
        }
        return store(notification);
    }

    /**
     * 입금 안내 알림을 저장하면서 그 예약의 입금 기한을 확정한다. 입금 기한은 입금 안내가 알림함에 저장된 시각부터
     * 24시간이라(후불 결제 정책), 기한 확정과 알림 저장을 한 트랜잭션에 묶고 확정된 기한으로 문구를 만든다.
     *
     * <p>순서는 {@code ReservationPort.recordPaymentNotice}의 계약을 따른다 — 회원 행 잠금 → 기한 확정(예약 행 잠금) →
     * 문구 생성 → 저장. 이 예약의 입금 안내가 이미 있으면 기한을 다시 확정하지 않는다(고객이 받은 기한을 바꾸지 않는다).
     * 예약이 이미 입금 대기를 벗어났으면(확정·취소 등) 입금 안내를 보내지 않는다.
     *
     * <p>기한을 확정한 뒤 알림을 저장하지 못하면 예외로 트랜잭션을 되돌린다 — 안내 없이 기한만 확정되면 안 된다.
     * 식당명은 부르기 전에 확인한다({@link NotificationContent#paymentRequested}가 받는 값이어야 한다).
     *
     * @return 알림을 새로 만들었으면 true, 탈퇴한 회원이거나 이미 만든 알림이거나 입금 대기가 아니면 false
     */
    @Transactional
    public boolean sendPaymentRequested(Long userId, long reservationId, String restaurantName) {
        if (!userPort.lockActiveUser(userId)) {
            return false;
        }
        String dedupKey = NotificationContent.paymentRequestedKey(reservationId);
        if (notificationRepository.findByUserIdAndDedupKey(userId, dedupKey).isPresent()) {
            return false;
        }
        Optional<Instant> deadline = reservationPort.recordPaymentNotice(reservationId);
        if (deadline.isEmpty()) {
            log.info("입금 대기가 아니라 입금 안내를 보내지 않음. reservationId={}", reservationId);
            return false;
        }
        NotificationContent content = NotificationContent.paymentRequested(reservationId, restaurantName, deadline.get());
        Notification notification = Notification.create(userId, content.type(), content.title(), content.body(),
                content.targetId(), content.dedupKey());
        if (!store(notification)) {
            throw new IllegalStateException("입금 기한을 확정했지만 입금 안내를 저장하지 못했다. reservationId=" + reservationId);
        }
        return true;
    }

    /** 회원 행을 잠근 뒤에 부른다. 같은 사건 키의 알림이 이미 있으면 만들지 않는다. */
    private boolean store(Notification notification) {
        boolean created = notificationRepository.insertIfAbsent(
                notification.getUserId(), notification.getType().name(), notification.getTitle(),
                notification.getBody(), notification.getTargetId(), notification.getDedupKey(), now()) > 0;
        if (!created) {
            return false;
        }
        if (notification.getType().sendsPush()) {
            Long notificationId = notificationRepository
                    .findByUserIdAndDedupKey(notification.getUserId(), notification.getDedupKey())
                    .orElseThrow()
                    .getId();
            eventPublisher.publishEvent(new NotificationPushRequestedEvent(notificationId));
        }
        return true;
    }

    /** 현재 회원의 소식 알림 목록 — 최신순 커서 페이지네이션. 조회만으로는 읽음 처리하지 않는다. */
    @Transactional(readOnly = true)
    public NotificationListResponse getNotifications(Long cursor, Integer size) {
        Long userId = currentUserProvider.currentUserId();
        int pageSize = normalizeSize(size);
        Pageable limit = PageRequest.of(0, pageSize + 1);
        List<Notification> rows = cursor == null
                ? notificationRepository.findByUserIdOrderByIdDesc(userId, limit)
                : notificationRepository.findByUserIdAndIdLessThanOrderByIdDesc(userId, cursor, limit);

        boolean hasNext = rows.size() > pageSize;
        List<Notification> page = hasNext ? rows.subList(0, pageSize) : rows;
        Long nextCursor = hasNext ? page.getLast().getId() : null;
        return new NotificationListResponse(
                page.stream().map(NotificationResponse::from).toList(), nextCursor, hasNext);
    }

    @Transactional(readOnly = true)
    public NotificationUnreadResponse getUnreadStatus() {
        Long userId = currentUserProvider.currentUserId();
        return new NotificationUnreadResponse(notificationRepository.existsByUserIdAndReadAtIsNull(userId));
    }

    /**
     * 알림 한 건을 읽음으로 바꾼다. 이미 읽은 알림을 다시 읽어도 성공하고 처음 읽은 시각을 유지한다(멱등) —
     * 알림함에서 누른 알림을 푸시로 다시 열 수 있다. 남의 알림은 없는 알림과 같이 처리해 존재를 드러내지 않는다.
     */
    @Transactional
    public void read(Long notificationId) {
        Long userId = currentUserProvider.currentUserId();
        boolean marked = notificationRepository.markRead(notificationId, userId, now()) > 0;
        if (!marked && !notificationRepository.existsByIdAndUserId(notificationId, userId)) {
            throw new BusinessException(NotificationErrorCode.NOTIFICATION_NOT_FOUND);
        }
    }

    /** 탈퇴한 회원의 소식 알림을 모두 지운다. 다시 실행해도 결과가 같다(멱등). */
    public void deleteWithdrawnUserNotifications(Long userId) {
        int deleted = deleteInBatches((afterId, limit) ->
                notificationRepository.findIdsByUserIdAfter(userId, afterId, limit));
        if (deleted > 0) {
            log.info("탈퇴 회원 소식 알림 삭제. userId={}, notifications={}", userId, deleted);
        }
    }

    /**
     * 생성 시각이 기준보다 오래된 소식 알림을 지운다. 묶음으로 끊어 지워 긴 락과 큰 트랜잭션을 피한다.
     *
     * @return 지운 알림 수
     */
    public int deleteCreatedBefore(LocalDateTime cutoff) {
        return deleteInBatches((afterId, limit) ->
                notificationRepository.findIdsCreatedBeforeAfter(cutoff, afterId, limit));
    }

    /**
     * 대상 ID를 ID 순서대로 묶음씩 읽어 PK로 지운다. 다음 묶음은 방금 읽은 마지막 ID 뒤에서 시작해, 지운 행이
     * 조회에서 사라지는지와 무관하게 끝까지 가면 멈춘다 — 탈퇴 리스너의 트랜잭션에서는 다른 트랜잭션이 먼저 지운
     * 행이 스냅샷에 남아 보이므로, "더 안 나올 때까지" 되풀이하면 끝나지 않을 수 있다.
     */
    private int deleteInBatches(BiFunction<Long, Pageable, List<Long>> idsAfter) {
        Pageable limit = PageRequest.of(0, DELETE_BATCH_SIZE);
        int deleted = 0;
        List<Long> ids = idsAfter.apply(0L, limit);
        while (!ids.isEmpty()) {
            notificationRepository.deleteAllByIdInBatch(ids);
            deleted += ids.size();
            ids = idsAfter.apply(ids.getLast(), limit);
        }
        return deleted;
    }

    private int normalizeSize(Integer size) {
        if (size == null || size < 1) {
            return DEFAULT_PAGE_SIZE;
        }
        return Math.min(size, MAX_PAGE_SIZE);
    }

    /** DB 컬럼(DATETIME(6)) 정밀도에 맞춘다. */
    private LocalDateTime now() {
        return LocalDateTime.now(clock).truncatedTo(ChronoUnit.MICROS);
    }
}
