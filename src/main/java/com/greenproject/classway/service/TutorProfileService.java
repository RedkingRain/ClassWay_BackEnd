package com.greenproject.classway.service;

import com.greenproject.classway.dto.TutorProfileResponse;
import com.greenproject.classway.dto.TutorProfileUpdateRequest;
import com.greenproject.classway.entity.Tutor;
import com.greenproject.classway.entity.User;
import com.greenproject.classway.exceptions.AuthorizationFailureException;
import com.greenproject.classway.exceptions.ResourceNotFoundException;
import com.greenproject.classway.global.TutorApprovalStatus;
import com.greenproject.classway.global.UserRole;
import com.greenproject.classway.global.UserState;
import com.greenproject.classway.repository.TutorRepository;
import com.greenproject.classway.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class TutorProfileService {
    private final TutorRepository tutorRepository;
    private final UserRepository userRepository;
    private final UserService userService;

    @Transactional(readOnly = true)
    public TutorProfileResponse getProfile() {
        Tutor tutor = approvedTutor();
        User user = tutor.getUser();
        return new TutorProfileResponse(user.getEmail(), user.getName(), user.getNickname(), user.getPhone(),
                user.getProfileImage(), tutor.getIntro(), tutor.getCareer(), user.getProvider().name());
    }

    @Transactional
    public void updateProfile(TutorProfileUpdateRequest request) {
        Tutor tutor = approvedTutor();
        userService.updateMyProfile(request.nickname(), request.phone());
        tutor.setIntro(request.intro() == null ? null : request.intro().trim());
        tutor.setCareer(request.career() == null ? null : request.career().trim());
    }

    public Tutor approvedTutor() {
        String email = SecurityContextHolder.getContext().getAuthentication().getName();
        User user = userRepository.findByEmail(email)
                .orElseThrow(() -> new ResourceNotFoundException("존재하지 않는 회원입니다."));
        if (user.getRole() != UserRole.TUTOR || user.getStatus() != UserState.ACTIVE) {
            throw new AuthorizationFailureException("승인된 활성 강사 계정만 이용할 수 있습니다.");
        }
        Tutor tutor = tutorRepository.findByUserId(user.getId())
                .orElseThrow(() -> new ResourceNotFoundException("강사 정보를 찾을 수 없습니다."));
        if (tutor.getApprovalStatus() != TutorApprovalStatus.APPROVED) {
            throw new AuthorizationFailureException("승인된 강사만 이용할 수 있습니다.");
        }
        return tutor;
    }
}
