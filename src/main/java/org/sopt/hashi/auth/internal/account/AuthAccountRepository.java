package org.sopt.hashi.auth.internal.account;

import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

interface AuthAccountRepository extends JpaRepository<AuthAccount, Long> {

    Optional<AuthAccount> findByProviderAndProviderUserId(AuthProvider provider, String providerUserId);

    @Modifying
    @Query(value = """
            INSERT INTO auth_account(provider, provider_user_id, pending_expires_at)
            VALUES ('APPLE', :subject, TIMESTAMPADD(SECOND, :ttlSeconds, UTC_TIMESTAMP(6))) AS fresh
            ON DUPLICATE KEY UPDATE pending_expires_at = IF(user_id IS NULL, fresh.pending_expires_at, NULL)
            """, nativeQuery = true)
    void reserveApple(String subject, long ttlSeconds);

    @Modifying
    @Query("""
            update AuthAccount a set a.userId = :userId, a.pendingExpiresAt = null
            where a.id = :accountId and a.provider = :provider and a.userId is null
            """)
    int completePending(long accountId, AuthProvider provider, long userId);

    @Modifying
    @Query(value = """
            DELETE FROM auth_account WHERE user_id IS NULL AND pending_expires_at < UTC_TIMESTAMP(6)
            ORDER BY pending_expires_at LIMIT 1000
            """, nativeQuery = true)
    void deleteExpiredSignups();

    void deleteByUserId(Long userId);
}
