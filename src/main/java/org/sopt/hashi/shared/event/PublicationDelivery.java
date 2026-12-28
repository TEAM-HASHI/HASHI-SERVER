package org.sopt.hashi.shared.event;

import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.modulith.events.core.EventPublicationRepository;
import org.springframework.modulith.events.core.PublicationTargetIdentifier;

/** 리스너별로 발행 건을 선점한다. 외부 요청 동안 트랜잭션이나 DB 연결을 유지하지 않는다. */
public class PublicationDelivery {

    private final EventPublicationRepository publications;
    private final JdbcTemplate jdbc;

    public PublicationDelivery(EventPublicationRepository publications, JdbcTemplate jdbc) {
        this.publications = publications;
        this.jdbc = jdbc;
    }

    public void deliver(Object event, String listener, Runnable send) {
        var pending = publications.findIncompletePublicationsByEventAndTargetIdentifier(
                event, PublicationTargetIdentifier.of(listener));
        if (pending.isEmpty()) {
            return;
        }
        String id = pending.get().getIdentifier().toString();
        String token = UUID.randomUUID().toString();
        int claimed = jdbc.update("""
                UPDATE event_publication
                SET delivery_token = UUID_TO_BIN(?),
                    delivery_until = UTC_TIMESTAMP(6) + INTERVAL 2 MINUTE
                WHERE id = UUID_TO_BIN(?) AND completion_date IS NULL
                  AND (delivery_until IS NULL OR delivery_until <= UTC_TIMESTAMP(6))
                """, token, id);
        if (claimed == 0) {
            // 정상 반환하면 Modulith가 다른 서버가 발송 중인 이벤트까지 완료 처리한다.
            throw new AlreadyClaimed();
        }
        try {
            send.run();
        } catch (RuntimeException failure) {
            jdbc.update("""
                    UPDATE event_publication
                    SET delivery_token = NULL, delivery_until = NULL
                    WHERE id = UUID_TO_BIN(?) AND delivery_token = UUID_TO_BIN(?)
                    """, id, token);
            throw failure;
        }
        // 성공 시 Modulith가 발행 행을 삭제할 때까지 선점을 유지한다.
    }

    public static final class AlreadyClaimed extends RuntimeException {}
}
