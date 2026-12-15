package com.greenproject.classway.service;

import com.greenproject.classway.entity.Tutor;
import com.greenproject.classway.entity.TutorsCareerFile;
import com.greenproject.classway.entity.User;
import com.greenproject.classway.exceptions.InvalidStateException;
import com.greenproject.classway.global.TutorApprovalStatus;
import com.greenproject.classway.global.UserRole;
import com.greenproject.classway.repository.TutorRepository;
import com.greenproject.classway.repository.TutorsCareerFileRepository;
import com.greenproject.classway.repository.UserRepository;
import com.greenproject.classway.service.file.FileStorageService;
import com.greenproject.classway.service.file.FileValidator;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class TutorReapplicationServiceTest {
    @Mock UserRepository userRepository;
    @Mock TutorRepository tutorRepository;
    @Mock TutorsCareerFileRepository careerFileRepository;
    @Mock FileStorageService fileStorageService;
    @Spy FileValidator fileValidator = new FileValidator();
    @InjectMocks TutorReapplicationService service;

    @AfterEach
    void clearContext() {
        SecurityContextHolder.clearContext();
    }

    private Tutor rejectedTutor() {
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken("tutor@example.com", null));
        User user = new User();
        user.setId(7);
        user.setRole(UserRole.TUTOR);
        user.setEmail("tutor@example.com");
        when(userRepository.findByEmailForUpdate(user.getEmail())).thenReturn(Optional.of(user));
        Tutor tutor = new Tutor();
        tutor.setTutorId(12);
        tutor.setUser(user);
        tutor.setApprovalStatus(TutorApprovalStatus.REJECTED);
        tutor.setRejectReason("증빙 자료를 확인할 수 없습니다.");
        tutor.setApprovedAt(LocalDateTime.of(2026, 12, 1, 10, 0));
        when(tutorRepository.findByUserIdForUpdate(7)).thenReturn(Optional.of(tutor));
        return tutor;
    }

    @Test
    void 본인_자료만_남기고_새_자료를_첨부해_재신청한다() {
        Tutor tutor = rejectedTutor();
        TutorsCareerFile keep = new TutorsCareerFile();
        keep.setFileId(1);
        TutorsCareerFile remove = new TutorsCareerFile();
        remove.setFileId(2);
        when(careerFileRepository.findByTutorOrderByFileIdAsc(tutor)).thenReturn(List.of(keep, remove));
        MockMultipartFile upload = new MockMultipartFile("documentFiles", "new.pdf", "application/pdf",
                "%PDF-1.4\n%%EOF\n".getBytes(StandardCharsets.US_ASCII));
        when(fileStorageService.storeFiles(List.of(upload), "private/tutor"))
                .thenReturn(List.of("/upload/12345678-1234-1234-1234-123456789012_new.pdf"));
        when(tutorRepository.updateAppliedAt(eq(12), any(LocalDateTime.class))).thenReturn(1);

        service.reapply("  새 경력  ", List.of(1), List.of(upload));

        assertEquals(TutorApprovalStatus.PENDING, tutor.getApprovalStatus());
        assertEquals("새 경력", tutor.getCareer());
        assertNull(tutor.getRejectReason());
        assertNull(tutor.getApprovedAt());
        verify(careerFileRepository).deleteAll(List.of(remove));
        verify(careerFileRepository).save(argThat(file -> file.getTutor() == tutor && file.getFileName().endsWith("new.pdf")));
        verify(tutorRepository).updateAppliedAt(eq(12), any(LocalDateTime.class));
    }

    @Test
    void 다른_신청서의_자료를_남기는_요청은_거부한다() {
        Tutor tutor = rejectedTutor();
        when(careerFileRepository.findByTutorOrderByFileIdAsc(tutor)).thenReturn(List.of());

        assertThrows(InvalidStateException.class, () -> service.reapply("경력", List.of(99), List.of()));

        verify(fileStorageService, never()).storeFiles(any(), any());
        verify(tutorRepository, never()).updateAppliedAt(any(), any());
        assertEquals(TutorApprovalStatus.REJECTED, tutor.getApprovalStatus());
    }

    @Test
    void 허용되지_않은_형식의_자료는_저장하지_않는다() {
        Tutor tutor = rejectedTutor();
        when(careerFileRepository.findByTutorOrderByFileIdAsc(tutor)).thenReturn(List.of());
        MockMultipartFile invalid = new MockMultipartFile("documentFiles", "document.exe", "application/pdf", new byte[]{1});

        assertThrows(InvalidStateException.class, () -> service.reapply("경력", List.of(), List.of(invalid)));

        verify(fileStorageService, never()).storeFiles(any(), any());
        assertEquals(TutorApprovalStatus.REJECTED, tutor.getApprovalStatus());
    }

    @Test
    void 파일명과_타입만_위조한_자료는_저장하지_않는다() {
        Tutor tutor = rejectedTutor();
        when(careerFileRepository.findByTutorOrderByFileIdAsc(tutor)).thenReturn(List.of());
        List<MockMultipartFile> invalidFiles = List.of(
                new MockMultipartFile("documentFiles", "fake.pdf", "application/pdf", new byte[]{1, 2, 3}),
                new MockMultipartFile("documentFiles", "fake.jpg", "image/jpeg", new byte[]{1, 2, 3}),
                new MockMultipartFile("documentFiles", "fake.png", "image/png", new byte[]{1, 2, 3}),
                new MockMultipartFile("documentFiles", "header-only.pdf", "application/pdf",
                        "%PDF-1.4\ninvalid".getBytes(StandardCharsets.US_ASCII)));

        for (MockMultipartFile invalid : invalidFiles) {
            assertThrows(InvalidStateException.class,
                    () -> service.reapply("경력", List.of(), List.of(invalid)));
        }

        verify(fileStorageService, never()).storeFiles(any(), any());
        assertEquals(TutorApprovalStatus.REJECTED, tutor.getApprovalStatus());
    }

    @Test
    void 실제_JPEG와_PNG_파일은_저장한다() throws IOException {
        Tutor tutor = rejectedTutor();
        when(careerFileRepository.findByTutorOrderByFileIdAsc(tutor)).thenReturn(List.of());
        MockMultipartFile jpeg = imageFile("photo.jpg", "image/jpeg", "jpeg");
        MockMultipartFile png = imageFile("certificate.png", "image/png", "png");
        when(fileStorageService.storeFiles(List.of(jpeg, png), "private/tutor"))
                .thenReturn(List.of("/upload/photo.jpg", "/upload/certificate.png"));
        when(tutorRepository.updateAppliedAt(eq(12), any(LocalDateTime.class))).thenReturn(1);

        service.reapply("경력", List.of(), List.of(jpeg, png));

        verify(careerFileRepository).save(argThat(file -> file.getFileName().equals("photo.jpg")));
        verify(careerFileRepository).save(argThat(file -> file.getFileName().equals("certificate.png")));
    }

    private MockMultipartFile imageFile(String name, String mime, String format) throws IOException {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(1, 1, BufferedImage.TYPE_INT_RGB), format, output);
        return new MockMultipartFile("documentFiles", name, mime, output.toByteArray());
    }

    @Test
    void 승인_대기_신청은_다시_제출할_수_없다() {
        Tutor tutor = rejectedTutor();
        tutor.setApprovalStatus(TutorApprovalStatus.PENDING);

        assertThrows(InvalidStateException.class, () -> service.reapply("경력", List.of(), List.of()));

        verify(careerFileRepository, never()).findByTutorOrderByFileIdAsc(any());
    }
}
