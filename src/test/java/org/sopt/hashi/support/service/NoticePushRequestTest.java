package org.sopt.hashi.support.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.sopt.hashi.auth.CurrentUserProvider;
import org.sopt.hashi.media.MediaPort;
import org.sopt.hashi.shared.error.BusinessException;
import org.sopt.hashi.support.NoticePushCommand;
import org.sopt.hashi.support.NoticePushRequestedEvent;
import org.sopt.hashi.support.code.SupportErrorCode;
import org.sopt.hashi.support.domain.Notice;
import org.sopt.hashi.support.domain.NoticeRepository;
import org.springframework.context.ApplicationEventPublisher;

/** 운영자의 공지 푸시 발송 요청이 게시된 공지에만, 공지 제목과 입력한 본문으로 나가는지 확인한다(#375). */
class NoticePushRequestTest {

    private static final Instant NOW = Instant.parse("2026-12-14T03:00:00Z");
    private static final long NOTICE_ID = 5L;

    private final NoticeRepository repository = mock(NoticeRepository.class);
    private final ApplicationEventPublisher eventPublisher = mock(ApplicationEventPublisher.class);
    private final NoticeService service = new NoticeService(repository, mock(NoticeContentCodec.class),
            mock(MediaPort.class), mock(CurrentUserProvider.class), Clock.fixed(NOW, ZoneOffset.UTC), eventPublisher);

    @Test
    void 게시된_공지는_공지_제목과_입력한_본문으로_푸시_발송을_요청한다() {
        givenNotice(LocalDateTime.now());

        service.requestPush(NOTICE_ID, new NoticePushCommand("  지금 확인해 보세요  ", true));

        NoticePushRequestedEvent event = published();
        assertThat(event.noticeId()).isEqualTo(NOTICE_ID);
        assertThat(event.title()).isEqualTo("연말 이벤트");
        assertThat(event.body()).isEqualTo("지금 확인해 보세요");
        assertThat(event.advertising()).isTrue();
        assertThat(event.requestedAt()).isEqualTo(NOW);
        assertThat(event.requestId()).isNotNull();
    }

    @Test
    void 발송을_요청할_때마다_서로_다른_요청으로_보낸다() {
        givenNotice(LocalDateTime.now());
        NoticePushCommand command = new NoticePushCommand("지금 확인해 보세요", false);

        service.requestPush(NOTICE_ID, command);
        service.requestPush(NOTICE_ID, command);

        ArgumentCaptor<NoticePushRequestedEvent> events = ArgumentCaptor.forClass(NoticePushRequestedEvent.class);
        verify(eventPublisher, org.mockito.Mockito.times(2)).publishEvent(events.capture());
        assertThat(events.getAllValues()).extracting(NoticePushRequestedEvent::requestId).doesNotHaveDuplicates();
    }

    @Test
    void 게시_전인_공지는_푸시를_보낼_수_없다() {
        givenNotice(null);

        assertThatThrownBy(() -> service.requestPush(NOTICE_ID, new NoticePushCommand("지금 확인해 보세요", false)))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getErrorCode())
                .isEqualTo(SupportErrorCode.NOTICE_NOT_PUBLISHED);
        verify(eventPublisher, never()).publishEvent(any(NoticePushRequestedEvent.class));
    }

    @Test
    void 없거나_삭제된_공지는_푸시를_보낼_수_없다() {
        given(repository.findForUpdate(NOTICE_ID)).willReturn(Optional.empty());

        assertThatThrownBy(() -> service.requestPush(NOTICE_ID, new NoticePushCommand("지금 확인해 보세요", false)))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getErrorCode())
                .isEqualTo(SupportErrorCode.NOTICE_NOT_FOUND);
        verify(eventPublisher, never()).publishEvent(any(NoticePushRequestedEvent.class));
    }

    @Test
    void 본문이_비었거나_한도를_넘으면_발송을_요청하지_않는다() {
        givenNotice(LocalDateTime.now());

        for (String body : new String[] {null, "   ", "가".repeat(NoticeService.PUSH_BODY_MAX_LENGTH + 1)}) {
            assertThatThrownBy(() -> service.requestPush(NOTICE_ID, new NoticePushCommand(body, false)))
                    .isInstanceOf(BusinessException.class)
                    .extracting(e -> ((BusinessException) e).getErrorCode())
                    .isEqualTo(SupportErrorCode.INVALID_NOTICE);
        }
        verify(eventPublisher, never()).publishEvent(any(NoticePushRequestedEvent.class));
    }

    @Test
    void 같은_공지를_방금_요청했으면_다시_요청할_수_없고_발송을_요청하지_않는다() {
        givenNotice(LocalDateTime.now());
        given(repository.markPushRequested(eq(NOTICE_ID), any(), any())).willReturn(0);

        assertThatThrownBy(() -> service.requestPush(NOTICE_ID, new NoticePushCommand("지금 확인해 보세요", false)))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getErrorCode())
                .isEqualTo(SupportErrorCode.NOTICE_PUSH_RECENTLY_REQUESTED);
        verify(eventPublisher, never()).publishEvent(any(NoticePushRequestedEvent.class));
    }

    @Test
    void 재발송_간격은_요청_시각에서_1분_전까지의_요청을_기준으로_확인한다() {
        givenNotice(LocalDateTime.now());

        service.requestPush(NOTICE_ID, new NoticePushCommand("지금 확인해 보세요", false));

        LocalDateTime now = LocalDateTime.ofInstant(NOW, ZoneOffset.UTC);
        verify(repository).markPushRequested(NOTICE_ID, now, now.minusMinutes(1));
    }

    @Test
    void 게시_전이거나_본문이_잘못된_요청은_재발송_간격에_기록하지_않는다() {
        givenNotice(null);
        assertThatThrownBy(() -> service.requestPush(NOTICE_ID, new NoticePushCommand("지금 확인해 보세요", false)))
                .isInstanceOf(BusinessException.class);
        givenNotice(LocalDateTime.now());
        assertThatThrownBy(() -> service.requestPush(NOTICE_ID, new NoticePushCommand("   ", false)))
                .isInstanceOf(BusinessException.class);

        verify(repository, never()).markPushRequested(any(), any(), any());
    }

    private NoticePushRequestedEvent published() {
        ArgumentCaptor<NoticePushRequestedEvent> event = ArgumentCaptor.forClass(NoticePushRequestedEvent.class);
        verify(eventPublisher).publishEvent(event.capture());
        return event.getValue();
    }

    private void givenNotice(LocalDateTime publishedAt) {
        Notice notice = mock(Notice.class);
        given(notice.getId()).willReturn(NOTICE_ID);
        given(notice.getTitle()).willReturn("연말 이벤트");
        given(notice.getPublishedAt()).willReturn(publishedAt);
        given(repository.findForUpdate(NOTICE_ID)).willReturn(Optional.of(notice));
        given(repository.markPushRequested(eq(NOTICE_ID), any(), any())).willReturn(1);
    }
}
