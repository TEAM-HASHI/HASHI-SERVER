package org.sopt.hashi.auth.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.sopt.hashi.auth.UserLoggedOutEvent;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.transaction.PlatformTransactionManager;

class LogoutEventPublisherTest {

    private static final String INSTALLATION_ID = "11111111-1111-4111-8111-111111111111";

    private final ApplicationEventPublisher eventPublisher = mock(ApplicationEventPublisher.class);
    private final PlatformTransactionManager transactionManager = mock(PlatformTransactionManager.class);
    private final LogoutEventPublisher publisher = new LogoutEventPublisher(eventPublisher, transactionManager);

    @Test
    void 설치_ID가_있으면_트랜잭션_안에서_로그아웃_이벤트를_발행하고_커밋한다() {
        publisher.publish(7L, INSTALLATION_ID);

        InOrder order = inOrder(transactionManager, eventPublisher);
        order.verify(transactionManager).getTransaction(any());
        order.verify(eventPublisher).publishEvent(new UserLoggedOutEvent(7L, INSTALLATION_ID));
        order.verify(transactionManager).commit(any());
    }

    @Test
    void 기기를_밝히지_않았거나_UUID_v4가_아닌_값이면_DB에_닿지_않고_발행하지_않는다() {
        for (String invalid : new String[] {null, "", " ", "not-a-uuid",
                "00000000-0000-0000-0000-000000000000", INSTALLATION_ID + "x"}) {
            publisher.publish(7L, invalid);
        }

        verifyNoInteractions(transactionManager, eventPublisher);
    }

    @Test
    void 발행이_실패해도_로그아웃을_실패시키지_않는다() {
        willThrow(new DataAccessResourceFailureException("db down"))
                .given(transactionManager).getTransaction(any());

        assertThatCode(() -> publisher.publish(7L, INSTALLATION_ID)).doesNotThrowAnyException();
        verify(eventPublisher, never()).publishEvent(any(Object.class));
    }

    @Test
    void 이벤트를_문자열로_찍어도_설치_ID는_드러나지_않는다() {
        assertThat(new UserLoggedOutEvent(7L, INSTALLATION_ID).toString())
                .contains("userId=7")
                .doesNotContain(INSTALLATION_ID);
    }
}
