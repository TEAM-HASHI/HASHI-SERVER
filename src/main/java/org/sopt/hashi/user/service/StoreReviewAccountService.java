package org.sopt.hashi.user.service;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import org.sopt.hashi.auth.StoreReviewAccount;
import org.sopt.hashi.restaurant.RestaurantPort;
import org.sopt.hashi.user.collection.domain.CollectionColor;
import org.sopt.hashi.user.collection.domain.CollectionVisibility;
import org.sopt.hashi.user.collection.domain.RestaurantCollection;
import org.sopt.hashi.user.collection.domain.RestaurantCollectionRepository;
import org.sopt.hashi.user.domain.MemberPhoneVerification;
import org.sopt.hashi.user.domain.MemberPhoneVerificationRepository;
import org.sopt.hashi.user.domain.UserRepository;
import org.sopt.hashi.user.recent.domain.RecentRestaurant;
import org.sopt.hashi.user.recent.domain.RecentRestaurantRepository;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@ConditionalOnProperty(name = "hashi.auth.review.enabled", havingValue = "true")
class StoreReviewAccountService implements StoreReviewAccount {
    private static final String EMAIL = "store-review@hashi.invalid";
    private static final String PHONE = "00000000000";
    private static final String NICKNAME = "HASHI 심사 계정";
    private final JdbcTemplate jdbc;
    private final UserRepository users;
    private final MemberPhoneVerificationRepository phones;
    private final RestaurantCollectionRepository collections;
    private final RecentRestaurantRepository recent;
    private final RestaurantPort restaurants;

    StoreReviewAccountService(JdbcTemplate jdbc, UserRepository users, MemberPhoneVerificationRepository phones,
                              RestaurantCollectionRepository collections, RecentRestaurantRepository recent,
                              RestaurantPort restaurants) {
        this.jdbc = jdbc;
        this.users = users;
        this.phones = phones;
        this.collections = collections;
        this.recent = recent;
        this.restaurants = restaurants;
    }

    @Override
    @Transactional
    public boolean prepare() {
        // 다중 인스턴스의 동시 첫 로그인도 한 행에서 직렬화한다. 고유 키가 충돌해도 기존 회원은 변경하지 않는다.
        jdbc.update("""
                INSERT INTO users (id, nickname, name_eng, birth_date, phone, email, created_at, updated_at)
                VALUES (?, ?, 'Hashi Demo', '1995-01-01', ?, ?, UTC_TIMESTAMP(6), UTC_TIMESTAMP(6))
                ON DUPLICATE KEY UPDATE id = id
                """, USER_ID, NICKNAME, PHONE, EMAIL);
        if (users.findByIdForUpdate(USER_ID)
                .filter(user -> EMAIL.equals(user.getEmail()) && PHONE.equals(user.getPhone())
                        && NICKNAME.equals(user.getNickname()))
                .isEmpty()) {
            return false;
        }

        if (!phones.existsByPhoneAndVerifiedTrue(PHONE)) {
            var phone = phones.findByPhone(PHONE).orElseGet(() -> new MemberPhoneVerification(PHONE));
            phone.verify();
            phones.save(phone);
        }
        if (collections.countByUserId(USER_ID) != 0) {
            return true;
        }
        List<Long> ids = restaurants.findFirstActiveIds(3);
        if (ids.isEmpty()) {
            return true;
        }
        var collection = RestaurantCollection.create(USER_ID, "가보고 싶은 맛집", CollectionColor.ORANGE,
                "심사용 샘플", CollectionVisibility.PRIVATE);
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        for (int i = 0; i < ids.size(); i++) {
            collection.save(ids.get(i));
            recent.save(new RecentRestaurant(USER_ID, ids.get(i), now.minusHours(i + 1)));
        }
        // 샘플은 공개 저장 수와 회원 가입·포인트·알림 이벤트에 반영하지 않는다.
        collections.save(collection);
        return true;
    }
}
