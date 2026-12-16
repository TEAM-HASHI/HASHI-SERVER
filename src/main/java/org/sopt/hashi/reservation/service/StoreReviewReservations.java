package org.sopt.hashi.reservation.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import org.sopt.hashi.auth.AppSessionPort;
import org.sopt.hashi.auth.CurrentUserProvider;
import org.sopt.hashi.media.MediaPort;
import org.sopt.hashi.reservation.ReservationStatus;
import org.sopt.hashi.reservation.code.ReservationErrorCode;
import org.sopt.hashi.reservation.dto.CreateAnywhereReservationRequest;
import org.sopt.hashi.reservation.dto.CreateReservationRequest;
import org.sopt.hashi.reservation.dto.ReservationDetailResponse;
import org.sopt.hashi.reservation.dto.ReservationListResponse;
import org.sopt.hashi.reservation.dto.ReservationResponse;
import org.sopt.hashi.reservation.dto.ReservationStatusFilter;
import org.sopt.hashi.restaurant.RestaurantPort;
import org.sopt.hashi.shared.error.BusinessException;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Service;

/** 세션별로 최대 50건. 최초 변경 후 24시간 안에 입력 정보를 지우며 후속 요청으로 만료를 연장하지 않는다. */
@Service
@ConditionalOnProperty(name = "hashi.auth.review.enabled", havingValue = "true")
class StoreReviewReservations implements MemberReservations {
    private static final String PREFIX = "review:reservations:";
    private static final RedisScript<Long> ADD = RedisScript.of("""
            local n = redis.call('HLEN', KEYS[1]) - redis.call('HEXISTS', KEYS[1], '1')
            if n >= 50 then return 0 end
            if redis.call('HSETNX', KEYS[1], ARGV[1], ARGV[2]) == 0 then return -1 end
            if redis.call('TTL', KEYS[1]) == -1 then redis.call('EXPIRE', KEYS[1], 86400) end
            return 1
            """, Long.class);
    // 기본 예시(1)는 취소 시에만 저장한다. 일반 신청은 조회한 원본과 일치해야 취소한다.
    private static final RedisScript<Long> CANCEL = RedisScript.of("""
            local old = redis.call('HGET', KEYS[1], ARGV[1])
            if not old and ARGV[1] ~= '1' then return -1 end
            if old and old ~= ARGV[2] then return 0 end
            redis.call('HSET', KEYS[1], ARGV[1], ARGV[3])
            if redis.call('TTL', KEYS[1]) == -1 then redis.call('EXPIRE', KEYS[1], 86400) end
            return 1
            """, Long.class);

    private final AppSessionPort sessions;
    private final StringRedisTemplate redis;
    private final ObjectMapper mapper;
    private final Clock clock;
    private final CurrentUserProvider user;
    private final ReservationDrafts drafts;

    StoreReviewReservations(AppSessionPort sessions, StringRedisTemplate redis, ObjectMapper mapper,
                            @Qualifier("japanClock") Clock clock, CurrentUserProvider user,
                            RestaurantPort restaurants, MediaPort media) {
        this.user = user;
        this.drafts = new ReservationDrafts(restaurants, media);
        this.sessions = sessions;
        this.redis = redis;
        this.mapper = mapper;
        this.clock = clock;
    }

    @Override
    public ReservationResponse create(CreateReservationRequest request) {
        return save(drafts.detail(drafts.standard(user.currentUserId(), request)));
    }

    @Override
    public ReservationResponse createAnywhere(CreateAnywhereReservationRequest request) {
        return save(drafts.detail(drafts.anywhere(user.currentUserId(), request)));
    }

    private ReservationResponse save(ReservationDetailResponse input) {
        String key = sessionKey();
        // 별도 발급 번호만 공유한다. 다른 기기에서 같은 번호로 자기 예약을 취소하는 것도 막는다.
        long id = redis.opsForValue().increment(PREFIX + "sequence") + StoreReviewReservation.SAMPLE_ID;
        var row = StoreReviewReservation.requested(id, input, LocalDateTime.now(clock));
        Long result = redis.execute(ADD, List.of(key), Long.toString(id), encode(row));
        if (Long.valueOf(0).equals(result)) {
            throw new BusinessException(ReservationErrorCode.REVIEW_LIMIT_REACHED);
        }
        if (!Long.valueOf(1).equals(result)) {
            throw new BusinessException(ReservationErrorCode.REVIEW_UNAVAILABLE);
        }
        return row.summary(LocalDate.now(clock));
    }

    @Override
    public ReservationResponse cancel(Long id) {
        String key = sessionKey();
        String original = redis.<String, String>opsForHash().get(key, Long.toString(id));
        var row = read(id, original);
        if (row.detail().reservationStatus() == ReservationStatus.CANCELED) {
            throw new BusinessException(ReservationErrorCode.ALREADY_CANCELED);
        }
        var canceled = row.canceled();
        Long result = redis.execute(CANCEL, List.of(key), Long.toString(id), original == null ? "" : original,
                encode(canceled));
        if (!Long.valueOf(1).equals(result)) {
            throw new BusinessException(Long.valueOf(0).equals(result)
                    ? ReservationErrorCode.ALREADY_CANCELED : ReservationErrorCode.NOT_FOUND);
        }
        return canceled.summary(LocalDate.now(clock));
    }

    @Override
    public ReservationDetailResponse getMyReservation(Long id) {
        return read(id, redis.<String, String>opsForHash().get(sessionKey(), Long.toString(id))).detail();
    }

    @Override
    public ReservationListResponse getMyReservations(Long cursor, Integer size, ReservationStatusFilter filter) {
        var entries = redis.<String, String>opsForHash().entries(sessionKey());
        var rows = new ArrayList<StoreReviewReservation>();
        entries.forEach((id, json) -> rows.add(read(Long.parseLong(id), json)));
        LocalDate today = LocalDate.now(clock);
        if (!entries.containsKey(Long.toString(StoreReviewReservation.SAMPLE_ID))) {
            rows.add(StoreReviewReservation.sample(today));
        }
        return StoreReviewReservation.page(rows, cursor, MemberReservations.normalizeSize(size), filter, today);
    }

    private String sessionKey() {
        return PREFIX + sessions.requireStoreReviewScope();
    }

    private StoreReviewReservation read(long id, String json) {
        if (json == null) {
            if (id == StoreReviewReservation.SAMPLE_ID) {
                return StoreReviewReservation.sample(LocalDate.now(clock));
            }
            throw new BusinessException(ReservationErrorCode.NOT_FOUND);
        }
        try {
            return mapper.readValue(json, StoreReviewReservation.class);
        } catch (JsonProcessingException failure) {
            throw new BusinessException(ReservationErrorCode.REVIEW_UNAVAILABLE);
        }
    }

    private String encode(StoreReviewReservation row) {
        try {
            return mapper.writeValueAsString(row);
        } catch (JsonProcessingException failure) {
            throw new BusinessException(ReservationErrorCode.REVIEW_UNAVAILABLE);
        }
    }
}
