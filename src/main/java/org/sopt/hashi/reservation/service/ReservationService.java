package org.sopt.hashi.reservation.service;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.extern.slf4j.Slf4j;
import org.sopt.hashi.auth.CurrentActorProvider;
import org.sopt.hashi.auth.CurrentUserProvider;
import org.sopt.hashi.media.ImageReference;
import org.sopt.hashi.media.MediaImage;
import org.sopt.hashi.media.MediaImageRequest;
import org.sopt.hashi.media.MediaImageRole;
import org.sopt.hashi.media.MediaImageSelection;
import org.sopt.hashi.media.MediaPort;
import org.sopt.hashi.point.PointPort;
import org.sopt.hashi.point.PointSourceType;
import org.sopt.hashi.reservation.AdminReservationInfo;
import org.sopt.hashi.reservation.PaymentStatus;
import org.sopt.hashi.reservation.ReservationAlternativesInfo;
import org.sopt.hashi.reservation.ReservationProgressEvent;
import org.sopt.hashi.reservation.ReservationProgressEvent.Step;
import org.sopt.hashi.reservation.ReservationReminderInfo;
import org.sopt.hashi.reservation.ReservationStatus;
import org.sopt.hashi.reservation.ReservationType;
import org.sopt.hashi.reservation.code.ReservationErrorCode;
import org.sopt.hashi.reservation.domain.Reservation;
import org.sopt.hashi.reservation.domain.ReservationRebookEntry;
import org.sopt.hashi.reservation.domain.ReservationRebookEntryRepository;
import org.sopt.hashi.reservation.domain.ReservationRepository;
import org.sopt.hashi.reservation.dto.CreateAnywhereReservationRequest;
import org.sopt.hashi.reservation.dto.CreateReservationRequest;
import org.sopt.hashi.reservation.dto.RebookStartResponse;
import org.sopt.hashi.reservation.dto.ReservationAlternativesResponse;
import org.sopt.hashi.reservation.dto.RebookReservationRequest;
import org.sopt.hashi.reservation.dto.ReservationDetailResponse;
import org.sopt.hashi.reservation.dto.ReservationListResponse;
import org.sopt.hashi.reservation.dto.ReservationResponse;
import org.sopt.hashi.reservation.dto.ReservationStatusFilter;
import org.sopt.hashi.reservation.event.ReservationRequestedEvent;
import org.sopt.hashi.restaurant.RestaurantDetailInfo;
import org.sopt.hashi.restaurant.RestaurantInfo;
import org.sopt.hashi.restaurant.RestaurantPort;
import org.sopt.hashi.shared.error.BusinessException;
import org.sopt.hashi.user.UserInfo;
import org.sopt.hashi.user.UserPort;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * 예약 생성·조회. 예약자는 {@link CurrentUserProvider}에서 얻는다. 등록 식당(STANDARD)의 존재·이름은
 * {@link RestaurantPort}로, 미등록 식당(ANYWHERE)의 이름·주소는 예약에 저장된 값으로 처리한다(§5).
 *
 * <p>어드민 유스케이스(상태 변경·전체 목록·예약자 조회)도 이 서비스가 담당한다 — 포인트 복원은
 * admin이 접근할 수 없는 {@link PointPort} 소관이고(부록 의존 방향), 예약자 조회는 §5-3 교차 조회
 * 담당 규칙(예약의 예약자 조회 = reservation 담당)에 따른다. admin 모듈은 ReservationPort로 위임만 한다.
 */
@Slf4j
@Service
public class ReservationService {

    private static final int DEFAULT_PAGE_SIZE = 20;
    private static final int MAX_PAGE_SIZE = 100;
    /** 등록 식당이 삭제돼 이름을 얻지 못할 때의 표시 대체값(§5-2 존재하는 것만 반환 → 호출 측 fallback). */
    private static final String UNKNOWN_RESTAURANT_NAME = "알 수 없는 식당";

    /** 포인트 차감 원장의 사유 표기. */
    private static final String POINT_USE_REASON = "예약 결제 수수료";

    private final ReservationRepository reservationRepository;
    private final ReservationRebookEntryRepository rebookEntryRepository;
    private final RestaurantPort restaurantPort;
    private final MediaPort mediaPort;
    private final PointPort pointPort;
    private final UserPort userPort;
    private final CurrentUserProvider currentUserProvider;
    private final CurrentActorProvider currentActorProvider;
    private final ApplicationEventPublisher eventPublisher;
    private final Clock clock;
    private final DepositAccountProperties depositAccount;
    private final Optional<StoreReviewReservations> reviewReservations;

    public ReservationService(ReservationRepository reservationRepository,
                              ReservationRebookEntryRepository rebookEntryRepository,
                              RestaurantPort restaurantPort,
                              MediaPort mediaPort,
                              PointPort pointPort,
                              UserPort userPort,
                              CurrentUserProvider currentUserProvider,
                              CurrentActorProvider currentActorProvider,
                              ApplicationEventPublisher eventPublisher,
                              @Qualifier("japanClock") Clock clock,
                              DepositAccountProperties depositAccount,
                              Optional<StoreReviewReservations> reviewReservations) {
        this.reservationRepository = reservationRepository;
        this.rebookEntryRepository = rebookEntryRepository;
        this.restaurantPort = restaurantPort;
        this.mediaPort = mediaPort;
        this.pointPort = pointPort;
        this.userPort = userPort;
        this.currentUserProvider = currentUserProvider;
        this.currentActorProvider = currentActorProvider;
        this.eventPublisher = eventPublisher;
        this.clock = clock;
        this.depositAccount = depositAccount;
        this.reviewReservations = reviewReservations;
    }

    private StoreReviewReservations review() {
        return reviewReservations.orElseThrow(() -> new BusinessException(ReservationErrorCode.REVIEW_UNAVAILABLE));
    }

    /** 등록 식당 예약을 생성한다. 식당이 존재하지 않으면 거부하고, 사용 포인트는 같은 트랜잭션에서 차감한다(§8). */
    @Transactional
    public ReservationResponse create(CreateReservationRequest request) {
        Long userId = currentUserProvider.currentUserId();
        boolean storeReview = currentUserProvider.isStoreReview();
        if (!storeReview) {
            lockActiveReserver(userId);
        }
        if (!restaurantPort.existsById(request.restaurantId())) {
            throw new BusinessException(ReservationErrorCode.RESTAURANT_NOT_FOUND);
        }
        long usedPoint = defaultUsedPoint(request.usedPoint());
        Reservation reservation = Reservation.standard(
                userId, request.reserverName(), request.restaurantId(), request.reservedAt(),
                request.adultCount(), request.teenCount(), request.childCount(), request.requestNote(),
                usedPoint, request.amount());
        if (storeReview) {
            return review().create(restaurantDetailResponse(reservation));
        }
        findAlternativeSourceId(userId, request.restaurantId()).ifPresent(reservation::linkAlternativeSource);
        return completeCreation(userId, reservationRepository.save(reservation));
    }

    /**
     * 이 식당을 대안으로 제시한 예약자의 최근 실패 예약 — 대안 식당 예약은 일반 예약 화면으로 들어와 요청만으로는
     * 구분되지 않아, 서버가 대안 제시 기록으로 찾는다. 대안 안내가 유효한 동안(실패 처리 뒤 24시간, 대안 화면 만료와 같은
     * 기준)만 연결한다.
     */
    private Optional<Long> findAlternativeSourceId(Long userId, Long restaurantId) {
        // 실패 시각은 마이크로초로 저장되므로 같은 정밀도로 맞춰 DB 비교와 alternativesOpenAt의 경계를 일치시킨다
        Instant since = clock.instant().minus(Reservation.ALTERNATIVES_VALIDITY).truncatedTo(ChronoUnit.MICROS);
        return reservationRepository.findAlternativeSourceIds(userId, restaurantId, since, PageRequest.of(0, 1))
                .stream().findFirst();
    }

    /** 미등록 식당(어디든) 예약을 생성한다. 식당 존재 검증 없이 저장하며, 사용 포인트는 같은 트랜잭션에서 차감한다. */
    @Transactional
    public ReservationResponse createAnywhere(CreateAnywhereReservationRequest request) {
        Long userId = currentUserProvider.currentUserId();
        boolean storeReview = currentUserProvider.isStoreReview();
        if (!storeReview) {
            lockActiveReserver(userId);
        }
        long usedPoint = defaultUsedPoint(request.usedPoint());
        Reservation reservation = Reservation.anywhere(
                userId, request.reserverName(), request.restaurantName(), request.restaurantAddress(),
                request.reservedAt(),
                request.adultCount(), request.teenCount(), request.childCount(), request.requestNote(),
                usedPoint, request.amount());
        if (storeReview) {
            return review().create(restaurantDetailResponse(reservation));
        }
        return completeCreation(userId, reservationRepository.save(reservation));
    }

    private ReservationResponse completeCreation(Long userId, Reservation reservation) {
        usePointIfAny(userId, reservation);
        logCreated(reservation);
        ReservationResponse response = toResponse(reservation);
        eventPublisher.publishEvent(new ReservationRequestedEvent(
                response.reservationId(),
                response.reservationType(),
                maskReserverName(response.reserverName()),
                response.restaurantName(),
                response.reservedAt(),
                response.adultCount(),
                response.teenCount(),
                response.childCount()));
        Step step = reservation.getOriginalReservationId() == null ? Step.REQUESTED : Step.REREQUESTED;
        publishProgress(reservation, step, response.restaurantName(), 0L);
        return response;
    }

    private static String maskReserverName(String name) {
        int[] letters = name.codePoints().filter(Character::isLetter).limit(2).toArray();
        return letters.length < 2 ? "***" : Character.toString(letters[0]) + "**";
    }

    /**
     * 예약자의 users 행을 잠그고 활성 회원인지 확인한다 — 잠금은 예약 저장·포인트 차감까지 같은 트랜잭션에서 유지된다.
     * 탈퇴는 회원 행을 잠근 뒤 미종료 예약을 검사하므로, 먼저 잠근 쪽이 끝날 때까지 다른 쪽이 기다려 "탈퇴 회원의 새 예약"이
     * 생기지 않는다. 탈퇴 회원의 토큰은 필터가 먼저 거부하므로 평소에는 통과한다.
     */
    private void lockActiveReserver(Long userId) {
        if (!userPort.lockActiveUser(userId)) {
            throw new BusinessException(ReservationErrorCode.RESERVER_NOT_FOUND);
        }
    }

    /** 결제 흐름(수수료·포인트)의 시작점이라 금액 확인이 필요한 문의 대응의 기준 기록이 된다. */
    private void logCreated(Reservation reservation) {
        log.atInfo().addKeyValue("event", "reservation_created").log("예약 생성. reservationId={}, type={}, restaurantId={}, usedPoint={}, amount={}",
                reservation.getId(), reservation.getReservationType(), reservation.getRestaurantId(),
                reservation.getUsedPoint(), reservation.getAmount());
    }

    /**
     * 예약을 취소한다 — 본인 소유만(미존재·타인 소유 모두 404, auth.md §5). 상태 전이(도메인 규칙)와
     * 사용 포인트 복원을 한 트랜잭션에서 수행한다. 단, 확정(CONFIRMED) 후 취소는 포인트를 환불하지 않는다.
     * 중복 취소는 상태 규칙이 선차단하고 POINT-004가 백스톱.
     */
    @Transactional
    public ReservationResponse cancel(Long reservationId) {
        Long userId = currentUserProvider.currentUserId();
        if (currentUserProvider.isStoreReview()) {
            return review().cancel(reservationId);
        }
        Reservation reservation = reservationRepository.findOwnedForUpdate(reservationId, userId)
                .orElseThrow(() -> new BusinessException(ReservationErrorCode.NOT_FOUND));
        boolean refundable = reservation.refundableOnCancel();   // 전이 전에 판정
        reservation.cancelByCustomer(clock.instant());   // 확정·입금 전 재요청이면 원 실패 예약의 재요청 자리를 비운다
        long returnedPoint = restoreUsedPointIfRefundable(reservation, refundable);
        log.atInfo().addKeyValue("event", "reservation_cancelled").log("예약 취소. reservationId={}, refundable={}", reservationId, refundable);
        log.atInfo().addKeyValue("event", "payment_status_changed").log("예약 취소로 결제 상태 변경");
        ReservationResponse response = toResponse(reservation);
        publishProgress(reservation, Step.CANCELED_BY_USER, response.restaurantName(), returnedPoint);
        return response;
    }

    /**
     * 취소로 인한 사용 포인트 복원 — 진행중 취소만 환불한다. 취소된 예약은 되살릴 수 없지만(CANCELED는 종료 상태)
     * 이미 복원된 원장은 다시 복원하지 않도록 한 번 더 확인한다.
     *
     * @return 이번에 되돌린 포인트. 복원하지 않았으면 0
     */
    private long restoreUsedPointIfRefundable(Reservation reservation, boolean refundable) {
        boolean restorable = refundable && reservation.usedPointExists()
                && !pointPort.isRestored(PointSourceType.RESERVATION, reservation.getId());
        if (restorable) {
            // 복원 자체의 기록(금액·원장)은 point 모듈이 남긴다 — 여기서 중복 로깅하지 않는다
            pointPort.restore(reservation.getUserId(), PointSourceType.RESERVATION, reservation.getId());
            return reservation.getUsedPoint();
        }
        return 0L;
    }

    /** usedPoint는 선택 필드 — 미전송(null)이면 0(포인트 미사용). */
    private long defaultUsedPoint(Long usedPoint) {
        return (usedPoint == null) ? 0L : usedPoint;
    }

    /** 예약이 포인트를 사용했으면 예약 저장과 같은 트랜잭션에서 차감한다(실패 시 예약 저장도 함께 롤백). */
    private void usePointIfAny(Long userId, Reservation reservation) {
        if (reservation.usedPointExists()) {
            pointPort.use(userId, reservation.getUsedPoint(), POINT_USE_REASON,
                    PointSourceType.RESERVATION, reservation.getId());
        }
    }

    /**
     * 현재 사용자의 예약 목록을 커서 페이지네이션으로 조회한다(최신순).
     * filter가 null이면 전체, 아니면 해당 탭의 상태 집합으로 거른다.
     */
    @Transactional(readOnly = true)
    public ReservationListResponse getMyReservations(Long cursor, Integer size, ReservationStatusFilter filter) {
        Long userId = currentUserProvider.currentUserId();
        if (currentUserProvider.isStoreReview()) {
            return review().list(cursor, normalizeSize(size), filter);
        }
        int pageSize = normalizeSize(size);
        Pageable pageable = PageRequest.of(0, pageSize + 1);   // hasNext 판별을 위해 1건 더 조회

        List<Reservation> rows = fetchPage(userId, filter, cursor, pageable);

        boolean hasNext = rows.size() > pageSize;
        List<Reservation> page = hasNext ? rows.subList(0, pageSize) : rows;
        Long nextCursor = hasNext ? page.getLast().getId() : null;
        long totalCount = countByFilter(userId, filter);

        return new ReservationListResponse(toResponses(page), totalCount, nextCursor, hasNext);
    }

    /** 필터 조건에 맞는 전체 건수 — 커서(페이지 위치)와 무관한 총 row 수. */
    private long countByFilter(Long userId, ReservationStatusFilter filter) {
        return (filter == null)
                ? reservationRepository.countByUserId(userId)
                : reservationRepository.countByUserIdAndReservationStatusIn(userId, filter.statuses());
    }

    /** 페이지 단위 응답 변환 — STANDARD 식당 요약(이름·대표이미지)은 포트 다건 조회(findSummaries)로 한 번에 enrich한다(N+1 방지, §5-2). */
    private List<ReservationResponse> toResponses(List<Reservation> reservations) {
        Map<Long, RestaurantInfo> summaries = fetchRestaurantSummaries(reservations);
        MediaProjection mediaProjection = loadThumbnailProjection(summaries.values().stream()
                .map(RestaurantInfo::thumbnailImageReference)
                .toList());
        return reservations.stream()
                .map(reservation -> toResponse(
                        reservation,
                        findSummary(summaries, reservation),
                        mediaProjection))
                .toList();
    }

    /** ANYWHERE는 restaurantId가 null이라 맵을 조회하지 않는다(불변 빈 맵은 null 키 조회 시 NPE). */
    private RestaurantInfo findSummary(Map<Long, RestaurantInfo> summaries, Reservation reservation) {
        Long restaurantId = reservation.getRestaurantId();
        return (restaurantId == null) ? null : summaries.get(restaurantId);
    }

    private Map<Long, RestaurantInfo> fetchRestaurantSummaries(List<Reservation> reservations) {
        Set<Long> restaurantIds = reservations.stream()
                .filter(r -> r.getReservationType() == ReservationType.STANDARD && r.getRestaurantId() != null)
                .map(Reservation::getRestaurantId)
                .collect(Collectors.toSet());
        if (restaurantIds.isEmpty()) {
            return Map.of();
        }
        return restaurantPort.findSummaries(restaurantIds).stream()
                .collect(Collectors.toMap(RestaurantInfo::id, summary -> summary, (a, b) -> a));
    }

    // 한번에 받아온 일반 예약과 어디든 예약 — 유형별로 식당명·대표이미지·주소를 해석해 응답으로 변환
    // (STANDARD 주소는 저장하지 않고 포트로 live enrich — 식당 주소 변경 시 항상 최신)
    private ReservationResponse toResponse(
            Reservation reservation,
            RestaurantInfo summary,
            MediaProjection mediaProjection
    ) {
        if (reservation.getReservationType() == ReservationType.ANYWHERE) {
            return ReservationResponse.of(reservation,
                    reservation.getRestaurantName(), null, reservation.getRestaurantAddress());
        }
        if (summary == null) {
            return ReservationResponse.of(reservation, UNKNOWN_RESTAURANT_NAME, null, null);
        }
        ProjectedImage thumbnail = projectThumbnail(
                summary.thumbnailImageReference(), mediaProjection);
        return ReservationResponse.of(
                reservation,
                summary.name(),
                thumbnail.url(),
                thumbnail.image(),
                summary.address());
    }

    private List<Reservation> fetchPage(Long userId, ReservationStatusFilter filter, Long cursor, Pageable pageable) {
        if (filter == null) {
            return (cursor == null)
                    ? reservationRepository.findByUserIdOrderByIdDesc(userId, pageable)
                    : reservationRepository.findByUserIdAndIdLessThanOrderByIdDesc(userId, cursor, pageable);
        }
        return (cursor == null)
                ? reservationRepository.findByUserIdAndReservationStatusInOrderByIdDesc(
                        userId, filter.statuses(), pageable)
                : reservationRepository.findByUserIdAndReservationStatusInAndIdLessThanOrderByIdDesc(
                        userId, filter.statuses(), cursor, pageable);
    }

    /**
     * 현재 사용자의 예약 단건 상세를 조회한다. 본인 소유가 아니면 예약 존재 자체를 숨기기 위해
     * FORBIDDEN이 아닌 NOT_FOUND로 응답한다(열거 방지 — auth.md §5).
     */
    @Transactional(readOnly = true)
    public ReservationDetailResponse getMyReservation(Long reservationId) {
        Long userId = currentUserProvider.currentUserId();
        if (currentUserProvider.isStoreReview()) {
            return review().detail(reservationId);
        }
        Reservation reservation = reservationRepository.findById(reservationId)
                .filter(found -> found.ownedBy(userId))
                .orElseThrow(() -> new BusinessException(ReservationErrorCode.NOT_FOUND));
        return toDetailResponse(reservation);
    }

    /**
     * 유형별로 식당 표시 정보를 해석해 상세 응답을 만든다. ANYWHERE는 저장된 식당명·주소를 쓰고 일본어명·지역·음식 카테고리·이미지는 없다.
     * STANDARD는 RestaurantPort.findDetailById로 enrich하며, 식당이 없으면 이름만 fallback한다.
     * 입금을 기다리는 예약에는 입금 계좌를 함께 내려준다.
     */
    private ReservationDetailResponse toDetailResponse(Reservation reservation) {
        return restaurantDetailResponse(reservation)
                .withDepositAccount(depositAccount.visibleFor(reservation.getReservationStatus()));
    }

    private ReservationDetailResponse restaurantDetailResponse(Reservation reservation) {
        if (reservation.getReservationType() == ReservationType.ANYWHERE) {
            return ReservationDetailResponse.of(reservation,
                    reservation.getRestaurantName(), null, reservation.getRestaurantAddress(), null);
        }
        Optional<RestaurantDetailInfo> detail = restaurantPort.findDetailById(reservation.getRestaurantId());
        ImageReference imageReference = detail
                .map(RestaurantDetailInfo::thumbnailImageReference)
                .orElse(null);
        MediaProjection mediaProjection = loadThumbnailProjection(referenceList(imageReference));
        ProjectedImage thumbnail = projectThumbnail(imageReference, mediaProjection);
        return ReservationDetailResponse.of(reservation,
                detail.map(RestaurantDetailInfo::name).orElse(UNKNOWN_RESTAURANT_NAME),
                detail.map(RestaurantDetailInfo::nameJa).orElse(null),
                detail.map(RestaurantDetailInfo::address).orElse(null),
                detail.map(RestaurantDetailInfo::area).orElse(null),
                detail.map(RestaurantDetailInfo::foodCategory).orElse(null),
                thumbnail.url(),
                thumbnail.image());
    }

    // 쿼리스트링으로 받은 size값이 정상적인 사이즈 값인지 검증. 정상적이지 않으면 size = 20으로 반환
    private int normalizeSize(Integer size) {
        if (size == null || size < 1) {
            return DEFAULT_PAGE_SIZE;
        }
        return Math.min(size, MAX_PAGE_SIZE);
    }

    /**
     * 단건 응답 변환(생성 직후 응답용). STANDARD는 RestaurantPort 단건 조회(findSummaryById)로 요약을 얻어
     * {@link #toResponse(Reservation, RestaurantInfo)}에 위임한다. 목록은 {@link #toResponses(List)}가 다건 조회로 처리한다.
     */
    private ReservationResponse toResponse(Reservation reservation) {
        RestaurantInfo summary = findSummaryFor(reservation);
        MediaProjection mediaProjection = loadThumbnailProjection(summary == null
                ? List.of()
                : referenceList(summary.thumbnailImageReference()));
        return toResponse(reservation, summary, mediaProjection);
    }

    /** 단건 식당 요약 조회 — STANDARD만 RestaurantPort로 얻고, ANYWHERE·미존재 식당은 null(호출 측 fallback). */
    private RestaurantInfo findSummaryFor(Reservation reservation) {
        return (reservation.getReservationType() == ReservationType.STANDARD)
                ? restaurantPort.findSummaryById(reservation.getRestaurantId()).orElse(null)
                : null;
    }

    /**
     * [어드민] 예약 상태 변경 — 입금 대기와 확정은 예약의 결제 조건을 따른다. CANCELED 진입 시 유저 취소와
     * 동일한 환불 규칙(진행중 취소만 복원)을 상태 전이와 같은 트랜잭션에서 적용한다(§8).
     */
    @Transactional
    public AdminReservationInfo changeStatusByAdmin(Long reservationId, ReservationStatus targetStatus) {
        // currentUserId()는 ROLE_USER 회원만 인정해(#208) 어드민 토큰이면 UNAUTHORIZED다 — 감사 기록용 어드민 식별자는
        // 인증 주체 유형을 구분하는 CurrentActorProvider로 읽고, 상태 전이 전에 확보해 실패 시 변경이 시작되지 않게 한다.
        Long adminId = currentActorProvider.currentActor().subjectId();
        Reservation reservation = reservationRepository.findForUpdate(reservationId)
                .orElseThrow(() -> new BusinessException(ReservationErrorCode.NOT_FOUND));
        ReservationStatus fromStatus = reservation.getReservationStatus();
        PaymentStatus fromPaymentStatus = reservation.getPaymentStatus();
        Instant now = clock.instant();
        long returnedPoint = applyAdminStatus(reservation, targetStatus, now);
        // 관리자 조작 추적용 감사 기록.
        log.atInfo().addKeyValue("event", "reservation_status_changed").log("어드민 예약 상태 변경. adminId={}, reservationId={}, {} -> {}",
                adminId, reservationId, fromStatus, targetStatus);
        AdminReservationInfo info = toAdminInfo(reservation, findSummaryFor(reservation));
        adminStep(fromStatus, fromPaymentStatus, reservation, now)
                .ifPresent(step -> publishProgress(reservation, step, info.restaurantName(), returnedPoint));
        return info;
    }

    /** @return 이번에 되돌린 포인트. 복원하지 않았으면 0 */
    private long applyAdminStatus(Reservation reservation, ReservationStatus status, Instant now) {
        boolean refundable = (status == ReservationStatus.CANCELED || status == ReservationStatus.FAILED)
                && reservation.refundableOnCancel();
        PaymentStatus previous = reservation.getPaymentStatus();
        reservation.changeStatusByAdmin(status, now);
        if (reservation.getPaymentStatus() != previous) {
            log.atInfo().addKeyValue("event", "payment_status_changed").log("예약 처리로 결제 상태 변경");
        }
        return restoreUsedPointIfRefundable(reservation, refundable);
    }

    /**
     * 어드민 상태 변경이 예약자에게 알릴 진행 단계인지 판정한다. 같은 상태로의 변경과, 이미 입금된 예약을 정정하려고
     * 상태를 되돌렸다 다시 올리는 변경은 알리지 않는다 — 예약자에게는 새 소식이 아니다.
     *
     * <p>입금 대기 중인 예약을 기한이 지난 뒤 취소하면 입금 기한 경과로, 그 밖의 어드민 취소는 식당 사정으로 본다.
     * 기한이 지난 예약을 자동으로 취소하는 처리는 없어, 어드민의 취소가 그 사건이다.
     */
    private static Optional<Step> adminStep(ReservationStatus fromStatus, PaymentStatus fromPaymentStatus,
                                            Reservation reservation, Instant now) {
        ReservationStatus status = reservation.getReservationStatus();
        if (fromStatus == status) {
            return Optional.empty();
        }
        boolean unpaid = fromPaymentStatus == PaymentStatus.PENDING;
        return switch (status) {
            case CONTACTING -> unpaid && fromStatus == ReservationStatus.REQUESTED
                    ? Optional.of(Step.CONTACTING) : Optional.empty();
            case AWAITING_PAYMENT -> Optional.of(Step.PAYMENT_REQUESTED);
            case CONFIRMED -> unpaid ? Optional.of(Step.CONFIRMED) : Optional.empty();
            // 대안을 다시 제시했으면 대안 화면으로 안내해야 하므로 일반 실패로 알린다
            case FAILED -> Optional.of(reservation.bookedFromAlternative() && !reservation.hasAlternatives()
                    ? Step.ALTERNATIVE_FAILED : Step.FAILED);
            case CANCELED -> canceledStep(fromStatus, reservation, now);
            case REQUESTED, VISITED -> Optional.empty();
        };
    }

    private static Optional<Step> canceledStep(ReservationStatus fromStatus, Reservation reservation, Instant now) {
        if (fromStatus == ReservationStatus.VISITED) {
            return Optional.empty();
        }
        boolean expired = fromStatus == ReservationStatus.AWAITING_PAYMENT
                && reservation.getPaymentDeadline() != null && !now.isBefore(reservation.getPaymentDeadline());
        return Optional.of(expired ? Step.PAYMENT_EXPIRED : Step.CANCELED_BY_RESTAURANT);
    }

    private void publishProgress(Reservation reservation, Step step, String restaurantName, long returnedPoint) {
        eventPublisher.publishEvent(new ReservationProgressEvent(
                reservation.getId(), reservation.getUserId(), step, restaurantName,
                reservation.getReservedAt(), reservation.getPaymentDeadline(), returnedPoint));
    }

    /**
     * [어드민] 환불 완료 처리 — 운영이 송금을 마친 뒤 실제 환불 금액을 입력하면 금액과 처리 시각을 기록하고, 같은
     * 트랜잭션에서 환불 완료 단계를 발행해 예약자에게 그 금액으로 알림이 가게 한다. 송금 자체는 서버가 하지 않는다.
     */
    @Transactional
    public AdminReservationInfo completeRefundByAdmin(Long reservationId, long refundedAmount) {
        Long adminId = currentActorProvider.currentActor().subjectId();
        Reservation reservation = reservationRepository.findForUpdate(reservationId)
                .orElseThrow(() -> new BusinessException(ReservationErrorCode.NOT_FOUND));
        reservation.completeRefund(refundedAmount, clock.instant());
        // 관리자 조작 추적용 감사 기록.
        log.atInfo().addKeyValue("event", "refund_completed").log("어드민 환불 완료 처리. adminId={}, reservationId={}, refundedAmount={}",
                adminId, reservationId, refundedAmount);
        AdminReservationInfo info = toAdminInfo(reservation, findSummaryFor(reservation));
        eventPublisher.publishEvent(new ReservationProgressEvent(
                reservation.getId(), reservation.getUserId(), Step.REFUND_COMPLETED, info.restaurantName(),
                reservation.getReservedAt(), reservation.getPaymentDeadline(), 0L, refundedAmount));
        return info;
    }

    /**
     * [어드민] 실패 처리와 기존 사용 포인트 복원, 대안 식당(0~3곳) 등록을 함께 커밋한다. 이미 실패한 예약이면 대안 식당만
     * 교체하고 실패 시각(대안 유효기간 기준)은 바꾸지 않는다.
     */
    @Transactional
    public ReservationAlternativesInfo setAlternativesByAdmin(Long id, List<Long> ids) {
        Long adminId = currentActorProvider.currentActor().subjectId();
        Reservation original = reservationRepository.findForUpdate(id)
                .orElseThrow(() -> new BusinessException(ReservationErrorCode.NOT_FOUND));
        ReservationStatus fromStatus = original.getReservationStatus();
        PaymentStatus fromPaymentStatus = original.getPaymentStatus();
        Instant now = clock.instant();
        long returnedPoint = applyAdminStatus(original, ReservationStatus.FAILED, now);
        original.replaceAlternatives(ids);
        if (!ids.isEmpty() && restaurantPort.countActiveByIds(ids) != ids.size()) {
            throw new BusinessException(ReservationErrorCode.INVALID_ALTERNATIVES);
        }
        log.atInfo().addKeyValue("event", "reservation_alternatives_registered").log("예약 실패 대안 등록. adminId={}, reservationId={}, restaurantCount={}", adminId, id, ids.size());
        adminStep(fromStatus, fromPaymentStatus, original, now).ifPresent(step -> publishProgress(
                original, step, restaurantNameOf(original, findSummaryFor(original)), returnedPoint));
        return alternatives(original);
    }

    @Transactional(readOnly = true)
    public ReservationAlternativesInfo getAlternativesByAdmin(Long id) {
        Reservation original = reservationRepository.findById(id)
                .orElseThrow(() -> new BusinessException(ReservationErrorCode.NOT_FOUND));
        return alternatives(original);
    }

    /**
     * 실패한 내 예약의 대안 화면 정보. 실패 처리 후 24시간이 지났으면 만료로 표시하고 대안 식당을 비운다 — 예약 자체는
     * 실패 상태로 남고 포인트도 다시 처리하지 않는다. 열람만으로는 작성 시작 기록을 남기지 않는다.
     */
    @Transactional(readOnly = true)
    public ReservationAlternativesResponse getMyAlternatives(Long id) {
        Long userId = currentUserProvider.currentUserId();
        Reservation original = reservationRepository.findById(id).filter(row -> row.ownedBy(userId))
                .orElseThrow(() -> new BusinessException(ReservationErrorCode.NOT_FOUND));
        requireFailed(original);
        boolean expired = !original.alternativesOpenAt(clock.instant());
        ReservationAlternativesInfo registered = alternatives(original);
        ReservationAlternativesInfo shown = expired
                ? new ReservationAlternativesInfo(List.of(), registered.rebookedReservationId())
                : registered;
        Instant startedAt = rebookEntryRepository.findById(id).map(ReservationRebookEntry::getStartedAt).orElse(null);
        boolean sameRestaurantAvailable = original.getReservationType() == ReservationType.ANYWHERE
                || restaurantPort.existsActiveById(original.getRestaurantId());
        return new ReservationAlternativesResponse(toDetailResponse(original),
                ReservationAlternativesResponse.Alternatives.from(shown),
                original.getFailedAt(), original.alternativesExpiresAt(), expired, startedAt,
                sameRestaurantAvailable, reservationRepository.findRejectedTimesInRebookChain(id));
    }

    /**
     * 같은 식당 재요청 작성을 시작한다(대안 화면의 `다른 시간으로 예약하기`). 유효기간 안에서만 시작할 수 있고, 서버
     * 시각으로 시작 기록을 남기며 작성 증명(rebookToken)을 준다. 이 증명을 가진 작성 화면은 작성 중 만료돼도 제출할 수 있다.
     * 유효기간 안에 다시 호출하면 같은 기록과 증명을 주고, 만료 뒤에는 이전 기록이 있어도 항상 만료로 거절한다.
     * 재요청 자리를 차지한 예약(진행 중·실패·관리자 취소 등)이 있으면 증명 없이 그 예약 ID를 알려 준다. 고객이 재요청을 직접
     * 취소해 자리가 비었으면 유효기간 안에서 새 작성 시각과 새 증명을 발급한다(이전 증명은 다시 쓰이지 않는다).
     */
    @Transactional
    public RebookStartResponse startRebook(Long id) {
        Long userId = currentUserProvider.currentUserId();
        lockActiveReserver(userId);   // 재요청 제출과 같은 순서(회원 → 실패 예약)로 잠근다
        Reservation original = reservationRepository.findOwnedForUpdate(id, userId)
                .orElseThrow(() -> new BusinessException(ReservationErrorCode.NOT_FOUND));
        requireFailed(original);
        List<LocalDateTime> rejectedTimes = reservationRepository.findRejectedTimesInRebookChain(id);
        Optional<Reservation> rebooked = reservationRepository.findActiveRebook(id);
        if (rebooked.isPresent()) {
            // 재요청 자리를 차지한 예약으로 안내만 한다 — 새 작성 증명은 내주지 않는다
            Instant startedAt = rebookEntryRepository.findById(id).map(ReservationRebookEntry::getStartedAt).orElse(null);
            return new RebookStartResponse(toDetailResponse(original), rejectedTimes, startedAt, null,
                    original.alternativesExpiresAt(), rebooked.get().getId());
        }
        Instant now = clock.instant();
        if (!original.alternativesOpenAt(now)) {
            // 만료 뒤 새 작성 시작은 예전에 시작한 기록이 있어도 거절한다. 만료 전에 받은 증명을 가진 화면만 제출할 수 있다
            throw new BusinessException(ReservationErrorCode.ALTERNATIVES_EXPIRED);
        }
        requireRebookableRestaurant(original);
        ReservationRebookEntry entry = rebookEntryRepository.findById(id).orElseGet(() -> {
            log.atInfo().addKeyValue("event", "reservation_retry_started").log("예약 재요청 작성 시작. reservationId={}", id);
            return rebookEntryRepository.save(ReservationRebookEntry.start(original, now));
        });
        if (entry.consumed()) {
            // 앞선 작성으로 만든 재요청을 고객이 취소해 자리가 비었다 — 새 작성으로 보고 새 증명을 준다(24시간은 늘지 않는다)
            log.atInfo().addKeyValue("event", "reservation_retry_started").log("예약 재요청 다시 작성 시작. reservationId={}, releasedReservationId={}", id,
                    entry.getConsumedReservationId());
            entry.restart(now);
        }
        return new RebookStartResponse(toDetailResponse(original), rejectedTimes, entry.getStartedAt(),
                entry.getToken(), original.alternativesExpiresAt(), null);
    }

    private void requireFailed(Reservation reservation) {
        if (reservation.getReservationStatus() != ReservationStatus.FAILED) {
            throw new BusinessException(ReservationErrorCode.INVALID_PAYMENT_TRANSITION);
        }
    }

    private void requireRebookableRestaurant(Reservation original) {
        if (original.getReservationType() == ReservationType.STANDARD
                && !restaurantPort.existsActiveById(original.getRestaurantId())) {
            throw new BusinessException(ReservationErrorCode.RESTAURANT_NOT_FOUND);
        }
    }

    private ReservationAlternativesInfo alternatives(Reservation original) {
        List<ReservationAlternativesInfo.Restaurant> cards = restaurantPort
                .findActiveDetails(original.getAlternativeRestaurantIds()).stream()
                .map(r -> new ReservationAlternativesInfo.Restaurant(
                        r.id(), r.name(), r.area(), r.foodCategory(), r.rating(), r.imageUrls()))
                .toList();
        return new ReservationAlternativesInfo(cards,
                reservationRepository.findActiveRebook(original.getId()).map(Reservation::getId).orElse(null));
    }

    /**
     * 실패한 예약과 같은 식당에 새 예약을 요청한다. 실패한 예약 한 건의 재요청 자리는 하나이고, 같은 내용의 재전송은 이미 만든
     * 예약을 돌려준다. 새 요청이 다시 실패하면 그 실패 예약에서 다음 재요청을 하므로 횟수 제한은 없다.
     *
     * <p>고객이 재요청을 확정·입금 전에 직접 취소하면 자리가 비어 다시 요청할 수 있다. 이때는 취소 뒤 작성을 다시 시작해 받은 새
     * 증명이 있어야 새 예약을 만든다. 증명이 없거나 이미 쓴 증명이면 취소 전 요청의 늦은 재전송으로 보고, 같은 내용이면 취소된
     * 예약을 그대로 돌려준다(새 예약·포인트 차감 없음).
     *
     * <p>유효기간(실패 처리 후 24시간) 안이거나, 그 안에 작성을 시작하며 받은 작성 증명을 함께 보내야 한다. 같은 흐름에서 거절된 정확한
     * 날짜·시간은 받지 않는다. 실패한 예약의 포인트는 실패 처리 때 이미 복원됐고, 이번 요청에는 사용자가 고른 포인트만
     * 같은 트랜잭션에서 차감한다(잔액 부족이면 예약도 저장하지 않는다).
     */
    @Transactional
    public ReservationResponse rebook(Long id, RebookReservationRequest request) {
        Long userId = currentUserProvider.currentUserId();
        lockActiveReserver(userId);
        Reservation original = reservationRepository.findOwnedForUpdate(id, userId)
                .orElseThrow(() -> new BusinessException(ReservationErrorCode.NOT_FOUND));
        requireFailed(original);
        Reservation.RebookDraft draft = toDraft(original, request);
        Optional<Reservation> existing = reservationRepository.findActiveRebook(id);
        if (existing.isPresent()) {
            // 같은 내용의 재전송만 이미 만든 예약을 돌려준다. 그 예약도 실패했다면 그 예약에서 다시 요청해야 한다
            Reservation child = existing.get();
            if (child.sameRequestAs(draft)) {
                if (child.getReservationStatus() == ReservationStatus.FAILED) {
                    throw new BusinessException(ReservationErrorCode.REBOOKING_CONFLICT);
                }
                return toResponse(child);
            }
            // 고객이 취소한 이전 재요청의 늦은 재전송이면 취소된 그 예약을 돌려준다(새 예약·차감 없음)
            return findReleasedResend(id, draft).map(this::toResponse)
                    .orElseThrow(() -> new BusinessException(ReservationErrorCode.REBOOKING_CONFLICT));
        }
        Optional<ReservationRebookEntry> entry = rebookEntryRepository.findById(id);
        boolean proven = entry.map(e -> e.usableBy(request.rebookToken())).orElse(false);
        boolean open = original.alternativesOpenAt(clock.instant());
        if (!proven) {
            List<Reservation> released = reservationRepository
                    .findByOriginalReservationIdAndRebookReleasedAtIsNotNullOrderByIdDesc(id);
            if (!released.isEmpty()) {
                // 고객이 취소한 재요청 뒤인데 새 작성의 증명이 없다 — 취소 전 요청의 늦은 재전송이면 그 예약을 그대로 돌려준다
                Optional<Reservation> resent = released.stream().filter(child -> child.sameRequestAs(draft)).findFirst();
                if (resent.isPresent()) {
                    return toResponse(resent.get());
                }
                throw new BusinessException(open ? ReservationErrorCode.REBOOK_RESTART_REQUIRED
                        : ReservationErrorCode.ALTERNATIVES_EXPIRED);
            }
            if (!open) {
                // 만료 뒤에는 유효기간 안에 작성을 시작한 화면(아직 쓰지 않은 작성 증명 보유)의 제출만 받는다
                throw new BusinessException(ReservationErrorCode.ALTERNATIVES_EXPIRED);
            }
        }
        if (isRejected(reservationRepository.findRejectedTimesInRebookChain(id), draft.reservedAt())) {
            throw new BusinessException(ReservationErrorCode.REJECTED_TIME);
        }
        Reservation child = original.rebook(draft, LocalDateTime.now(clock));
        requireRebookableRestaurant(child);
        Reservation saved = reservationRepository.save(child);
        entry.ifPresent(e -> e.consume(saved.getId()));   // 이 작성의 증명은 소진 — 이 요청 뒤에는 재전송으로만 쓰인다
        log.atInfo().addKeyValue("event", "reservation_retry_submitted").log("예약 재요청 접수. originalReservationId={}, reservationId={}", id, saved.getId());
        return completeCreation(userId, saved);
    }

    /** 고객이 취소해 자리를 내준 재요청 중 이번 요청과 같은 내용(가장 최근 것)을 찾는다. */
    private Optional<Reservation> findReleasedResend(Long id, Reservation.RebookDraft draft) {
        return reservationRepository.findByOriginalReservationIdAndRebookReleasedAtIsNotNullOrderByIdDesc(id).stream()
                .filter(child -> child.sameRequestAs(draft)).findFirst();
    }

    /** 방문 일시는 분 단위로 비교한다 — 초·소수 초만 바꿔 거절된 시간을 다시 요청하지 못하게 한다. */
    private static boolean isRejected(List<LocalDateTime> rejectedTimes, LocalDateTime reservedAt) {
        LocalDateTime minute = reservedAt.truncatedTo(ChronoUnit.MINUTES);
        return rejectedTimes.stream().anyMatch(time -> time.truncatedTo(ChronoUnit.MINUTES).equals(minute));
    }

    /**
     * 예약자명·인원을 생략한 이전 버전 요청은 실패한 예약의 값을 그대로 쓴다. 금액은 재전송 판별 전에 검증해
     * 조작된 금액이 성공 응답을 받지 않게 하고, 재전송 비교가 흔들리지 않도록 이름은 앞뒤 공백을, 빈 요청사항은 없음으로 맞춘다.
     */
    private Reservation.RebookDraft toDraft(Reservation original, RebookReservationRequest request) {
        long usedPoint = request.usedPoint();
        long amount = Reservation.BASE_FEE - usedPoint;
        if (request.amount() != null && request.amount() != amount) {
            throw new BusinessException(ReservationErrorCode.AMOUNT_MISMATCH);
        }
        // 저장 컬럼(DATETIME(6))과 같은 정밀도로 맞춰야 재전송을 같은 요청으로 판별한다
        LocalDateTime reservedAt = request.reservedAt().truncatedTo(ChronoUnit.MICROS);
        if (!request.hasReservationInfo()) {
            return new Reservation.RebookDraft(original.getReserverName(), reservedAt,
                    original.getAdultCount(), original.getTeenCount(), original.getChildCount(),
                    original.getRequestNote(), usedPoint, amount);
        }
        String note = request.requestNote();
        return new Reservation.RebookDraft(request.reserverName().strip(), reservedAt,
                request.adultCount(), request.teenCount(), request.childCount(),
                (note == null || note.isBlank()) ? null : note, usedPoint, amount);
    }

    /** 입금 대기 중이고 입금 기한이 {@code after} 뒤, {@code until} 이전(포함)인 예약. */
    @Transactional(readOnly = true)
    public List<ReservationReminderInfo> findAwaitingPaymentByDeadline(Instant after, Instant until) {
        return toReminderInfos(reservationRepository.findByStatusAndPaymentDeadline(
                ReservationStatus.AWAITING_PAYMENT, after, until));
    }

    /** 확정 상태이고 방문 일시가 {@code from} 이상 {@code to} 미만인 예약. */
    @Transactional(readOnly = true)
    public List<ReservationReminderInfo> findConfirmedByVisit(LocalDateTime from, LocalDateTime to) {
        return toReminderInfos(reservationRepository.findByStatusAndReservedAt(
                ReservationStatus.CONFIRMED, from, to));
    }

    /** 방문을 마친 등록 식당 예약 중 방문 일시가 {@code from} 이상 {@code to} 미만인 예약. */
    @Transactional(readOnly = true)
    public List<ReservationReminderInfo> findVisitedStandardByVisit(LocalDateTime from, LocalDateTime to) {
        return toReminderInfos(reservationRepository.findByStatusAndReservedAt(
                        ReservationStatus.VISITED, from, to).stream()
                .filter(reservation -> reservation.getReservationType() == ReservationType.STANDARD)
                .toList());
    }

    private List<ReservationReminderInfo> toReminderInfos(List<Reservation> reservations) {
        Map<Long, RestaurantInfo> summaries = fetchRestaurantSummaries(reservations);
        return reservations.stream()
                .map(reservation -> new ReservationReminderInfo(
                        reservation.getId(), reservation.getUserId(),
                        restaurantNameOf(reservation, findSummary(summaries, reservation)),
                        reservation.getReservedAt(), reservation.getPaymentDeadline()))
                .toList();
    }

    /** 유형별 식당명 — ANYWHERE는 예약에 저장한 이름, STANDARD는 식당 요약의 이름(식당이 없으면 대체값). */
    private static String restaurantNameOf(Reservation reservation, RestaurantInfo summary) {
        if (reservation.getReservationType() == ReservationType.ANYWHERE) {
            return reservation.getRestaurantName();
        }
        return summary == null ? UNKNOWN_RESTAURANT_NAME : summary.name();
    }

    /** [어드민] 예약 목록 — 전체 사용자 대상 offset 페이지네이션(최신순). statusFilter가 null이면 전체(coding-style §4-2). */
    @Transactional(readOnly = true)
    public Page<AdminReservationInfo> findPageByAdmin(ReservationStatus statusFilter, int page, int size) {
        Pageable pageable = PageRequest.of(Math.max(page, 0), normalizeSize(size),
                Sort.by(Sort.Direction.DESC, "id"));
        Page<Reservation> reservations = (statusFilter == null)
                ? reservationRepository.findAll(pageable)
                : reservationRepository.findByReservationStatus(statusFilter, pageable);
        Map<Long, RestaurantInfo> summaries = fetchRestaurantSummaries(reservations.getContent());
        return reservations.map(reservation -> toAdminInfo(reservation, findSummary(summaries, reservation)));
    }

    /**
     * [어드민] 예약자 정보 조회 — 교차 조회 담당 규칙(§5-3: 예약의 예약자 조회는 reservation 담당)에 따라
     * 여기서 {@link UserPort}로 enrich한다. 예약자가 없으면(탈퇴 등) RESERVER_NOT_FOUND.
     */
    @Transactional(readOnly = true)
    public UserInfo findReserverByAdmin(Long reservationId) {
        Reservation reservation = reservationRepository.findById(reservationId)
                .orElseThrow(() -> new BusinessException(ReservationErrorCode.NOT_FOUND));
        return userPort.findById(reservation.getUserId())
                .orElseThrow(() -> new BusinessException(ReservationErrorCode.RESERVER_NOT_FOUND));
    }

    /** 어드민 전달용 요약 변환 — 유형별 식당 표시 정보 해석은 사용자향 응답과 같은 규칙을 따른다. */
    private AdminReservationInfo toAdminInfo(Reservation reservation, RestaurantInfo summary) {
        if (reservation.getReservationType() == ReservationType.ANYWHERE) {
            return toAdminInfo(reservation,
                    reservation.getRestaurantName(), null, reservation.getRestaurantAddress());
        }
        if (summary == null) {
            return toAdminInfo(reservation, UNKNOWN_RESTAURANT_NAME, null, null);
        }
        return toAdminInfo(
                reservation,
                summary.name(),
                summary.thumbnailImageReference(),
                summary.address());
    }

    private AdminReservationInfo toAdminInfo(Reservation reservation, String restaurantName,
                                             ImageReference restaurantImageReference,
                                             String restaurantAddress) {
        return new AdminReservationInfo(
                reservation.getId(),
                reservation.getUserId(),
                reservation.getReservationType(),
                reservation.getReserverName(),
                reservation.getRestaurantId(),
                restaurantName,
                restaurantImageReference,
                restaurantAddress,
                reservation.getReservedAt(),
                reservation.getAdultCount(),
                reservation.getTeenCount(),
                reservation.getChildCount(),
                reservation.getRequestNote(),
                reservation.getReservationStatus(),
                reservation.getPaymentStatus(),
                reservation.getUsedPoint(),
                reservation.getAmount(),
                reservation.confirmDDay(),
                reservation.getPaymentWaitStartedAt(),
                reservation.getPaymentDeadline(),
                reservation.getRefundedAmount(),
                reservation.getRefundedAt());
    }

    private MediaProjection loadThumbnailProjection(Collection<ImageReference> references) {
        List<MediaImageRequest> requests = references.stream()
                .filter(Objects::nonNull)
                .map(ImageReference::assetId)
                .filter(Objects::nonNull)
                .map(assetId -> new MediaImageRequest(
                        assetId, MediaImageRole.RESTAURANT_THUMBNAIL))
                .distinct()
                .toList();
        if (requests.isEmpty()) {
            return MediaProjection.empty();
        }
        return new MediaProjection(mediaPort.findImages(requests));
    }

    private List<ImageReference> referenceList(ImageReference reference) {
        return reference == null ? List.of() : List.of(reference);
    }

    private ProjectedImage projectThumbnail(
            ImageReference reference,
            MediaProjection mediaProjection
    ) {
        MediaImage mediaImage = reference == null || reference.assetId() == null
                ? null : mediaProjection.find(reference);
        MediaImageSelection selection = MediaImageSelection.from(reference, mediaImage);
        return new ProjectedImage(selection.url(), selection.image());
    }

    /**
     * 입금 안내 알림 저장과 같은 트랜잭션에서 입금 기한을 확정한다(후불 결제 정책: 결제 안내 시각부터 24시간).
     *
     * <p>호출자 트랜잭션에 반드시 참여한다(MANDATORY) — 따로 커밋되면 안내 저장이 실패해도 기한이 확정된다. 어드민 상태
     * 변경과 같은 예약 행 잠금으로 줄을 세워, 확정·취소와 동시에 와도 이미 끝난 예약은 바꾸지 않는다. 예약이 없을 때도
     * 예외 대신 empty다 — 예외는 호출자 트랜잭션 전체를 롤백 전용으로 만든다.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<Instant> recordPaymentNotice(Long reservationId) {
        // 읽기 전용 트랜잭션에서는 확정 기한이 반영되지 않고 조용히 사라질 수 있다
        if (TransactionSynchronizationManager.isCurrentTransactionReadOnly()) {
            throw new IllegalStateException("입금 기한 확정은 쓰기 가능한 호출자 트랜잭션에서만 부를 수 있다");
        }
        // 호출자가 같은 트랜잭션에서 이 예약을 먼저 읽었어도 잠근 행의 최신 값으로 판단한다(다른 트랜잭션의 확정을 덮어쓰지 않게)
        Optional<Reservation> found = reservationRepository.findForUpdateRefreshed(reservationId);
        if (found.isEmpty()) {
            log.atWarn().addKeyValue("event", "payment_notice_skipped").log("입금 안내 대상 예약이 없음. reservationId={}", reservationId);
            return Optional.empty();
        }
        Reservation reservation = found.get();
        boolean firstNotice = !reservation.paymentNoticeRecorded();
        Optional<Instant> deadline = reservation.recordPaymentNotice(clock.instant());
        if (deadline.isEmpty()) {
            log.atInfo().addKeyValue("event", "payment_notice_skipped").log("입금 대기가 아니라 입금 기한을 확정하지 않음. reservationId={}, status={}, paymentStatus={}",
                    reservationId, reservation.getReservationStatus(), reservation.getPaymentStatus());
        } else if (firstNotice && reservation.paymentNoticeRecorded()) {
            log.atInfo().addKeyValue("event", "payment_notice_recorded").log("입금 안내 기준 입금 기한 기록(호출자 커밋 전). reservationId={}, deadline={}", reservationId, deadline.get());
        }
        return deadline;
    }

    private record MediaProjection(Map<MediaImageRequest, MediaImage> images) {

        private MediaProjection {
            images = Map.copyOf(images);
        }

        private static MediaProjection empty() {
            return new MediaProjection(Map.of());
        }

        private MediaImage find(ImageReference reference) {
            return images.get(new MediaImageRequest(
                    reference.assetId(), MediaImageRole.RESTAURANT_THUMBNAIL));
        }
    }

    private record ProjectedImage(String url, MediaImage image) {

        private static ProjectedImage empty() {
            return new ProjectedImage(null, null);
        }
    }
}
