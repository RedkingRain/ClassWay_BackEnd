package com.greenproject.classway.service;

import com.greenproject.classway.dto.*;
import com.greenproject.classway.entity.*;
import com.greenproject.classway.exceptions.*;
import com.greenproject.classway.global.FileStatus;
import com.greenproject.classway.global.UserProvider;
import com.greenproject.classway.global.UserRole;
import com.greenproject.classway.global.UserState;
import com.greenproject.classway.repository.*;
import com.greenproject.classway.security.JwtTokenProvider;
import com.greenproject.classway.service.file.FileStorageService;
import com.greenproject.classway.service.file.FileValidator;
import org.springframework.web.multipart.MultipartFile;
import jakarta.validation.Valid;
import lombok.AllArgsConstructor;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.file.Paths;
import java.security.SecureRandom;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Date;
import java.util.List;
import java.util.Optional;

@Service
@AllArgsConstructor
public class AuthService {
    private static final SecureRandom OTP_RANDOM = new SecureRandom();
    private static final int MAX_OTP_ATTEMPTS = 5;
    private static final int OTP_RESEND_COOLDOWN_SECONDS = 60;
    private final UserRepository userRepository;
    private final TutorRepository tutorRepository;
    private final RefreshTokenRepository refreshTokenRepository;
    private final AccessTokenBlacklistRepository accessTokenBlackListRepository;
    private final TutorsCareerFileRepository tutorsCareerFileRepository;
    private final AuthenticationManager authenticationManager;
    private final JwtTokenProvider tokenProvider;
    private final PasswordEncoder passwordEncoder;
    private final FileStorageService fileStorageService; // 인터페이스 주입
    private final FileValidator fileValidator;
    private final EmailVerificationRepository emailVerificationRepository;
    private final JavaMailSender mailSender;

    // 수강생 회원가입
    @Transactional
    public void signupStudent(SignupStudentRequest signupStudentRequest) {
        checkSignupEmailCode(signupStudentRequest.getEmail(), signupStudentRequest.getEmail_code());

        // 이메일이 사용 중인지 확인
        if (userRepository.existsByEmail(signupStudentRequest.getEmail())) {
            throw new ResourceConflictException("Email already exists");
        }

        // 닉네임이 사용 중인지 확인
        if (userRepository.existsByNickname(signupStudentRequest.getNickname())) {
            throw new ResourceConflictException("NickName already exists");
        }

        // 비밀번호 정책 및 프로필 이미지 매직바이트 검증 (DB 저장 전 검증)
        validatePasswordPolicy(signupStudentRequest.getPassword());
        List<MultipartFile> profileImages = filterAndValidateProfileImages(signupStudentRequest.getProfile_image());

        // 비밀번호 해싱
        String hashedPassword = passwordEncoder.encode(signupStudentRequest.getPassword());

        // db save
        User user = new User();
        user.setEmail(signupStudentRequest.getEmail());
        user.setPassword(hashedPassword);
        user.setName(signupStudentRequest.getName());
        user.setPhone(signupStudentRequest.getPhone());
        user.setNickname(signupStudentRequest.getNickname());

        // 1. 파일 저장 서비스 호출 (로컬이든 S3든 인터페이스를 통해 알아서 처리됨)
        List<String> imageFilePaths = fileStorageService.storeFiles(profileImages, "public/profile");
        // 2. 반환받은 경로(URL) 리스트를 DB 엔티티에 매핑하여 저장
        for (String path : imageFilePaths) {
            user.setProfileImage(path);
        }

        // 역할은 요청 값이 아니라 가입 종류로 서버가 정함 (ADMIN 가입 방지)
        user.setRole(UserRole.STUDENT);
        user.setClassContentAlarm(signupStudentRequest.getClass_content_alarm());
        user.setQnaAlarm(signupStudentRequest.getQna_alarm());
        user.setOfflineClassAlarm(signupStudentRequest.getOffline_class_alarm());
        user.setMarketingAgree(signupStudentRequest.getMarketing_agree());

        userRepository.save(user);
    }

    // 강사 회원가입
    @Transactional
    public void signupTutor(SignupTutorRequest signupTutorRequest) {
        checkSignupEmailCode(signupTutorRequest.getEmail(), signupTutorRequest.getEmail_code());

        // 이메일이 사용 중인지 확인
        if (userRepository.existsByEmail(signupTutorRequest.getEmail())) {
            throw new ResourceConflictException("Email already exists");
        }

        // 닉네임이 사용 중인지 확인
        if (userRepository.existsByNickname(signupTutorRequest.getNickname())) {
            throw new ResourceConflictException("NickName already exists");
        }

        // 비밀번호 정책 및 프로필 이미지/증빙 자료 매직바이트 검증 (DB 저장 전 검증)
        validatePasswordPolicy(signupTutorRequest.getPassword());
        List<MultipartFile> profileImages = filterAndValidateProfileImages(signupTutorRequest.getProfile_image());
        List<MultipartFile> documentFiles = filterAndValidateTutorDocuments(signupTutorRequest.getDocument_file());

        // 비밀번호 해싱
        String hashedPassword = passwordEncoder.encode(signupTutorRequest.getPassword());

        // user table save
        User user = new User();
        user.setEmail(signupTutorRequest.getEmail());
        user.setPassword(hashedPassword);
        user.setName(signupTutorRequest.getName());
        user.setPhone(signupTutorRequest.getPhone());
        user.setNickname(signupTutorRequest.getNickname());

        // 1. 파일 저장 서비스 호출 (로컬이든 S3든 인터페이스를 통해 알아서 처리됨)
        List<String> imageFilePaths = fileStorageService.storeFiles(profileImages, "public/profile");
        // 2. 반환받은 경로(URL) 리스트를 DB 엔티티에 매핑하여 저장
        for (String path : imageFilePaths) {
            user.setProfileImage(path);
        }

        // 역할은 요청 값이 아니라 가입 종류로 서버가 정함 (ADMIN 가입 방지)
        user.setRole(UserRole.TUTOR);
        user.setClassContentAlarm(signupTutorRequest.getClass_content_alarm());
        user.setQnaAlarm(signupTutorRequest.getQna_alarm());
        user.setOfflineClassAlarm(signupTutorRequest.getOffline_class_alarm());
        user.setMarketingAgree(signupTutorRequest.getMarketing_agree());

        userRepository.save(user);

        // tutor table save
        Optional<User> optionalUser = userRepository.findByEmail(signupTutorRequest.getEmail());

        if (optionalUser.isEmpty()) {
            throw new ResourceNotFoundException("존재하지 않는 계정 입니다.");
        }

        User newUser = optionalUser.get();

        Tutor tutor = new Tutor();
        tutor.setUser(newUser);
        tutor.setIntro(signupTutorRequest.getIntro());
        tutor.setCareer(signupTutorRequest.getCareer());

        tutorRepository.save(tutor);

        // TutorsCareerFile table save
        Optional<Tutor> optionalTutor = tutorRepository.findByUserId(newUser.getId());

        if (optionalTutor.isEmpty()) {
            throw new ResourceNotFoundException("존재하지 않는 강사 입니다.");
        }

        Tutor newTutor = optionalTutor.get();

        List<String> documentFilePaths = fileStorageService.storeFiles(documentFiles, "private/tutor");
        for (String path : documentFilePaths) {
            String normalizedPath = path.replace("\\", "/");
            String savedFileName = normalizedPath.substring(normalizedPath.lastIndexOf('/') + 1);

            TutorsCareerFile tutorsCareerFile = new TutorsCareerFile();
            tutorsCareerFile.setTutor(newTutor);
            tutorsCareerFile.setFileName(savedFileName);
            tutorsCareerFile.setFileUrl(path);
            tutorsCareerFile.setStatus(FileStatus.TEMP);

            tutorsCareerFileRepository.save(tutorsCareerFile);
        }
    }

    private List<MultipartFile> filterAndValidateProfileImages(List<MultipartFile> files) {
        if (files == null || files.isEmpty()) {
            return List.of();
        }
        List<MultipartFile> valid = new java.util.ArrayList<>();
        for (MultipartFile file : files) {
            if (file == null || file.isEmpty()) continue;
            fileValidator.validateImageFile(
                    file,
                    5L * 1024 * 1024,
                    FileValidator.DEFAULT_MAX_FILENAME_LENGTH,
                    "프로필 이미지는 5MB 이하의 JPG, PNG 파일만 업로드할 수 있습니다."
            );
            valid.add(file);
        }
        return valid;
    }

    private List<MultipartFile> filterAndValidateTutorDocuments(List<MultipartFile> files) {
        if (files == null || files.isEmpty()) {
            return List.of();
        }
        List<MultipartFile> valid = new java.util.ArrayList<>();
        for (MultipartFile file : files) {
            if (file == null || file.isEmpty()) continue;
            fileValidator.validateDocumentOrImageFile(
                    file,
                    10L * 1024 * 1024,
                    FileValidator.DEFAULT_MAX_FILENAME_LENGTH,
                    "증빙 자료는 파일당 10MB 이하의 PDF, JPG, PNG 파일만 첨부할 수 있습니다."
            );
            valid.add(file);
        }
        return valid;
    }

    // 가입 API를 바로 불러 남의 이메일로 가입하지 못하게 인증번호를 다시 확인, 이메일 인증 완료 후 10분까지 인정
    private void checkSignupEmailCode(String email, String code) {
        EmailVerification verification = emailVerificationRepository.findTopByEmailOrderByIdDesc(email)
                .orElseThrow(() -> new InvalidStateException("이메일 인증을 다시 진행해 주세요."));

        if (verification.getVerifiedAt() == null
                || verification.getVerifiedAt().plusMinutes(10).isBefore(LocalDateTime.now())) {
            throw new InvalidStateException("이메일 인증을 다시 진행해 주세요.");
        }
        if (!verification.getCode().equals(code)) {
            int nextAttempt = verification.getAttemptCount() + 1;
            if (nextAttempt >= MAX_OTP_ATTEMPTS) {
                emailVerificationRepository.delete(verification);
            } else {
                verification.setAttemptCount(nextAttempt);
                emailVerificationRepository.save(verification);
            }
            throw new InvalidStateException("이메일 인증을 다시 진행해 주세요.");
        }

        emailVerificationRepository.delete(verification);
    }

    // 로그인
    @Transactional(noRollbackFor = UnauthenticatedException.class)
    public LoginResponse login(LoginRequest loginRequest) {
        // 1. 계정 존재하는건지 확인
        Optional<User> optionalUser = userRepository.findByEmail(loginRequest.getEmail());

        if (optionalUser.isEmpty()) {
            throw new ResourceNotFoundException("존재하지 않는 계정 입니다.");
        }

        User user = optionalUser.get();

        // 2. 계정 상태(탈퇴/휴면) 선행 검증
        if (user.getStatus() == UserState.DISABLED) {
            throw new UnauthenticatedException("탈퇴된 회원입니다.");
        } else if (user.getStatus() == UserState.WITHDRAWN) {
            throw new UnauthenticatedException("휴면된 계정입니다.");
        }

        // 3. 계정 잠금 상태(locked_until) 검증
        LocalDateTime now = LocalDateTime.now();
        if (user.getLockedUntil() != null) {
            if (user.getLockedUntil().isAfter(now)) {
                throw new UnauthenticatedException("로그인 시도 횟수를 초과 했습니다. 잠시 후 다시 시도해주세요.");
            } else {
                // 잠금 시간이 경과한 경우 실패 횟수 및 잠금 시간 초기화
                user.setLoginFailCount(0);
                user.setLockedUntil(null);
            }
        }

        // 4. ID 및 Password 일치 여부 검증
        try {
            authenticationManager.authenticate(
                new UsernamePasswordAuthenticationToken(loginRequest.getEmail(), loginRequest.getPassword())
            );
        } catch (AuthenticationException e) {
            int failCount = (user.getLoginFailCount() == null ? 0 : user.getLoginFailCount()) + 1;
            user.setLoginFailCount(failCount);

            if (failCount >= 5) {
                user.setLockedUntil(LocalDateTime.now().plusMinutes(10));
                userRepository.save(user);
                throw new UnauthenticatedException("로그인 시도 횟수를 초과 했습니다. 잠시 후 다시 시도해주세요.");
            }

            userRepository.save(user);
            throw new UnauthenticatedException("아이디 또는 비밀번호가 올바르지 않습니다.");
        }

        // 5. 로그인 성공 시 실패 횟수 및 잠금 시간 초기화
        if (user.getLoginFailCount() != null && user.getLoginFailCount() > 0 || user.getLockedUntil() != null) {
            user.setLoginFailCount(0);
            user.setLockedUntil(null);
            userRepository.save(user);
        }

        if (Boolean.TRUE.equals(user.getPasswordlessEnabled())) {
            throw new ResourceConflictException("Passwordless로 로그인해 주세요.");
        }

        return issueTokens(user);
    }

    // 일반 로그인과 소셜 로그인이 같이 쓰는 토큰 발급
    @Transactional
    public LoginResponse issueTokens(User user) {
        String accessToken = tokenProvider.generateAccessToken(user.getEmail(), user.getId(), user.getRole().name());
        String refreshToken = tokenProvider.generateRefreshToken(user.getEmail());

        Date expiration = tokenProvider.getExpirationToken(refreshToken);
        LocalDateTime expirationDatetime = expiration.toInstant().atZone(
                ZoneId.systemDefault()
        ).toLocalDateTime();

        // 같은 회원의 로그인 요청을 줄 세움, 같은 회원 번호로 동시에 넣다가 서로 기다리는 일이 없게
        userRepository.findByEmailForUpdate(user.getEmail());
        // 회원당 리프레시 토큰은 하나, 없으면 넣고 있으면 바꿈
        refreshTokenRepository.saveOrUpdate(user.getId(), refreshToken, expirationDatetime);

        return new LoginResponse(accessToken, refreshToken, user.getId(), user.getEmail(), user.getName(), user.getRole().name());
    }

    // 로그아웃(토큰 삭제)
    @Transactional
    public void logout(String accessToken) {
        // 1. 해당 사용자의 리프레시 토큰 무효화
        // - DB에서 해당 사용자의 리프레시 토큰을 지운다.
        String email = SecurityContextHolder.getContext().getAuthentication().getName();
        Optional<User> optionalUser = userRepository.findByEmail(email);

        if (optionalUser.isEmpty()) {
            throw new ResourceNotFoundException("존재하지 않는 계정 입니다.");
        }

        User user = optionalUser.get();

        List<RefreshToken> tokens = refreshTokenRepository.findByUserId(user.getId());
        refreshTokenRepository.deleteAll(tokens);

        // 2. 해당 사용자의 엑세스 토큰 무효화
        // - DB 내 블랙리스트 테이블에 해당 토큰을 추가한다.
        // - 만료 이후에는 블랙리스트 해제가 필요하므로 만료일자도 함께 넣는다.
        Date expiration = tokenProvider.getExpirationToken(accessToken);
        LocalDateTime convertedDateTime = expiration.toInstant().atZone(ZoneId.systemDefault()).toLocalDateTime();

        AccessTokenBlacklist accessTokenBlackList = new AccessTokenBlacklist();
        accessTokenBlackList.setToken(accessToken);
        accessTokenBlackList.setExpirationDatetime(convertedDateTime);
        accessTokenBlackListRepository.save(accessTokenBlackList);
    }

    @Transactional
    public void changePassword(PasswordChangeRequest request, String accessToken) {
        String email = SecurityContextHolder.getContext().getAuthentication().getName();
        User user = userRepository.findByEmailForUpdate(email)
                .orElseThrow(() -> new ResourceNotFoundException("존재하지 않는 계정입니다."));
        if (user.getStatus() != UserState.ACTIVE || user.getProvider() != UserProvider.LOCAL) {
            throw new InvalidStateException("비밀번호를 변경할 수 없는 계정입니다.");
        }
        if (!passwordEncoder.matches(request.currentPassword(), user.getPassword())) {
            throw new InvalidStateException("현재 비밀번호가 올바르지 않습니다.");
        }
        if (!request.newPassword().equals(request.confirmPassword())) {
            throw new InvalidStateException("새 비밀번호가 일치하지 않습니다.");
        }
        validatePasswordPolicy(request.newPassword());
        String newPassword = request.newPassword();
        if (passwordEncoder.matches(newPassword, user.getPassword())) {
            throw new InvalidStateException("기존 비밀번호와 동일한 비밀번호로 변경할 수 없습니다.");
        }
        user.setPassword(passwordEncoder.encode(newPassword));
        userRepository.save(user);
        logout(accessToken);
    }

    // 엑세스 토큰 재발급
    @Transactional(readOnly = true)
    public RefreshResponse refresh(String userRefreshToken) {
        // 1. 리프레시 토큰 위/변조 여부 검증
        if (!tokenProvider.validateRefreshToken(userRefreshToken)) {
            // 검증 실패 예외처리
            throw new UnauthenticatedException("만료되었거나 유효하지 않는 리프레시 토큰입니다.");
        }

        // 2. DB 내 존재하는 리프레시 토큰인지 검증
        Optional<RefreshToken> optionalRefreshToken = refreshTokenRepository.findByToken(userRefreshToken);
        if (optionalRefreshToken.isEmpty()) {
            throw new UnauthenticatedException("유효하지 않는 리프레시 토큰입니다.");
        }

        // 3. 해당 리프레시 토큰이 만료되진 않았는지 검증
        // ! + isAfter = 만료 시간이 현재보다 이전이거나 같은 경우 (=현재보다 미래가 아닌 경우)
        // isBefore = 만료 시간이 현재보다 이전인 경우
        // 만료 시각과 현재 시각이 정확히 같을 때도 만료된 것으로 처리
        if (!optionalRefreshToken.get().getExpirationDatetime().isAfter(LocalDateTime.now())) {
            throw new UnauthenticatedException("만료된 리프레시 토큰입니다.");
        }

        // 4. 토큰 내 유저네임(subject)의 유저 정보가 유효한지 검증
        // 해당 유저가 존재하는지, 활성화 상태인지(탈퇴하지는 않았는지) 등등
        String email = tokenProvider.getUsernameFromToken(userRefreshToken);
        Optional<User> optionalUser = userRepository.findByEmail(email);

        if (optionalUser.isEmpty()) {
            throw new ResourceNotFoundException("존재하지 않는 계정 입니다.");
        }

        User user = optionalUser.get();

        if (user == null ||  user.getStatus() != UserState.ACTIVE) {
            throw new UnauthenticatedException("인증할 수 없는 계정입니다.");
        }

        // 신규 엑세스 토큰 생성
        String accessToken = tokenProvider.generateAccessToken(email, user.getId(), user.getRole().name());
        return new RefreshResponse(accessToken);
    }

    // 접속자 정보 조회
    @Transactional(readOnly = true)
    public MyInfoResponse getUserInfo(String accessToken) {
        // 1. 유저 아이디로 DB 조회함
        int userId = tokenProvider.getUserIdFromToken(accessToken);
        Optional<User> optionalUser = userRepository.findById(userId);

        if (optionalUser.isEmpty()) {
            throw new ResourceNotFoundException("존재하지 않는 계정입니다.");
        }

        User user = optionalUser.get();

        // 2. 유저 ID로 DB에서 이 유저의 이름과 이메일을 받아옴.
        String name = user.getName();
        String email = user.getEmail();

        // 3. 강사 신청 상태 (강사 신청을 안 한 회원은 null)
        //    강사는 가입 때부터 role이 TUTOR라서, 승인 대기 / 반려 / 승인을 구분하려면 필요
        String tutorStatus = tutorRepository.findByUserId(userId)
                .map((tutor) -> tutor.getApprovalStatus().name())
                .orElse(null);

        // 4. MyInfoResponse 객체를 생성하여 돌려줌
        return new MyInfoResponse(userId, email, name, user.getRole().name(), user.getNickname(), tutorStatus);

    }

    // 회원 정보 수정
    @Transactional
    public void updateUserInfo() {

    }

    // 닉네임 중복 체크
    @Transactional(readOnly = true)
    public void checkNicknameDuplicate(NicknameCheckRequest nicknameCheckRequest) {
        boolean exists = userRepository.existsByNickname(nicknameCheckRequest.getNickname());
        if (exists) {
            throw new ResourceConflictException("이미 사용 중인 닉네임입니다.");
        }
    }

    // 이메일 중복 체크 및 인증번호 발송
    @Transactional
    public void checkEmail(EmailCheckRequest emailCheckRequest) {
        // 1. DB에서 이메일로 유저 정보 조회
        Optional<User> optionalUser = userRepository.findByEmail(emailCheckRequest.getEmail());

        // 2. 유저 정보가 존재하는지 확인
        if (!optionalUser.isEmpty()) {
            User user = optionalUser.get();
            // 2-1. 존재 시, 해당 계정이 소셜 로그인 계정인지 확인
            if (!user.getProvider().equals(UserProvider.LOCAL)) {
                throw new ResourceConflictException("소셜 로그인 계정입니다.");
            }
            else {
                throw new ResourceConflictException("이미 사용 중인 계정입니다.");
            }
        }

        // 3. Google SMTP를 통한 인증번호 이메일 발송
        sendVerificationEmail(emailCheckRequest.getEmail());
    }

    @Transactional
    public void sendVerificationEmail(String toEmail) {
        sendVerificationEmail(toEmail, "GENERAL");
    }

    @Transactional
    public void sendVerificationEmail(String toEmail, String purpose) {
        emailVerificationRepository.findTopByEmailOrderByIdDesc(toEmail).ifPresent(latest -> {
            if (latest.getCreatedAt() != null
                    && latest.getCreatedAt().plusSeconds(OTP_RESEND_COOLDOWN_SECONDS).isAfter(LocalDateTime.now())) {
                throw new InvalidStateException("인증번호 재발송은 60초 후에 가능합니다.");
            }
        });

        // 1. 6자리 인증번호 생성 (000000 ~ 999999, SecureRandom)
        String verificationCode = String.format("%06d", OTP_RANDOM.nextInt(1_000_000));

        // 2. DB에 인증 정보 저장 (만료시간: 현재 시점 기준 3분 뒤)
        EmailVerification verification = new EmailVerification();
        verification.setEmail(toEmail);
        verification.setCode(verificationCode);
        verification.setPurpose(purpose);
        verification.setAttemptCount(0);
        verification.setExpiresAt(LocalDateTime.now().plusMinutes(3));

        emailVerificationRepository.save(verification);

        SimpleMailMessage message = new SimpleMailMessage();
        message.setTo(toEmail);
        message.setSubject("[ClassWay] 이메일 인증번호 안내");
        message.setText("안녕하세요, ClassWay입니다.\n\n"
                + "이메일 인증번호는 아래와 같습니다.\n\n"
                + "인증번호: [" + verificationCode + "]\n\n"
                + "해당 인증번호는 발송 시점으로부터 3분간 유효합니다.\n"
                + "감사합니다.");

        mailSender.send(message);
    }

    public void sendTemporaryPasswordEmail(String toEmail, String temporaryPassword) {
        SimpleMailMessage message = new SimpleMailMessage();
        message.setTo(toEmail);
        message.setSubject("[ClassWay] 임시 비밀번호 안내");
        message.setText("안녕하세요, ClassWay입니다.\n\n"
                + "관리자가 비밀번호를 초기화했습니다.\n"
                + "임시 비밀번호: " + temporaryPassword + "\n\n"
                + "임시 비밀번호로 로그인할 수 있습니다.\n"
                + "새 비밀번호를 설정하려면 비밀번호 찾기에서 별도 이메일 인증을 진행해 주세요.\n"
                + "감사합니다.");
        mailSender.send(message);
    }

    // 이메일 인증번호 검증 (실패 횟수 5회 초과 시 폐기, 성공 시 verifiedAt 기록)
    @Transactional(noRollbackFor = UnauthenticatedException.class)
    public void verifyEmailCode(EmailVerifyRequest emailVerifyRequest) {
        // 1. 해당 이메일로 발송된 가장 최신의 인증 정보 1건 조회 (id 내림차순)
        EmailVerification verification = emailVerificationRepository
                .findTopByEmailOrderByIdDesc(emailVerifyRequest.getEmail())
                .orElseThrow(() -> new UnauthenticatedException("인증번호가 만료되었습니다. 재발송하여 인증해주십쇼."));

        // 2. 인증번호 유효 시간(만료 여부) 확인
        if (verification.getExpiresAt().isBefore(LocalDateTime.now())) {
            throw new UnauthenticatedException("인증번호가 만료되었습니다. 재발송하여 인증해주십쇼.");
        }

        // 3. 인증번호 대조 확인 (5회 실패 시 폐기)
        if (!verification.getCode().equals(emailVerifyRequest.getCode())) {
            int nextAttempt = verification.getAttemptCount() + 1;
            if (nextAttempt >= MAX_OTP_ATTEMPTS) {
                emailVerificationRepository.delete(verification);
                throw new UnauthenticatedException("인증번호 입력 횟수를 초과했습니다. 다시 발송하여 인증해주세요.");
            }
            verification.setAttemptCount(nextAttempt);
            emailVerificationRepository.save(verification);
            throw new UnauthenticatedException("인증번호가 일치하지 않습니다.");
        }

        verification.setVerifiedAt(LocalDateTime.now());
        emailVerificationRepository.save(verification);
    }

    // 아이디(이메일) 찾기
    @Transactional(readOnly = true)
    public FindEmailResponse findEmail(FindEmailRequest findEmailRequest) {
        // 1. 이름과 전화번호로 회원 다건 조회
        List<User> users = userRepository.findByNameAndPhone(findEmailRequest.getName(), findEmailRequest.getPhone());

        if (users.isEmpty()) {
            throw new ResourceNotFoundException("입력하신 정보와 일치하는 회원이 존재하지 않습니다.");
        }

        // 2. 활성 계정 필터링
        List<User> activeUsers = users.stream()
                .filter(user -> user.getStatus() == UserState.ACTIVE)
                .toList();

        // 3. 활성 계정이 없고 비활성 계정만 존재하는 경우 예외 처리
        if (activeUsers.isEmpty()) {
            boolean hasWithdrawn = users.stream()
                    .anyMatch(user -> user.getStatus() == UserState.WITHDRAWN);
            if (hasWithdrawn) {
                throw new UnauthenticatedException("휴면 처리 된 회원 입니다.");
            }
            throw new UnauthenticatedException("탈퇴 처리 된 회원 입니다.");
        }

        // 4. 이메일 마스킹 처리 및 가입 방식(provider) 매핑
        List<FindEmailResponse.EmailInfo> maskedEmails = activeUsers.stream()
                .map(user -> new FindEmailResponse.EmailInfo(
                        maskEmail(user.getEmail()),
                        user.getProvider().name()
                ))
                .toList();

        return new FindEmailResponse(maskedEmails);
    }

    // 이메일 마스킹 헬퍼 메서드
    private String maskEmail(String email) {
        int atIndex = email.indexOf('@');
        if (atIndex <= 0) {
            return email;
        }

        String localPart = email.substring(0, atIndex);
        String domainPart = email.substring(atIndex);
        int length = localPart.length();

        String maskedLocal;
        if (length >= 4) {
            maskedLocal = localPart.substring(0, 2) + "*".repeat(length - 2);
        } else if (length == 3) {
            maskedLocal = localPart.substring(0, 1) + "**";
        } else if (length == 2) {
            maskedLocal = "**";
        } else {
            maskedLocal = "*";
        }

        return maskedLocal + domainPart;
    }

    // 비밀번호 초기화
    @Transactional(noRollbackFor = UnauthenticatedException.class)
    public void resetPassword(PasswordResetRequest passwordResetRequest) {
        validatePasswordPolicy(passwordResetRequest.getPassword());

        // 1. 이메일 인증번호 재검증
        EmailVerification verification = emailVerificationRepository
                .findTopByEmailOrderByIdDesc(passwordResetRequest.getEmail())
                .orElseThrow(() -> new UnauthenticatedException("인증번호가 만료되었습니다. 재발송하여 인증해주십쇼."));

        if (verification.getExpiresAt().isBefore(LocalDateTime.now())) {
            throw new UnauthenticatedException("인증번호가 만료되었습니다. 재발송하여 인증해주십쇼.");
        }

        if (!verification.getCode().equals(passwordResetRequest.getCode())) {
            int nextAttempt = verification.getAttemptCount() + 1;
            if (nextAttempt >= MAX_OTP_ATTEMPTS) {
                emailVerificationRepository.delete(verification);
                throw new UnauthenticatedException("인증번호 입력 횟수를 초과했습니다. 다시 발송하여 인증해주세요.");
            }
            verification.setAttemptCount(nextAttempt);
            emailVerificationRepository.save(verification);
            throw new UnauthenticatedException("인증번호가 일치하지 않습니다.");
        }

        // 2. 회원 존재 및 계정 상태 검증
        User user = userRepository.findByEmail(passwordResetRequest.getEmail())
                .orElseThrow(() -> new ResourceNotFoundException("입력하신 정보와 일치하는 회원이 존재하지 않습니다."));

        // 인증번호 발송 때만 소셜 계정을 막으면, 소셜 가입 때 받은 번호로 이 API를 바로 불러 비밀번호를 만들 수 있음
        if (user.getProvider() != UserProvider.LOCAL) {
            throw new ResourceConflictException("소셜 로그인 계정입니다.");
        }
        if (user.getStatus() == UserState.DISABLED) {
            throw new UnauthenticatedException("탈퇴 처리 된 회원 입니다.");
        } else if (user.getStatus() == UserState.WITHDRAWN) {
            throw new UnauthenticatedException("휴면 처리 된 회원 입니다.");
        }

        // 3. 기존 비밀번호와 동일 여부 검증
        if (user.getPassword() != null && passwordEncoder.matches(passwordResetRequest.getPassword(), user.getPassword())) {
            throw new InvalidStateException("기존 비밀번호와 동일한 비밀번호로 변경할 수 없습니다.");
        }

        // 4. 새 비밀번호 암호화 및 업데이트
        String hashedPassword = passwordEncoder.encode(passwordResetRequest.getPassword());
        user.setPassword(hashedPassword);
        userRepository.save(user);

        // 5. 기존 리프레시 토큰 만료(삭제) 및 사용한 이메일 인증 정보 삭제
        List<RefreshToken> tokens = refreshTokenRepository.findByUserId(user.getId());
        refreshTokenRepository.deleteAll(tokens);
        emailVerificationRepository.delete(verification);
    }

    // 이메일 소셜 계정 체크 및 인증번호 발송
    @Transactional
    public void socialCheckEmailSend(EmailCheckRequest emailCheckRequest) {
        // 1. DB에서 이메일로 유저 정보 조회
        Optional<User> optionalUser = userRepository.findByEmail(emailCheckRequest.getEmail());

        // 2. 유저 정보가 존재하는지 확인
        if (optionalUser.isEmpty()) {
            throw new ResourceNotFoundException("존재하지 않는 계정입니다.");
        }
        else {
            User user = optionalUser.get();
            // 2-1. 존재 시, 해당 계정이 소셜 로그인 계정인지 확인
            if (!user.getProvider().equals(UserProvider.LOCAL)) {
                throw new ResourceConflictException("소셜 로그인 계정입니다.");
            }
        }

        // 3. Google SMTP를 통한 인증번호 이메일 발송
        sendVerificationEmail(emailCheckRequest.getEmail(), "PASSWORD_RESET");
    }

    private void validatePasswordPolicy(String password) {
        if (password == null || password.isBlank()) {
            throw new InvalidStateException("비밀번호 규칙을 확인해 주세요.");
        }
        long letters = password.chars().filter(ch -> ch >= 'a' && ch <= 'z' || ch >= 'A' && ch <= 'Z').count();
        long digits = password.chars().filter(ch -> ch >= '0' && ch <= '9').count();
        long special = password.chars().filter(ch -> !(ch >= 'a' && ch <= 'z'
                || ch >= 'A' && ch <= 'Z' || ch >= '0' && ch <= '9') && !Character.isWhitespace(ch)).count();
        if (password.length() < 12 || password.length() > 20 || password.chars().anyMatch(Character::isWhitespace)
                || letters < 8 || letters > 12 || digits < 2 || digits > 4 || special < 1) {
            throw new InvalidStateException("비밀번호 규칙을 확인해 주세요.");
        }
    }
}
