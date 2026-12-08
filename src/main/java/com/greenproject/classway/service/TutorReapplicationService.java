package com.greenproject.classway.service;

import com.greenproject.classway.dto.TutorReapplicationContextResponse;
import com.greenproject.classway.entity.Tutor;
import com.greenproject.classway.entity.TutorsCareerFile;
import com.greenproject.classway.entity.User;
import com.greenproject.classway.exceptions.AuthorizationFailureException;
import com.greenproject.classway.exceptions.InvalidStateException;
import com.greenproject.classway.exceptions.ResourceNotFoundException;
import com.greenproject.classway.global.FileStatus;
import com.greenproject.classway.global.TutorApprovalStatus;
import com.greenproject.classway.global.UserRole;
import com.greenproject.classway.global.UserState;
import com.greenproject.classway.repository.TutorRepository;
import com.greenproject.classway.repository.TutorsCareerFileRepository;
import com.greenproject.classway.repository.UserRepository;
import com.greenproject.classway.service.file.FileStorageService;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.time.LocalDateTime;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

@Service
@RequiredArgsConstructor
public class TutorReapplicationService {
    private static final int MAX_FILE_COUNT = 5;
    private static final long MAX_FILE_BYTES = 10L * 1024 * 1024;

    private final UserRepository userRepository;
    private final TutorRepository tutorRepository;
    private final TutorsCareerFileRepository careerFileRepository;
    private final FileStorageService fileStorageService;

    @Transactional(readOnly = true)
    public TutorReapplicationContextResponse getContext() {
        Tutor tutor = rejectedTutor(false);
        List<TutorReapplicationContextResponse.AttachedFile> files = careerFileRepository
                .findByTutorOrderByFileIdAsc(tutor).stream()
                .map(file -> new TutorReapplicationContextResponse.AttachedFile(
                        file.getFileId(), displayName(file.getFileName()), fileSize(file.getFileUrl())))
                .toList();
        return new TutorReapplicationContextResponse(tutor.getCareer(), tutor.getRejectReason(), files);
    }

    @Transactional
    public void reapply(String career, List<Integer> retainedFileIds, List<MultipartFile> documentFiles) {
        Tutor tutor = rejectedTutor(true);
        List<TutorsCareerFile> existing = careerFileRepository.findByTutorOrderByFileIdAsc(tutor);
        List<Integer> retained = retainedFileIds == null ? List.of() : retainedFileIds;
        Set<Integer> retainedIds = new HashSet<>(retained);
        Set<Integer> ownedIds = new HashSet<>(existing.stream().map(TutorsCareerFile::getFileId).toList());
        if (retainedIds.size() != retained.size() || !ownedIds.containsAll(retainedIds)) {
            throw new InvalidStateException("보유하지 않은 증빙 자료가 포함되어 있습니다.");
        }

        List<MultipartFile> uploads = documentFiles == null ? List.of() : documentFiles;
        if (retainedIds.size() + uploads.size() > MAX_FILE_COUNT) {
            throw new InvalidStateException("증빙 자료는 최대 5개까지 첨부할 수 있습니다.");
        }
        uploads.forEach(this::validateFile);

        List<String> storedPaths = fileStorageService.storeFiles(uploads);
        if (storedPaths.size() != uploads.size()) {
            throw new InvalidStateException("증빙 자료를 저장하지 못했습니다.");
        }
        careerFileRepository.deleteAll(existing.stream()
                .filter(file -> !retainedIds.contains(file.getFileId())).toList());
        for (String path : storedPaths) {
            String normalizedPath = path.replace('\\', '/');
            String savedName = normalizedPath.substring(normalizedPath.lastIndexOf('/') + 1);
            TutorsCareerFile file = new TutorsCareerFile();
            file.setTutor(tutor);
            file.setFileName(savedName);
            file.setFileUrl(path);
            file.setStatus(FileStatus.TEMP);
            careerFileRepository.save(file);
        }

        tutor.setCareer(career == null ? "" : career.trim());
        tutor.setApprovalStatus(TutorApprovalStatus.PENDING);
        tutor.setRejectReason(null);
        tutor.setApprovedBy(null);
        tutor.setApprovedAt(null);
        if (tutorRepository.updateAppliedAt(tutor.getTutorId(), LocalDateTime.now()) != 1) {
            throw new InvalidStateException("강사 신청일을 갱신하지 못했습니다.");
        }
    }

    private Tutor rejectedTutor(boolean forUpdate) {
        String email = SecurityContextHolder.getContext().getAuthentication().getName();
        User user = (forUpdate ? userRepository.findByEmailForUpdate(email) : userRepository.findByEmail(email))
                .orElseThrow(() -> new ResourceNotFoundException("존재하지 않는 회원입니다."));
        if (user.getRole() != UserRole.TUTOR || user.getStatus() != UserState.ACTIVE) {
            throw new AuthorizationFailureException("강사만 재신청할 수 있습니다.");
        }
        Tutor tutor = (forUpdate ? tutorRepository.findByUserIdForUpdate(user.getId())
                : tutorRepository.findByUserId(user.getId()))
                .orElseThrow(() -> new ResourceNotFoundException("강사 신청 내역을 찾을 수 없습니다."));
        if (tutor.getApprovalStatus() != TutorApprovalStatus.REJECTED) {
            throw new InvalidStateException("반려된 강사 신청만 다시 제출할 수 있습니다.");
        }
        return tutor;
    }

    private void validateFile(MultipartFile file) {
        String name = file.getOriginalFilename();
        if (file.isEmpty() || name == null || name.isBlank() || name.contains("/") || name.contains("\\")
                || file.getSize() > MAX_FILE_BYTES) {
            throw new InvalidStateException("증빙 자료는 파일당 10MB 이하의 PDF, JPG, PNG 파일만 첨부할 수 있습니다.");
        }
        String lowerName = name.toLowerCase(java.util.Locale.ROOT);
        String mime = file.getContentType();
        boolean allowed = lowerName.endsWith(".pdf") && "application/pdf".equals(mime)
                || (lowerName.endsWith(".jpg") || lowerName.endsWith(".jpeg")) && "image/jpeg".equals(mime)
                || lowerName.endsWith(".png") && "image/png".equals(mime);
        if (!allowed) {
            throw new InvalidStateException("PDF, JPG, PNG 파일만 첨부할 수 있습니다.");
        }
    }

    private Long fileSize(String path) {
        try {
            return fileStorageService.loadFile(path).contentLength();
        } catch (IOException | RuntimeException ignored) {
            return null;
        }
    }

    private String displayName(String storedName) {
        return storedName.length() > 37 && storedName.charAt(36) == '_'
                ? storedName.substring(37) : storedName;
    }
}
