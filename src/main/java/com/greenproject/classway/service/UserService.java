package com.greenproject.classway.service;

import com.greenproject.classway.dto.MyProfileResponse;
import com.greenproject.classway.dto.MyProfileUpdateRequest;
import com.greenproject.classway.entity.User;
import com.greenproject.classway.exceptions.ResourceConflictException;
import com.greenproject.classway.exceptions.ResourceNotFoundException;
import com.greenproject.classway.repository.UserRepository;
import com.greenproject.classway.service.file.FileStorageService;
import com.greenproject.classway.service.file.FileValidator;
import org.springframework.core.io.Resource;
import org.springframework.web.multipart.MultipartFile;
import java.util.List;
import com.greenproject.classway.repository.AdminMemberRepository;
import com.greenproject.classway.repository.ReservationRepository;
import com.greenproject.classway.repository.RefreshTokenRepository;
import com.greenproject.classway.global.UserState;
import com.greenproject.classway.global.UserRole;
import com.greenproject.classway.global.ClassStatus;
import com.greenproject.classway.global.OrderStatus;
import com.greenproject.classway.dto.WithdrawalEligibilityResponse;
import org.springframework.security.core.context.SecurityContextHolder;
import lombok.AllArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import com.greenproject.classway.dto.AlarmSettingResponse;
import com.greenproject.classway.dto.AlarmSettingUpdateRequest;
import com.greenproject.classway.exceptions.InvalidStateException;
import java.time.LocalDateTime;
import java.time.ZoneId;

/**
 * 마이페이지 기능의 실제 처리(비즈니스 로직)를 담당하는 클래스
 * - 회원 정보 조회, 수정 (MY-001)
 * - 앞으로 탈퇴, 수강 내역, 알림 설정, 쿠폰·포인트 기능이 이 클래스에 추가됨
 */
@Service                // Spring이 이 클래스를 직접 만들어서 관리 (Controller에 자동으로 넣어줄 수 있게 됨)
@AllArgsConstructor     // 아래 final 필드를 모두 받는 생성자 자동 생성 → Spring이 필요한 객체를 넣어줌 (의존성 주입)
public class UserService {

    private final UserRepository userRepository;    // users 테이블 조회·수정용
    private final FileStorageService fileStorageService;
    private final FileValidator fileValidator;
    private final AdminMemberRepository adminMemberRepository;
    private final ReservationRepository reservationRepository;
    private final RefreshTokenRepository refreshTokenRepository;

    /**
     * S3 전환 시 프로필 이미지 저장·조회 계약을 함께 확인한다.
     * 기존 users.profile_image의 로컬 경로는 이전하거나 계속 읽을 수 있어야 한다.
     * 저장 값은 클래스 상세에서 img src로도 사용하므로 S3 키와 공개 URL의 사용 방식을 맞춘다.
     * 조회 응답은 Resource 파일명으로 이미지 형식을 판별한다.
     * 현재 교체·삭제는 DB 참조만 바꾸며 저장된 파일은 지우지 않는다.
     * FileStorageService를 전역 교체한다면 AdminService의 로컬 파일 직접 조회도 수정해야 한다.
     */
    @Transactional(readOnly = true)
    public Resource getProfileImage() {
        String path = findLoginUser().getProfileImage();
        if (path == null || path.isBlank()) throw new ResourceNotFoundException("프로필 사진이 없습니다.");
        return fileStorageService.loadFile(path);
    }

    @Transactional
    public void updateProfileImage(MultipartFile image, long maxBytes) {
        fileValidator.validateImageFile(
                image,
                maxBytes,
                FileValidator.DEFAULT_MAX_FILENAME_LENGTH,
                "JPG 또는 PNG 이미지 파일을 용량 제한에 맞게 선택해 주세요."
        );
        User user = findLoginUser();
        List<String> paths = fileStorageService.storeFiles(List.of(image), "public/profile");
        user.setProfileImage(paths.get(0));
    }

    @Transactional
    public void deleteProfileImage() {
        findLoginUser().setProfileImage(null);
    }

    @Transactional(readOnly = true)
    public WithdrawalEligibilityResponse getWithdrawalEligibility() {
        User user = findLoginUser();
        boolean hasUpcomingOfflineReservations = hasUpcomingOfflineReservations(user.getId());
        String reason = withdrawalBlockReason(user, hasUpcomingOfflineReservations);
        return new WithdrawalEligibilityResponse(reason == null, reason, hasUpcomingOfflineReservations);
    }

    @Transactional
    public void withdraw() {
        User user = userRepository.findByEmailForUpdate(SecurityContextHolder.getContext().getAuthentication().getName())
                .orElseThrow(() -> new ResourceNotFoundException("존재하지 않는 계정입니다."));
        if (user.getStatus() != UserState.ACTIVE) {
            throw new InvalidStateException("탈퇴할 수 없는 계정입니다.");
        }
        String reason = withdrawalBlockReason(user);
        if (reason != null) throw new ResourceConflictException(reason);
        user.setStatus(UserState.WITHDRAWN);
        user.setWithdrawnAt(LocalDateTime.now(ZoneId.of("Asia/Seoul")));
        user.setPointBalance(0);
        refreshTokenRepository.deleteAll(refreshTokenRepository.findByUserId(user.getId()));
    }

    private boolean hasUpcomingOfflineReservations(Integer userId) {
        return reservationRepository.countUpcomingOfflineReservations(userId, LocalDateTime.now(ZoneId.of("Asia/Seoul"))) > 0;
    }

    private String withdrawalBlockReason(User user) {
        return withdrawalBlockReason(user, hasUpcomingOfflineReservations(user.getId()));
    }

    private String withdrawalBlockReason(User user, boolean hasUpcomingOfflineReservations) {
        Integer userId = user.getId();
        if (hasUpcomingOfflineReservations) {
            return "진행되지 않은 오프라인 예약이 있습니다. 예약을 취소한 후 탈퇴할 수 있습니다.";
        }
        if (user.getRole() == UserRole.TUTOR
                && adminMemberRepository.countTutorClassesByStatus(userId, ClassStatus.PUBLISHED) > 0) {
            return "공개 중인 클래스가 있는 강사의 계정은 삭제할 수 없습니다. 클래스 운영을 먼저 정리해 주세요.";
        }
        if (adminMemberRepository.countOrdersByStatus(userId, OrderStatus.PENDING) > 0) {
            return "결제 대기 중인 주문이 있어 계정을 삭제할 수 없습니다.";
        }
        return null;
    }


    // ==================================================
    // 회원 정보 조회 (MY-001)
    // ==================================================
    /**
     * 로그인한 사용자의 회원 정보를 조회한다.
     * @return 마이페이지 회원정보 화면에 표시할 7개 값
     */
    @Transactional(readOnly = true)     // DB를 읽기만 하는 작업이라는 표시 (수정 없음)
    public MyProfileResponse getMyProfile() {

        // 1. 로그인한 사용자 찾기 (없으면 공통 메서드 안에서 404 에러 발생)
        User user = findLoginUser();

        // 2. 화면에 필요한 값만 꺼내서 응답 DTO에 담기
        //    ※ 순서는 MyProfileResponse의 필드 선언 순서와 반드시 같아야 함
        //    ※ 비밀번호, 포인트, 계정 상태 등은 담지 않음 (화면에 불필요 + 보안)
        return new MyProfileResponse(
                user.getProfileImage(),         // 프로필 이미지 경로 (사진이 없으면 null)
                user.getEmail(),                // 이메일 (수정 불가)
                user.getName(),                 // 이름 (수정 불가)
                user.getNickname(),             // 닉네임
                user.getPhone(),                // 연락처
                user.getRole().name(),          // 역할 enum → 문자열 (예: "STUDENT")
                user.getProvider().name()       // 가입 방식 enum → 문자열 (예: "LOCAL")
        );
    }

    // ==================================================
    // 회원 정보 수정 (MY-001)
    // ==================================================
    /**
     * 로그인한 사용자의 닉네임과 연락처를 수정한다.
     * @param request     수정할 닉네임, 연락처
     * @throws ResourceConflictException 다른 회원이 이미 쓰는 닉네임일 때(409)
     */
    @Transactional // 데이터를 바꾸는 작업이라 readOnly 없이
    public void updateMyProfile(MyProfileUpdateRequest request) {
        updateMyProfile(request.getNickname(), request.getPhone());
    }

    @Transactional
    public void updateMyProfile(String nickname, String phone) {
        // 1. 로그인한 사용자 찾기(공통 메서드 재사용)
        User user = findLoginUser();

        // 2. 닉네임 중복 검사
        // - 내 현재 닉네임을 그대로 저장하는 건 중복 아님. (기능 명세서 비고)
        // - 닉네임이 "바뀐 경우에만" DB에서 중복 확인
        String newNickname = nickname;
        boolean nicknameChanged = !newNickname.equals(user.getNickname());

        if (nicknameChanged && userRepository.existsByNickname(newNickname)) {
            throw new ResourceConflictException("이미 사용 중인 닉네임입니다. 다른 닉네임을 입력해주세요.");
        }
        // 3. 값 변경
        user.setNickname(newNickname);

        // 연락처는 하이픈을 지우고 숫자만 저장 (010-1234-5678 -> 01012345678)
        // 하이픈 표시는 프론트가 화면에서 붙임
        user.setPhone(phone.replace("-",""));

        // 4. users 테이블에 저장 (팀 규칙: save 명시적)
        userRepository.save(user);
    }

    // 알림 설정 조회, 변경
    @Transactional(readOnly = true)
    public AlarmSettingResponse getAlarmSetting() {
        User user = findLoginUser();

        return new AlarmSettingResponse(
                user.getClassContentAlarm(),
                user.getQnaAlarm(),
                user.getOfflineClassAlarm(),
                user.getMarketingAgree());
    }

    @Transactional
    public void updateAlarmSetting(AlarmSettingUpdateRequest request) {
        User user = findLoginUser();
        String type = request.getType();
        Boolean enabled = request.getEnabled();

        // 요청 값을 칸 이름으로 바로 쓰지 않고 정해둔 4개만 허용
        if (type.equals("CLASS_CONTENT")) {
            user.setClassContentAlarm(enabled);
        } else if (type.equals("QNA")) {
            user.setQnaAlarm(enabled);
        } else if (type.equals("OFFLINE_CLASS")) {
            user.setOfflineClassAlarm(enabled);
        } else if (type.equals("MARKETING")) {
            user.setMarketingAgree(enabled);
        } else {
            throw new InvalidStateException("지원하지 않는 알림 종류입니다.");
        }

        userRepository.save(user);
    }

    // ==================================================
    // 공통 메서드 (마이페이지 기능에서 함께 사용)
    // ==================================================

    /**
     * 현재 로그인한 사용자를 DB에서 찾는다.
     * (JWT 필터가 SecurityContext에 저장해 둔 이메일 사용)
     * @throws ResourceNotFoundException DB에 해당 사용자가 없을 때 (404)
     */
    private User findLoginUser() {

        // 1. 필터가 저장해 둔 로그인 사용자 이메일 꺼내기
        String email = SecurityContextHolder.getContext().getAuthentication().getName();

        // 2. 이메일로 DB 조회 -> 있으면 꺼내고, 없으면 404
        return userRepository.findByEmail(email)
                .orElseThrow(() -> new ResourceNotFoundException("존재하지 않는 계정입니다."));

    }
}
