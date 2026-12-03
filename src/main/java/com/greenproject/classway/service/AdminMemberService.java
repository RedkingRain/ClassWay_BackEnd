package com.greenproject.classway.service;

import com.greenproject.classway.dto.AdminMemberDetailResponse;
import com.greenproject.classway.dto.AdminMemberListResponse;
import com.greenproject.classway.dto.AdminMemberResponse;
import com.greenproject.classway.entity.User;
import com.greenproject.classway.exceptions.AuthorizationFailureException;
import com.greenproject.classway.exceptions.InvalidStateException;
import com.greenproject.classway.exceptions.ResourceConflictException;
import com.greenproject.classway.exceptions.ResourceNotFoundException;
import com.greenproject.classway.exceptions.UnauthenticatedException;
import com.greenproject.classway.global.ClassStatus;
import com.greenproject.classway.global.OrderStatus;
import com.greenproject.classway.global.ReservationStatus;
import com.greenproject.classway.global.TutorApprovalStatus;
import com.greenproject.classway.global.UserProvider;
import com.greenproject.classway.global.UserRole;
import com.greenproject.classway.global.UserState;
import com.greenproject.classway.repository.AdminMemberRepository;
import com.greenproject.classway.repository.RefreshTokenRepository;
import com.greenproject.classway.repository.TutorRepository;
import com.greenproject.classway.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.mail.MailException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.security.SecureRandom;
import java.time.LocalDateTime;
import java.util.Base64;
import java.util.Locale;

@Service
@RequiredArgsConstructor
public class AdminMemberService {
    private static final SecureRandom PASSWORD_RANDOM = new SecureRandom();

    private final AdminMemberRepository memberRepository;
    private final UserRepository userRepository;
    private final TutorRepository tutorRepository;
    private final RefreshTokenRepository refreshTokenRepository;
    private final AuthService authService;
    private final PasswordEncoder passwordEncoder;

    @Transactional(readOnly = true)
    public AdminMemberListResponse getMembers(String keyword, UserRole role, UserState status, int page, int size) {
        requireAdmin();
        if (page < 0 || size < 1 || size > 50) {
            throw new InvalidStateException("페이지는 0 이상, 페이지 크기는 1~50이어야 합니다.");
        }
        String search = keyword == null ? "" : keyword.trim().toLowerCase(Locale.ROOT);
        if (search.length() > 100) {
            throw new InvalidStateException("검색어는 100자 이하로 입력해 주세요.");
        }

        Page<User> result = memberRepository.search(
                search, role, status, PageRequest.of(page, size, Sort.by(Sort.Direction.DESC, "id")));
        return new AdminMemberListResponse(result.getTotalElements(), result.getTotalPages(), page,
                result.map(AdminMemberResponse::new).getContent());
    }

    @Transactional(readOnly = true)
    public AdminMemberDetailResponse getMember(Integer userId) {
        requireAdmin();
        User member = findMember(userId);
        return new AdminMemberDetailResponse(new AdminMemberResponse(member),
                memberRepository.countReservations(userId), memberRepository.countOrders(userId));
    }

    @Transactional
    public AdminMemberResponse changeRole(Integer userId, UserRole requestedRole) {
        User admin = requireAdmin();
        if (requestedRole == null) {
            throw new InvalidStateException("변경할 권한은 필수입니다.");
        }
        User member = findMemberForUpdate(userId);
        requireEditable(member, admin);
        if (member.getRole() == requestedRole) {
            return new AdminMemberResponse(member);
        }
        if (requestedRole == UserRole.TUTOR) {
            boolean approvedTutor = tutorRepository.findByUserId(userId)
                    .map(tutor -> tutor.getApprovalStatus() == TutorApprovalStatus.APPROVED)
                    .orElse(false);
            if (!approvedTutor) {
                throw new ResourceConflictException("승인된 강사 신청이 있어야 강사 권한을 부여할 수 있습니다.");
            }
        }
        if (member.getRole() == UserRole.TUTOR && memberRepository.countTutorClasses(userId) > 0) {
            throw new ResourceConflictException("등록된 클래스가 있는 강사의 권한은 변경할 수 없습니다.");
        }
        member.setRole(requestedRole);
        return new AdminMemberResponse(member);
    }

    @Transactional
    public void requestPasswordReset(Integer userId) {
        User admin = requireAdmin();
        User member = findMemberForUpdate(userId);
        requireEditable(member, admin);
        if (member.getProvider() != UserProvider.LOCAL) {
            throw new ResourceConflictException("소셜 로그인 계정은 비밀번호를 초기화할 수 없습니다.");
        }

        byte[] randomBytes = new byte[12];
        PASSWORD_RANDOM.nextBytes(randomBytes);
        String temporaryPassword = Base64.getUrlEncoder().withoutPadding().encodeToString(randomBytes);
        member.setPassword(passwordEncoder.encode(temporaryPassword));
        member.setLoginFailCount(0);
        member.setLockedUntil(null);
        refreshTokenRepository.deleteAll(refreshTokenRepository.findByUserId(userId));
        String email = member.getEmail();
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                try {
                    authService.sendTemporaryPasswordEmail(email, temporaryPassword);
                } catch (MailException e) {
                    throw new ResourceConflictException("비밀번호는 변경되었지만 이메일 발송에 실패했습니다. 다시 초기화해 주세요.");
                }
            }
        });
    }

    @Transactional
    public void deleteMember(Integer userId) {
        User admin = requireAdmin();
        User member = findMemberForUpdate(userId);
        requireEditable(member, admin);
        if (member.getRole() == UserRole.TUTOR
                && memberRepository.countTutorClassesByStatus(userId, ClassStatus.PUBLISHED) > 0) {
            throw new ResourceConflictException("공개 중인 클래스가 있는 강사의 계정은 삭제할 수 없습니다. 클래스 운영을 먼저 정리해 주세요.");
        }
        if (memberRepository.countReservationsByStatus(userId, ReservationStatus.RESERVED) > 0) {
            throw new ResourceConflictException("진행 중인 예약이 있어 계정을 삭제할 수 없습니다. 예약을 먼저 처리해 주세요.");
        }
        if (memberRepository.countOrdersByStatus(userId, OrderStatus.PENDING) > 0) {
            throw new ResourceConflictException("결제 대기 중인 주문이 있어 계정을 삭제할 수 없습니다.");
        }
        member.setStatus(UserState.DISABLED);
        member.setWithdrawnAt(LocalDateTime.now());
        refreshTokenRepository.deleteAll(refreshTokenRepository.findByUserId(userId));
    }

    private User findMember(Integer userId) {
        return memberRepository.findById(userId)
                .orElseThrow(() -> new ResourceNotFoundException("존재하지 않는 회원입니다."));
    }

    private User findMemberForUpdate(Integer userId) {
        return memberRepository.findByIdForUpdate(userId)
                .orElseThrow(() -> new ResourceNotFoundException("존재하지 않는 회원입니다."));
    }

    private void requireEditable(User member, User admin) {
        if (member.getId().equals(admin.getId())) {
            throw new AuthorizationFailureException("본인 계정은 이 화면에서 변경할 수 없습니다.");
        }
        if (member.getStatus() != UserState.ACTIVE) {
            throw new ResourceConflictException("삭제되거나 휴면 상태인 회원은 변경할 수 없습니다.");
        }
    }

    private User requireAdmin() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || !authentication.isAuthenticated()) {
            throw new UnauthenticatedException("로그인이 필요합니다.");
        }
        User user = userRepository.findByEmail(authentication.getName())
                .orElseThrow(() -> new ResourceNotFoundException("존재하지 않는 계정입니다."));
        if (user.getRole() != UserRole.ADMIN || user.getStatus() != UserState.ACTIVE) {
            throw new AuthorizationFailureException("관리자만 이용할 수 있습니다.");
        }
        return user;
    }
}
