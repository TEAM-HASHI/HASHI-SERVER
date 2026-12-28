package org.sopt.hashi.user.service;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.sopt.hashi.auth.CurrentUserProvider;
import org.sopt.hashi.media.ImageReference;
import org.sopt.hashi.media.MediaAssetPurpose;
import org.sopt.hashi.media.MediaAssetUse;
import org.sopt.hashi.media.MediaImage;
import org.sopt.hashi.media.MediaImageRequest;
import org.sopt.hashi.media.MediaImageRole;
import org.sopt.hashi.media.MediaImageSelection;
import org.sopt.hashi.media.MediaPort;
import org.sopt.hashi.shared.error.BusinessException;
import org.sopt.hashi.shared.storage.FileStorage;
import org.sopt.hashi.user.code.UserErrorCode;
import org.sopt.hashi.user.domain.User;
import org.sopt.hashi.user.domain.MemberPhoneVerification;
import org.sopt.hashi.user.domain.MemberPhoneVerificationRepository;
import org.sopt.hashi.user.domain.UserRepository;
import org.sopt.hashi.user.dto.CheckProfileAvailabilityRequest;
import org.sopt.hashi.user.dto.MyInfoResponse;
import org.sopt.hashi.user.dto.ProfileAvailabilityResponse;
import org.sopt.hashi.user.dto.ProfileAvailabilityResponse.FieldAvailability;
import org.sopt.hashi.user.dto.ProfileSummaryResponse;
import org.sopt.hashi.user.dto.UpdateMyInfoRequest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/**
 * 내 프로필 조회·수정. 대상은 항상 {@link CurrentUserProvider}의 현재 사용자다(auth.md §2 — 파라미터 userId 신뢰 금지).
 * asset이 있으면 media 조회 결과를 사용하고, asset이 없는 기존 사진만 {@link FileStorage}로 만든 기존 URL을 응답에 사용한다.
 * 변환 중이거나 실패한 asset은 기존 사진 URL로 우회하지 않는다.
 */
@Service
public class UserProfileService {

    private final UserRepository userRepository;
    private final FileStorage fileStorage;
    private final CurrentUserProvider currentUserProvider;
    private final MediaPort mediaPort;
    private final ProfileAvailabilityChecker availabilityChecker;
    private final SignupPhonePolicy phonePolicy;
    private final MemberPhoneVerificationRepository verifications;
    private final PhoneChangeProof phoneChangeProof;

    public UserProfileService(UserRepository userRepository,
                              FileStorage fileStorage,
                              CurrentUserProvider currentUserProvider,
                              MediaPort mediaPort,
                              ProfileAvailabilityChecker availabilityChecker, SignupPhonePolicy phonePolicy,
                              MemberPhoneVerificationRepository verifications, PhoneChangeProof phoneChangeProof) {
        this.phoneChangeProof = phoneChangeProof;
        this.userRepository = userRepository;
        this.fileStorage = fileStorage;
        this.currentUserProvider = currentUserProvider;
        this.mediaPort = mediaPort;
        this.availabilityChecker = availabilityChecker;
        this.phonePolicy = phonePolicy;
        this.verifications = verifications;
    }

    /** 내 정보 조회(수정 페이지용) — 온보딩에서 받은 프로필 전체. */
    @Transactional(readOnly = true)
    public MyInfoResponse getMyInfo() {
        User user = currentUser();
        return myInfo(user);
    }

    /** 프로필 요약(헤더·마이페이지용) — 닉네임 + 프로필 사진. */
    @Transactional(readOnly = true)
    public ProfileSummaryResponse getMyProfileSummary() {
        User user = currentUser();
        ProjectedImage profileImage = projectProfileImage(user);
        return ProfileSummaryResponse.of(user, profileImage.url(), profileImage.image());
    }

    /**
     * 닉네임·연락처·이메일 사용 가능 여부 — 전달된 필드만 검사한다. 회원(수정 화면)이면 본인 값을 제외하고,
     * 온보딩 임시 토큰이면 제외할 회원이 없다. 사전 확인일 뿐이라 저장 시점에 다시 검사한다.
     */
    @Transactional(readOnly = true)
    public ProfileAvailabilityResponse checkAvailability(CheckProfileAvailabilityRequest request) {
        Long excludedUserId = currentUserProvider.isAuthenticatedUser()
                ? currentUserProvider.currentUserId()
                : null;
        UserErrorCode nicknameError = request.nickname() == null ? null
                : availabilityChecker.nicknameError(request.nickname(), excludedUserId);
        return new ProfileAvailabilityResponse(
                request.nickname() == null ? null : FieldAvailability.of(nicknameError == null, nicknameError),
                request.phone() == null ? null : FieldAvailability.of(
                        availabilityChecker.isPhoneAvailable(request.phone(), excludedUserId),
                        ProfileAvailabilityChecker.duplicatePhone(excludedUserId)),
                request.email() == null ? null : FieldAvailability.of(
                        availabilityChecker.isEmailAvailable(request.email(), excludedUserId),
                        UserErrorCode.DUPLICATE_EMAIL));
    }

    /**
     * 내 정보 부분 수정 — 회원 행을 잠근 뒤 전달된 필드만 본인 제외로 중복 재검사하고 반영한다. 사진 교체는 새 asset claim과
     * 기존 asset retire를 같은 트랜잭션에서 처리해 일부만 바뀐 상태를 남기지 않는다(MYP-002).
     * 저장된 번호와 다른 번호는 이 회원이 그 번호로 확인을 마친 인증이 있을 때만 저장한다. 인증 사용, 번호 변경과 새 번호의
     * 인증 상태 기록이 한 트랜잭션이라 저장이 실패하면 번호와 인증이 모두 이전 상태로 남는다.
     * 가입과 같은 READ_COMMITTED로 실행한다 — REPEATABLE_READ에서는 번호 변경의 외래키 처리가 인증 테이블에 남긴 갭 잠금과
     * 같은 번호로 가입하는 트랜잭션이 서로를 기다려, 중복 번호 오류 대신 교착으로 끝날 수 있다.
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public MyInfoResponse updateMyInfo(UpdateMyInfoRequest request) {
        User user = currentUserForUpdate();
        boolean phoneChanges = request.phone() != null && !request.phone().equals(user.getPhone());
        availabilityChecker.requireAvailable(request.nickname(), request.email(), request.phone(), user.getId());
        boolean proven = phoneChanges && phoneChangeProof.consume(user.getId(), request.phone());
        user.updateProfile(request.nickname(), request.nameEng(), request.birthDate(),
                request.phone(), request.email());
        if (request.profileImageAssetId() != null) {
            replaceProfileImage(user, request.profileImageAssetId());
        }
        flushOrRejectDuplicate();
        if (proven) {
            // 이전 번호의 인증 행은 users.phone이 바뀔 때 외래키가 끊는다. 새 번호는 방금 인증했으므로 인증 완료로 기록한다.
            var binding = new MemberPhoneVerification(user.getPhone());
            binding.verify();
            verifications.save(binding);
        }
        return myInfo(user);
    }

    private MyInfoResponse myInfo(User user) {
        ProjectedImage profileImage = projectProfileImage(user);
        return MyInfoResponse.of(user, profileImage.url(), profileImage.image(),
                verifications.existsByPhoneAndVerifiedTrue(user.getPhone()), phonePolicy.memberEnabled);
    }

    /** 프로필 사진 삭제 — 기본 프로필로 돌린다. 사진이 없으면 할 일이 없으므로 그대로 성공한다(멱등). */
    @Transactional
    public void deleteProfileImage() {
        User user = currentUserForUpdate();
        retireProfileAsset(user.getProfileImageAssetId());
        user.removeProfileImage();
    }

    /** 토큰은 유효하나 활성 회원이 없으면 NOT_FOUND — 탈퇴 회원의 잔여 토큰은 필터의 블랙리스트 대조가 먼저 거부하므로 이 경로는 방어선이다. */
    private User currentUser() {
        return userRepository.findByIdAndDeletedFalse(currentUserProvider.currentUserId())
                .orElseThrow(() -> new BusinessException(UserErrorCode.NOT_FOUND));
    }

    /**
     * 수정·삭제는 users 행을 잠근 뒤 현재 사진을 읽는다 — 같은 회원의 요청이 겹쳐도 순서대로 처리돼, 먼저 연결한 asset이
     * 어디에도 참조되지 않은 채 BOUND로 남지 않는다. 탈퇴(회원 행 잠금 뒤 처리)와의 순서도 같은 잠금이 강제한다.
     */
    private User currentUserForUpdate() {
        return userRepository.findByIdForUpdate(currentUserProvider.currentUserId())
                .orElseThrow(() -> new BusinessException(UserErrorCode.NOT_FOUND));
    }

    private ProjectedImage projectProfileImage(User user) {
        ImageReference reference = toProfileImageReference(user);
        MediaImage image = null;
        if (reference != null && reference.assetId() != null) {
            MediaImageRequest request = new MediaImageRequest(
                    reference.assetId(), MediaImageRole.PROFILE_AVATAR);
            Map<MediaImageRequest, MediaImage> projection = mediaPort.findImages(List.of(request));
            image = projection.get(request);
        }
        MediaImageSelection selection = MediaImageSelection.from(reference, image);
        return new ProjectedImage(selection.url(), selection.image());
    }

    private ImageReference toProfileImageReference(User user) {
        if (user.getProfileImageKey() == null && user.getProfileImageAssetId() == null) {
            return null;
        }
        String legacyUrl = user.getProfileImageKey() == null
                ? null
                : fileStorage.resolveFileUrl(user.getProfileImageKey());
        return new ImageReference(user.getProfileImageAssetId(), legacyUrl);
    }

    /** 같은 asset을 다시 보내면 교체할 것이 없다 — claim이 ALREADY_BOUND로 거절하지 않게 건너뛴다. */
    private void replaceProfileImage(User user, UUID newAssetId) {
        UUID currentAssetId = user.getProfileImageAssetId();
        if (newAssetId.equals(currentAssetId)) {
            return;
        }
        mediaPort.reconcileBindings(
                List.of(new MediaAssetUse(newAssetId, MediaAssetPurpose.PROFILE)),
                currentAssetId == null
                        ? List.of()
                        : List.of(new MediaAssetUse(currentAssetId, MediaAssetPurpose.PROFILE)));
        user.replaceProfileImage(newAssetId);
    }

    /** 신규 파이프라인 asset만 media에 연결 해제를 알린다 — 기존 key 사진은 User의 참조만 끊는다. */
    private void retireProfileAsset(UUID assetId) {
        if (assetId != null) {
            mediaPort.reconcileBindings(List.of(), List.of(new MediaAssetUse(assetId, MediaAssetPurpose.PROFILE)));
        }
    }

    /**
     * UPDATE는 커밋 시점에 나가므로 여기서 flush해 사전 검사와 저장 사이의 경합을 잡는다 —
     * 유니크 제약(nickname·email·phone) 위반은 제약 이름으로 필드 오류를 고르고, 특정할 수 없으면 일반 충돌로 변환한다(온보딩과 동일).
     */
    private void flushOrRejectDuplicate() {
        try {
            userRepository.flush();
        } catch (DataIntegrityViolationException e) {
            throw new BusinessException(UserUniqueConflict.codeOf(e, UserErrorCode.DUPLICATE_MEMBER_PHONE), e);
        }
    }

    private record ProjectedImage(String url, MediaImage image) {
    }
}
