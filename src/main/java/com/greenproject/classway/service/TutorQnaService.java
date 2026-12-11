package com.greenproject.classway.service;

import com.greenproject.classway.dto.TutorQnaPageResponse;
import com.greenproject.classway.entity.ClassQna;
import com.greenproject.classway.entity.Tutor;
import com.greenproject.classway.exceptions.InvalidStateException;
import com.greenproject.classway.exceptions.ResourceConflictException;
import com.greenproject.classway.exceptions.ResourceNotFoundException;
import com.greenproject.classway.global.AlarmType;
import com.greenproject.classway.repository.ClassQnaRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;

@Service
@RequiredArgsConstructor
public class TutorQnaService {
    private static final int MAX_PAGE_SIZE = 20;

    private final TutorProfileService tutorProfileService;
    private final ClassQnaRepository classQnaRepository;
    private final AlarmService alarmService;

    @Transactional(readOnly = true)
    public TutorQnaPageResponse getQnas(String status, String type, int page, int size) {
        Tutor tutor = tutorProfileService.approvedTutor();
        Boolean answered = switch (status) {
            case "ALL" -> null;
            case "WAITING" -> false;
            case "ANSWERED" -> true;
            default -> throw new InvalidStateException("올바르지 않은 답변 상태입니다.");
        };
        Boolean lectureOnly = switch (type) {
            case "ALL" -> null;
            case "CLASS" -> false;
            case "LECTURE" -> true;
            default -> throw new InvalidStateException("올바르지 않은 문의 유형입니다.");
        };
        Page<ClassQna> qnaPage = classQnaRepository.findTutorQnas(tutor.getTutorId(), answered,
                lectureOnly, PageRequest.of(Math.max(page, 0), Math.min(Math.max(size, 1), MAX_PAGE_SIZE)));
        Page<TutorQnaPageResponse.QnaItem> items = qnaPage.map(qna -> new TutorQnaPageResponse.QnaItem(
                qna.getQnaId(), qna.getClazz().getClassId(), qna.getClazz().getTitle(),
                qna.getLecture() == null ? null : qna.getLecture().getLectureId(),
                qna.getLecture() == null ? null : qna.getLecture().getTitle(),
                qna.getUser().getNickname(), Boolean.TRUE.equals(qna.getIsSecret()),
                qna.getQuestion(), qna.getAnswer(), qna.getCreatedAt(), qna.getAnsweredAt()));
        long classWaiting = classQnaRepository.countTutorWaitingQnas(tutor.getTutorId(), false);
        long lectureWaiting = classQnaRepository.countTutorWaitingQnas(tutor.getTutorId(), true);
        return new TutorQnaPageResponse(classWaiting + lectureWaiting, classWaiting, lectureWaiting, items);
    }

    @Transactional
    public void createAnswer(Integer qnaId, String answer) {
        saveAnswer(qnaId, answer, false);
    }

    @Transactional
    public void updateAnswer(Integer qnaId, String answer) {
        saveAnswer(qnaId, answer, true);
    }

    private void saveAnswer(Integer qnaId, String answer, boolean update) {
        Tutor tutor = tutorProfileService.approvedTutor();
        ClassQna qna = classQnaRepository.findTutorQnaForUpdate(qnaId, tutor.getTutorId())
                .orElseThrow(() -> new ResourceNotFoundException("존재하지 않는 문의입니다."));
        if (update && qna.getAnswer() == null) {
            throw new InvalidStateException("아직 답변이 등록되지 않은 문의입니다.");
        }
        if (!update && qna.getAnswer() != null) {
            throw new ResourceConflictException("이미 답변이 등록된 문의입니다.");
        }
        if (answer == null || answer.isBlank()) {
            throw new InvalidStateException("답변 내용을 입력해주세요.");
        }
        String trimmedAnswer = answer.trim();
        qna.setAnswer(trimmedAnswer);
        qna.setAnsweredBy(tutor.getUser());
        qna.setAnsweredAt(LocalDateTime.now());

        if (!update && Boolean.TRUE.equals(qna.getUser().getQnaAlarm())) {
            String title = qna.getLecture() == null ? "클래스 Q&A에 답변이 등록되었습니다." : "강의 질문에 답변이 등록되었습니다.";
            String linkUrl = qna.getLecture() == null
                    ? "/classes/" + qna.getClazz().getClassId()
                    : "/study/" + qna.getClazz().getClassId() + "/" + qna.getLecture().getLectureId();
            alarmService.send(qna.getUser(), AlarmType.QNA, title, linkUrl);
        }
    }
}
