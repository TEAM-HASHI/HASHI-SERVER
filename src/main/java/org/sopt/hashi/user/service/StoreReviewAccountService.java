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
        if (linkedUserId != null) {
            return users.findByIdForUpdate(linkedUserId).map(User::getId).orElse(0L);
        }
        User user = users.saveAndFlush(User.onboard(
                NICKNAME, "Hashi Demo", LocalDate.of(1995, 1, 1), PHONE, EMAIL, null));
        if (!phones.existsByPhoneAndVerifiedTrue(PHONE)) {
            var phone = phones.findByPhone(PHONE).orElseGet(() -> new MemberPhoneVerification(PHONE));
            phone.verify();
            phones.save(phone);
        }
        collections.save(RestaurantCollection.create(user.getId(), "가보고 싶은 맛집", CollectionColor.ORANGE,
                "심사용 샘플", CollectionVisibility.PRIVATE));
        return user.getId();
    }
}
