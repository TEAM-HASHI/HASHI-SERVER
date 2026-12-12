package org.sopt.hashi.support.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

import java.time.LocalDateTime;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.sopt.hashi.auth.ActorType;
import org.sopt.hashi.auth.CurrentActor;
import org.sopt.hashi.auth.CurrentActorProvider;
import org.sopt.hashi.media.code.MediaErrorCode;
import org.sopt.hashi.media.domain.ImageAsset;
import org.sopt.hashi.media.domain.ImageAssetRepository;
import org.sopt.hashi.media.domain.ImageBindingStatus;
import org.sopt.hashi.media.domain.MediaOwnerType;
import org.sopt.hashi.media.domain.MediaPurpose;
import org.sopt.hashi.shared.error.BusinessException;
import org.sopt.hashi.support.EventBannerCommand;
import org.sopt.hashi.support.EventBannerInfo;
import org.sopt.hashi.support.SupportPort;
import org.sopt.testsupport.SharedMySql;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/**
 * 배너 저장과 media의 이미지 사용 상태가 한 트랜잭션으로 함께 바뀌는지 실제 media 모듈과 MySQL로 검증한다.
 * 관리자 진입점과 같은 경로인 SupportPort를 호출한다.
 */
@SpringBootTest(properties = {
        "spring.jpa.hibernate.ddl-auto=validate",
        "jwt.secret=test-secret-key-must-be-at-least-32-bytes-long",
        "kakao.client-id=test-client-id",
        "kakao.redirect-uri=https://app.hashi.test/callback",
        "hashi.storage.cloudfront-domain=https://cdn.hashi.test"
})
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@SharedMySql
class EventBannerMediaIntegrationTest {
    private static final long ADMIN_ID = 7L;
    private static final String SPEC_DIGEST = "1b5759a9285732133699114e21101b3b9b43b5cd8e208bf1246d059f4293634f";
    private static final String SOURCE_CHECKSUM = "47DEQpj8HBSa+/TImW+5JCeuQeRkm5NMpJWZG3hSuFU=";

    @Autowired SupportPort port;
    @Autowired ImageAssetRepository assets;
    @Autowired JdbcTemplate jdbc;
    @MockitoBean CurrentActorProvider actors;

    @BeforeEach
    void 관리자로_요청한다() {
        jdbc.update("DELETE FROM support_event_banner");
        when(actors.currentActor()).thenReturn(new CurrentActor(ActorType.ADMIN, ADMIN_ID));
    }

    @Test
    void 등록은_이미지를_사용_확정하고_교체는_이전_이미지를_사용_해제한다() {
        UUID first = readyAsset(MediaPurpose.NOTICE, ADMIN_ID);
        UUID second = readyAsset(MediaPurpose.NOTICE, ADMIN_ID);

        EventBannerInfo created = port.createEventBanner(new EventBannerCommand(first, "https://hashi.example/event"));

        assertThat(binding(first)).isEqualTo(ImageBindingStatus.BOUND);

        EventBannerInfo replaced = port.updateEventBanner(created.bannerId(), new EventBannerCommand(second, null));

        assertThat(replaced.imageAssetId()).isEqualTo(second);
        assertThat(replaced.linkUrl()).isNull();
        assertThat(binding(first)).isEqualTo(ImageBindingStatus.RETIRED);
        assertThat(binding(second)).isEqualTo(ImageBindingStatus.BOUND);
    }

    @Test
    void 이미_사용_중이거나_다른_관리자가_올렸거나_용도가_다른_이미지로는_등록할_수_없다() {
        UUID used = readyAsset(MediaPurpose.NOTICE, ADMIN_ID);
        UUID others = readyAsset(MediaPurpose.NOTICE, ADMIN_ID + 1);
        UUID wrongPurpose = readyAsset(MediaPurpose.MAGAZINE_BANNER, ADMIN_ID);
        port.createEventBanner(new EventBannerCommand(used, null));

        assertRejected(() -> port.createEventBanner(new EventBannerCommand(used, null)), MediaErrorCode.ALREADY_BOUND);
        assertRejected(() -> port.createEventBanner(new EventBannerCommand(others, null)), MediaErrorCode.ASSET_NOT_FOUND);
        assertRejected(() -> port.createEventBanner(new EventBannerCommand(wrongPurpose, null)),
                MediaErrorCode.INVALID_STATE);

        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM support_event_banner", Integer.class)).isOne();
        assertThat(binding(others)).isEqualTo(ImageBindingStatus.UNBOUND);
        assertThat(binding(wrongPurpose)).isEqualTo(ImageBindingStatus.UNBOUND);
    }

    @Test
    void 이미지_사용_확정_뒤_배너_저장이_실패하면_이미지_상태도_함께_되돌린다() {
        UUID current = readyAsset(MediaPurpose.NOTICE, ADMIN_ID);
        Long bannerId = port.createEventBanner(new EventBannerCommand(current, "https://hashi.example/keep")).bannerId();
        port.activateEventBanner(bannerId);
        // media는 아직 미사용으로 알지만 배너 테이블에는 이미 같은 이미지가 있는 상태를 만들어,
        // media의 확정이 끝난 뒤 배너 저장이 유일 제약으로 실패하게 한다.
        UUID conflicting = readyAsset(MediaPurpose.NOTICE, ADMIN_ID);
        jdbc.update("INSERT INTO support_event_banner (image_asset_id) VALUES (?)", conflicting.toString());

        assertThatThrownBy(() -> port.createEventBanner(new EventBannerCommand(conflicting, null)))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThat(binding(conflicting)).isEqualTo(ImageBindingStatus.UNBOUND);

        assertThatThrownBy(() -> port.updateEventBanner(bannerId, new EventBannerCommand(conflicting, null)))
                .isInstanceOf(DataIntegrityViolationException.class);

        EventBannerInfo kept = port.findEventBannerByAdmin(bannerId);
        assertThat(kept.imageAssetId()).isEqualTo(current);
        assertThat(kept.linkUrl()).isEqualTo("https://hashi.example/keep");
        assertThat(kept.displayOrder()).isEqualTo(1);
        assertThat(binding(current)).isEqualTo(ImageBindingStatus.BOUND);
        assertThat(binding(conflicting)).isEqualTo(ImageBindingStatus.UNBOUND);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM support_event_banner", Integer.class)).isEqualTo(2);
    }

    private void assertRejected(org.assertj.core.api.ThrowableAssert.ThrowingCallable request, MediaErrorCode expected) {
        assertThatThrownBy(request).isInstanceOfSatisfying(BusinessException.class, exception ->
                assertThat(exception.getErrorCode()).isEqualTo(expected));
    }

    private ImageBindingStatus binding(UUID assetId) {
        return assets.findAllByPublicIdIn(java.util.List.of(assetId)).getFirst().getBindingStatus();
    }

    /** 업로드와 변환을 마친 READY·UNBOUND asset. */
    private UUID readyAsset(MediaPurpose purpose, long adminId) {
        UUID assetId = UUID.randomUUID();
        ImageAsset asset = ImageAsset.createDirectUpload(assetId, purpose, MediaOwnerType.ADMIN, adminId,
                "media/originals/%s/original".formatted(assetId), "image/png", 1024L,
                LocalDateTime.now().plusMinutes(5));
        UUID jobId = UUID.randomUUID();
        asset.beginInitialProcessing("version-1", "\"etag-1\"", 1, SPEC_DIGEST, jobId, LocalDateTime.now());
        asset.completeCurrentProcessing(jobId, 1, SPEC_DIGEST, "image/png", 1024L, 1059, 189, SOURCE_CHECKSUM);
        return assets.saveAndFlush(asset).getPublicId();
    }
}
