package org.sopt.hashi.user.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Entity
@Table(name = "member_phone_verification")
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class MemberPhoneVerification {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Getter
    private Long id;

    // 회원 연락처 변경 시 DB가 이 참조를 끊는다.
    @Column(length = 20, updatable = false)
    private String phone;

    @Column(nullable = false)
    private boolean verified;

    public MemberPhoneVerification(String phone) {
        this.phone = phone;
    }

    public void verify() {
        verified = true;
    }
}
