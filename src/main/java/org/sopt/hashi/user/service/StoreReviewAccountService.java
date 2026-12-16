package org.sopt.hashi.user.service;

import java.time.LocalDate;
import org.sopt.hashi.auth.StoreReviewAccount;
import org.sopt.hashi.user.collection.domain.CollectionColor;
import org.sopt.hashi.user.collection.domain.CollectionVisibility;
import org.sopt.hashi.user.collection.domain.RestaurantCollection;
import org.sopt.hashi.user.collection.domain.RestaurantCollectionRepository;
import org.sopt.hashi.user.domain.MemberPhoneVerification;
import org.sopt.hashi.user.domain.MemberPhoneVerificationRepository;
import org.sopt.hashi.user.domain.User;
import org.sopt.hashi.user.domain.UserRepository;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@ConditionalOnProperty(name = "hashi.auth.review.enabled", havingValue = "true")
class StoreReviewAccountService implements StoreReviewAccount {
    private static final String EMAIL = "store-review@hashi.invalid";
    private static final String PHONE = "00000000000";
    private static final String NICKNAME = "HASHI 심사 계정";
    private final UserRepository users;
    private final MemberPhoneVerificationRepository phones;
    private final RestaurantCollectionRepository collections;

    StoreReviewAccountService(UserRepository users, MemberPhoneVerificationRepository phones,
                              RestaurantCollectionRepository collections) {
        this.users = users;
        this.phones = phones;
        this.collections = collections;
    }

    @Override
    @Transactional
    public long prepare(Long linkedUserId) {
        // 기존 회원은 auth의 전용 연결로만 찾는다. 가입 보상·알림 이벤트는 발행하지 않는다.
        User user = linkedUserId == null
                ? users.saveAndFlush(User.onboard(NICKNAME, "Hashi Demo", LocalDate.of(1995, 1, 1), PHONE, EMAIL, null))
                : users.findByIdForUpdate(linkedUserId).orElse(null);
        if (user == null || !EMAIL.equals(user.getEmail()) || !PHONE.equals(user.getPhone())
                || !NICKNAME.equals(user.getNickname())) {
            return 0;
        }
        if (!phones.existsByPhoneAndVerifiedTrue(PHONE)) {
            var phone = phones.findByPhone(PHONE).orElseGet(() -> new MemberPhoneVerification(PHONE));
            phone.verify();
            phones.save(phone);
        }
        var collection = collections.findByUserIdAndName(user.getId(), StoreReviewRestaurants.COLLECTION_NAME)
                .orElseGet(() -> collections.save(RestaurantCollection.create(user.getId(),
                        StoreReviewRestaurants.COLLECTION_NAME, CollectionColor.ORANGE, "심사용 샘플",
                        CollectionVisibility.PRIVATE)));
        return StoreReviewRestaurants.isDefaultCollection(collection, user.getId()) ? user.getId() : 0;
    }
}
