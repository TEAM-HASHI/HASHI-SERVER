package org.sopt.hashi.auth.internal.app;

import org.sopt.hashi.auth.StoreReviewAccount;
import org.sopt.hashi.auth.code.AuthErrorCode;
import org.sopt.hashi.auth.internal.account.AuthAccountService;
import org.sopt.hashi.auth.internal.account.AuthProvider;
import org.sopt.hashi.shared.error.BusinessException;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 환경당 하나의 심사 신원을 유지한다. 로그인 ID·비밀번호 교체는 회원 연결에 영향을 주지 않는다. */
@Service
@ConditionalOnProperty(name = "hashi.auth.review.enabled", havingValue = "true")
class StoreReviewProvisioner {
    private static final long MAX_SAFE_INTEGER = 9_007_199_254_740_991L;
    private static final String SUBJECT = "primary";
    private final AuthAccountService identities;
    private final StoreReviewAccount members;

    StoreReviewProvisioner(AuthAccountService identities, StoreReviewAccount members) {
        this.identities = identities;
        this.members = members;
    }

    @Transactional
    public long prepare(boolean allowCreation) {
        Long linked = identities.findUserId(AuthProvider.STORE_REVIEW, SUBJECT).orElse(null);
        if (linked == null && !allowCreation) {
            throw new BusinessException(AuthErrorCode.APP_AUTH_UNAVAILABLE);
        }
        long id = members.prepare(linked);
        if (id <= 0 || id > MAX_SAFE_INTEGER || (linked != null && linked != id)) {
            throw new BusinessException(AuthErrorCode.APP_AUTH_UNAVAILABLE);
        }
        if (linked == null) {
            identities.link(AuthProvider.STORE_REVIEW, SUBJECT, id);
        }
        return id;
    }
}
