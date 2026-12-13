package org.sopt.hashi.user.service;

import java.util.UUID;
import org.sopt.hashi.user.domain.SignupPhoneStore;
import org.sopt.hashi.user.dto.SignupPhoneChallengeResponse;
import org.sopt.hashi.user.internal.phone.OctomoClient;
import org.springframework.stereotype.Service;

@Service
class PhoneChallengeService {
    private final SignupPhonePolicy policy;
    private final SignupPhoneStore store;
    private final OctomoClient octomo;

    PhoneChallengeService(SignupPhonePolicy policy, SignupPhoneStore store, OctomoClient octomo) {
        this.policy = policy;
        this.store = store;
        this.octomo = octomo;
    }

    SignupPhoneChallengeResponse issue(byte[] actorBucket, byte[] context, String phone) {
        UUID id = UUID.randomUUID();
        store.issue(actorBucket, context, phoneDigest(phone), id.toString());
        return new SignupPhoneChallengeResponse(id, "1666-3538", message(id), 300);
    }

    boolean confirm(byte[] context, String phone, UUID id) {
        byte[] digest = phoneDigest(phone);
        if (!store.beginCheck(context, digest, id.toString())) {
            return true;
        }
        if (!octomo.exists(phone, message(id))) {
            return false;
        }
        store.markVerified(context, digest, id.toString());
        return true;
    }

    /** 호출한 트랜잭션 안에서 확인을 마친 인증을 지운다. 없거나 만료됐으면 USER-020이고, 롤백하면 인증이 복원된다. */
    void consume(byte[] context, String phone) {
        store.consume(context, phoneDigest(phone));
    }

    void discard(byte[] context) {
        store.discard(context);
    }

    byte[] phoneDigest(String phone) {
        return policy.digest("reward-phone-v1", phone);
    }

    private String message(UUID id) {
        return "HASHI " + id;
    }
}
