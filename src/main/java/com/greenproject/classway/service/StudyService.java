package com.greenproject.classway.service;

import com.greenproject.classway.dto.StudyDashboardResponse;
import com.greenproject.classway.dto.StudyLectureResponse;
import com.greenproject.classway.entity.ClassChapter;
import com.greenproject.classway.entity.ClassEntity;
import com.greenproject.classway.entity.Lecture;
import com.greenproject.classway.entity.StudyPost;
import com.greenproject.classway.entity.User;
import com.greenproject.classway.exceptions.AuthorizationFailureException;
import com.greenproject.classway.exceptions.ResourceNotFoundException;
import com.greenproject.classway.exceptions.UnauthenticatedException;
import com.greenproject.classway.global.ClassType;
import com.greenproject.classway.global.ReservationStatus;
import com.greenproject.classway.global.StudyPostType;
import com.greenproject.classway.global.UserRole;
import com.greenproject.classway.repository.ClassChapterRepository;
import com.greenproject.classway.repository.ClassEntityRepository;
import com.greenproject.classway.repository.LectureRepository;
import com.greenproject.classway.repository.ReservationRepository;
import com.greenproject.classway.repository.StudyPostRepository;
import com.greenproject.classway.repository.UserRepository;
import lombok.AllArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.security.core.context.SecurityContextHolder;
import com.greenproject.classway.entity.ClassSchedule;
import com.greenproject.classway.exceptions.InvalidStateException;
import com.greenproject.classway.global.ClassStatus;
import com.greenproject.classway.global.FileStatus;
import com.greenproject.classway.global.ScheduleStatus;
import com.greenproject.classway.repository.ClassScheduleRepository;
import com.greenproject.classway.repository.StudyPostFileRepository;

import java.util.HashSet;
import java.util.Set;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

// 클래스 학습 페이지 (STUDY-001 ~ 004)
@Service
@AllArgsConstructor
public class StudyService {
    private final UserRepository userRepository;
    private final ClassEntityRepository classEntityRepository;
    private final ReservationRepository reservationRepository;
    private final ClassChapterRepository classChapterRepository;
    private final LectureRepository lectureRepository;
    private final StudyPostRepository studyPostRepository;
    private final ClassScheduleRepository classScheduleRepository;
    private final StudyPostFileRepository studyPostFileRepository;

    // 수업이 끝난(COMPLETED) 수강생도 공지와 자료는 계속 볼 수 있게 함
    private static final List<ReservationStatus> STUDY_STATUSES =
            List.of(ReservationStatus.RESERVED, ReservationStatus.COMPLETED);

    // 취소(CANCELED), 끝난(DONE) 회차는 강사 상단 날짜에서 뺌
    private static final List<ScheduleStatus> LIVE_SCHEDULE_STATUSES =
            List.of(ScheduleStatus.OPEN, ScheduleStatus.FULL);


    @Transactional(readOnly = true)
    public StudyDashboardResponse getDashboard(Integer classId) {
        User loginUser = getLoginUser();

        ClassEntity clazz = findClass(classId);

        checkStudyAccess(clazz, loginUser);
        boolean isTutor = isClassTutor(clazz, loginUser);

        List<StudyDashboardResponse.ChapterInfo> chapterInfos = new ArrayList<>();
        LocalDateTime nextScheduleAt = null;
        if (clazz.getClassType() == ClassType.ONLINE) {
            chapterInfos = getChapterInfos(classId);
        } else if (isTutor) {
            nextScheduleAt = findClassNextScheduleAt(classId);
        } else {
            nextScheduleAt = findNextScheduleAt(classId, loginUser.getId());
        }

        return StudyDashboardResponse.builder()
                .classId(clazz.getClassId())
                .title(clazz.getTitle())
                .classType(clazz.getClassType().name())
                .status(clazz.getStatus().name())
                .thumbnailUrl(clazz.getThumbnailUrl())
                .tutorNickname(clazz.getTutor().getUser().getNickname())
                .address(clazz.getAddress())
                .nextScheduleAt(nextScheduleAt)
                .isTutor(isTutor)
                .chapters(chapterInfos)
                .posts(getPostInfos(classId))
                .build();
    }

    @Transactional(readOnly = true)
    public StudyLectureResponse getLecture(Integer classId, Integer lectureId) {
        User loginUser = getLoginUser();
        ClassEntity clazz = findClass(classId);

        // 강의를 찾기 전에 막아야 미구매자가 강의 번호로 존재 여부를 알 수 없음
        checkStudyAccess(clazz, loginUser);

        Lecture lecture = lectureRepository.findClassLecture(classId, lectureId)
                .orElseThrow(() -> new ResourceNotFoundException("존재하지 않는 강의입니다."));

        List<StudyDashboardResponse.ChapterInfo> chapterInfos = getChapterInfos(classId);

        // 챕터가 바뀌어도 이전/다음 강의가 이어지도록 강의를 한 줄로 모음
        List<StudyDashboardResponse.LectureInfo> allLectures = new ArrayList<>();
        int currentIndex = -1;
        String chapterTitle = null;
        for (StudyDashboardResponse.ChapterInfo chapter : chapterInfos) {
            for (StudyDashboardResponse.LectureInfo info : chapter.getLectures()) {
                if (info.getLectureId().equals(lectureId)) {
                    currentIndex = allLectures.size();
                    chapterTitle = chapter.getTitle();
                }
                allLectures.add(info);
            }
        }

        StudyDashboardResponse.LectureInfo prevLecture = null;
        StudyDashboardResponse.LectureInfo nextLecture = null;
        if (currentIndex > 0) {
            prevLecture = allLectures.get(currentIndex - 1);
        }
        if (currentIndex != -1 && currentIndex < allLectures.size() - 1) {
            nextLecture = allLectures.get(currentIndex + 1);
        }

        return StudyLectureResponse.builder()
                .classId(clazz.getClassId())
                .classTitle(clazz.getTitle())
                .chapterTitle(chapterTitle)
                .lectureId(lecture.getLectureId())
                .title(lecture.getTitle())
                .tutorNickname(clazz.getTutor().getUser().getNickname())
                .durationMinutes(toMinutes(lecture.getDurationSec()))
                .videoUrl(lecture.getVideoUrl())
                .content(lecture.getContent())
                .isTutor(isClassTutor(clazz, loginUser))
                .prevLecture(prevLecture)
                .nextLecture(nextLecture)
                .chapters(chapterInfos)
                .build();
    }

    // 강사가 채운 컨텐츠를 관리자에게 검토 요청 (DRAFT -> PENDING)
    @Transactional
    public void requestApproval(Integer classId) {
        User loginUser = getLoginUser();
        ClassEntity clazz = findClass(classId);

        if (!isClassTutor(clazz, loginUser)) {
            throw new AuthorizationFailureException("클래스를 만든 강사만 승인 요청할 수 있습니다.");
        }
        if (clazz.getStatus() != ClassStatus.DRAFT) {
            throw new InvalidStateException("임시 저장 상태의 클래스만 승인 요청할 수 있습니다.");
        }
        clazz.setStatus(ClassStatus.PENDING);
    }

    private User getLoginUser() {
        String loginEmail = SecurityContextHolder.getContext().getAuthentication().getName();
        return userRepository.findByEmail(loginEmail)
                .orElseThrow(() -> new UnauthenticatedException("로그인이 필요합니다."));
    }

    // 공개 상태는 따지지 않음: 비공개로 바뀐 뒤에도 산 사람과 강사는 들어와야 함
    private ClassEntity findClass(Integer classId) {
        return classEntityRepository.findById(classId)
                .orElseThrow(() -> new ResourceNotFoundException("존재하지 않는 강의입니다."));
    }

    // 클래스 강사, 관리자, 수강생만 통과
    private void checkStudyAccess(ClassEntity clazz, User loginUser) {
        if (isClassTutor(clazz, loginUser)) {
            return;
        }
        if (loginUser.getRole() == UserRole.ADMIN) {
            return;
        }
        long reservationCount = reservationRepository.countStudyReservation(
                loginUser.getId(), clazz.getClassId(), STUDY_STATUSES);
        if (reservationCount == 0) {
            throw new AuthorizationFailureException("수강 중인 회원만 볼 수 있습니다.");
        }
    }

    private boolean isClassTutor(ClassEntity clazz, User loginUser) {
        return clazz.getTutor().getUser().getId().equals(loginUser.getId());
    }

    private List<StudyDashboardResponse.ChapterInfo> getChapterInfos(Integer classId) {
        // 챕터, 강의를 한 번씩만 조회한 뒤 챕터별로 나눠 담기 (챕터마다 조회하면 N+1)
        List<ClassChapter> chapters = classChapterRepository.findByClazz_ClassIdOrderBySortOrderAsc(classId);
        List<Lecture> lectures = lectureRepository.findByClassIdOrderBySortOrderAsc(classId);

        List<StudyDashboardResponse.ChapterInfo> chapterInfos = new ArrayList<>();
        for (ClassChapter chapter : chapters) {
            List<StudyDashboardResponse.LectureInfo> lectureInfos = new ArrayList<>();
            for (Lecture lecture : lectures) {
                // 연관 챕터를 거치면 강의마다 챕터 조회가 생겨서 강의에 있는 번호를 바로 씀
                if (lecture.getChapterId().equals(chapter.getChapterId())) {
                    lectureInfos.add(StudyDashboardResponse.LectureInfo.builder()
                            .lectureId(lecture.getLectureId())
                            .title(lecture.getTitle())
                            .durationMinutes(toMinutes(lecture.getDurationSec()))
                            .hasContent(hasContent(lecture))
                            .build());
                }
            }
            chapterInfos.add(StudyDashboardResponse.ChapterInfo.builder()
                    .chapterId(chapter.getChapterId())
                    .title(chapter.getTitle())
                    .lectures(lectureInfos)
                    .build());
        }
        return chapterInfos;
    }

    // 커리큘럼 저장(PATCH /tutor/{classId}/chapter)은 제목과 시간만 넣어서 영상, 본문이 빈 강의가 생김
    private boolean hasContent(Lecture lecture) {
        boolean hasVideo = lecture.getVideoUrl() != null && !lecture.getVideoUrl().isBlank();
        boolean hasBody = lecture.getContent() != null && !lecture.getContent().isBlank();
        return hasVideo || hasBody;
    }

    private LocalDateTime findNextScheduleAt(Integer classId, Integer userId) {
        List<LocalDateTime> startTimes = reservationRepository.findNextScheduleStartAt(
                userId, classId, STUDY_STATUSES, LocalDateTime.now(), PageRequest.of(0, 1));
        if (startTimes.isEmpty()) {
            return null;
        }
        return startTimes.get(0);
    }

    private LocalDateTime findClassNextScheduleAt(Integer classId) {
        List<ClassSchedule> schedules = classScheduleRepository.findUpcomingSchedules(
                classId, LocalDateTime.now(), LIVE_SCHEDULE_STATUSES);
        if (schedules.isEmpty()) {
            return null;
        }
        return schedules.get(0).getStartAt();
    }

    private List<StudyDashboardResponse.PostInfo> getPostInfos(Integer classId) {
        List<StudyPost> posts = studyPostRepository.findBoardList(classId, StudyPostType.NOTICE);
        Set<Integer> postIdsWithFile = findPostIdsWithFile(posts);

        List<StudyDashboardResponse.PostInfo> postInfos = new ArrayList<>();
        for (StudyPost post : posts) {
            postInfos.add(StudyDashboardResponse.PostInfo.builder()
                    .postId(post.getPostId())
                    .type(post.getType().name())
                    .title(post.getTitle())
                    .createdAt(post.getCreatedAt())
                    .viewCount(post.getViewCount())
                    .hasAttachment(postIdsWithFile.contains(post.getPostId()))
                    .build());
        }
        return postInfos;
    }

    private Set<Integer> findPostIdsWithFile(List<StudyPost> posts) {
        // 게시물이 없으면 쿼리를 보내지 않음
        if (posts.isEmpty()) {
            return new HashSet<>();
        }
        List<Integer> postIds = new ArrayList<>();
        for (StudyPost post : posts) {
            postIds.add(post.getPostId());
        }
        return new HashSet<>(studyPostFileRepository.findPostIdsWithFile(postIds, FileStatus.ACTIVE));
    }

    private Integer toMinutes(Integer seconds) {
        if (seconds == null) {
            return 0;
        }
        return Math.round(seconds / 60.0f);
    }
}