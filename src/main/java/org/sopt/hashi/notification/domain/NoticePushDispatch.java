package org.sopt.hashi.notification.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.LocalDateTime;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/**
 * 공지 푸시 발송 기록 — 운영자의 발송 요청 한 건을 누가 맡았는지 남긴다. 요청 ID가 유일해 같은 요청이 다시
 * 전달돼도 한쪽만 보낸다. 행은 {@link NoticePushDispatchRepository#claim}으로만 만든다.
 */
@Getter
@Entity
@Table(name = "notification_notice_push")
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class NoticePushDispatch {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @JdbcTypeCode(SqlTypes.CHAR)
    @Column(name = "request_id", length = 36, nullable = false, unique = true, updatable = false)
    private String requestId;

    @Column(name = "notice_id", nullable = false, updatable = false)
    private Long noticeId;

    @Column(name = "advertising", nullable = false, updatable = false)
    private boolean advertising;

    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;
}
