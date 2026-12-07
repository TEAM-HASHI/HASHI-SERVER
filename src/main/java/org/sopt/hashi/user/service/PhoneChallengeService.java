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

    byte[] phoneDigest(String phone) {
        return policy.digest("reward-phone-v1", phone);
    }

    private String message(UUID id) {
        return "HASHI " + id;
    }
}
