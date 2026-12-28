package org.sopt.hashi.user.domain;

import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface MemberPhoneVerificationRepository extends JpaRepository<MemberPhoneVerification, Long> {
    Optional<MemberPhoneVerification> findByPhone(String phone);

    boolean existsByPhoneAndVerifiedTrue(String phone);

    @Query("select v.id from MemberPhoneVerification v where v.phone = :phone")
    Optional<Long> findBindingId(@Param("phone") String phone);
}
