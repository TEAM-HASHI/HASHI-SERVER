package org.sopt.hashi.user.service;

import java.util.UUID;
import java.util.regex.Pattern;
import org.sopt.hashi.shared.error.BusinessException;
import org.sopt.hashi.user.code.UserErrorCode;
import org.sopt.hashi.user.domain.UserRepository;
import org.sopt.hashi.user.dto.SignupPhoneChallengeResponse;
import org.springframework.stereotype.Component;

/**
 * 프로필에 저장하기 전인 새 번호의 인증. 인증은 회원과 새 번호에 묶이고 회원당 하나만 유지한다.
 * 다른 번호로 다시 발급하면 이전 인증은 확인을 마쳤더라도 사라진다. 프로필 번호는 저장 요청이 인증을 소비할 때만 바뀐다.
 */
@Component
class PhoneChangeProof {
    private static final Pattern MOBILE = Pattern.compile("010[0-9]{8}");

    private final SignupPhonePolicy policy;
    private final PhoneChallengeService challenges;
    private final UserRepository users;

    PhoneChangeProof(SignupPhonePolicy policy, PhoneChallengeService challenges, UserRepository users) {
        this.policy = policy;
        this.challenges = challenges;
        this.users = users;
    }

    /** 이미 다른 회원이 쓰는 번호는 문자를 보내기 전에 거절한다. 발급 뒤의 선점은 저장 단계에서 다시 막는다. */
    SignupPhoneChallengeResponse issue(long userId, String newPhone) {
        if (users.existsByPhoneAndIdNot(newPhone, userId)) {
            throw new BusinessException(UserErrorCode.DUPLICATE_MEMBER_PHONE);
        }
        return challenges.issue(issueLimit(userId), context(userId), newPhone);
    }

    boolean confirm(long userId, String newPhone, UUID challengeId) {
        return challenges.confirm(context(userId), newPhone, challengeId);
    }

    /**
     * 프로필 저장 트랜잭션 안에서 확인을 마친 인증을 한 번 사용한다. 저장이 롤백되면 인증도 복원된다.
     *
     * @return 인증을 사용했으면 true. 회원 번호 인증이 꺼져 있어 기존처럼 인증 없이 변경하면 false
     */
    boolean consume(long userId, String newPhone) {
        if (!policy.memberEnabled) {
            return false;
        }
        if (!MOBILE.matcher(newPhone).matches()) {
            throw new BusinessException(UserErrorCode.UNSUPPORTED_MEMBER_PHONE);
        }
        challenges.consume(context(userId), newPhone);
        return true;
    }

    /**
     * 회원이 저장된 번호를 다시 인증하기 시작하면 번호를 바꾸지 않기로 한 것이므로, 앞서 받은 새 번호 인증은 확인을 마쳤더라도 버린다.
     */
    void discard(long userId) {
        challenges.discard(context(userId));
    }

    /** 저장된 번호 인증과 새 번호 인증이 회원별 발급 한도를 함께 쓴다. */
    byte[] issueLimit(long userId) {
        return policy.digest("member-phone-limit", Long.toString(userId));
    }

    private byte[] context(long userId) {
        return policy.digest("member-phone-change", Long.toString(userId));
    }
}
