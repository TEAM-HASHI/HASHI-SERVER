package org.sopt.hashi.auth.internal.security;

import org.sopt.hashi.auth.CurrentUserProvider;
import org.sopt.hashi.shared.error.BusinessException;
import org.sopt.hashi.shared.error.CommonErrorCode;
import org.springframework.stereotype.Component;

@Component
class CurrentUserProviderImpl implements CurrentUserProvider {

    @Override
    public Long currentUserId() {
        return CurrentMember.find().orElseThrow(() -> new BusinessException(CommonErrorCode.UNAUTHORIZED)).userId();
    }

    @Override
    public boolean isAuthenticatedUser() {
        return CurrentMember.find().isPresent();
    }
}
