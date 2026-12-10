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
import com.greenproject.classway.event.ClassContentCreatedEvent;
import org.springframework.context.ApplicationEventPublisher;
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
import com.greenproject.classway.dto.StudyLectureSaveRequest;
import com.greenproject.classway.entity.ClassChapterId;
import com.greenproject.classway.repository.ClassImageFileRepository;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.safety.Safelist;
import java.net.URI;
import java.net.URISyntaxException;
import java.util.HashSet;
import java.util.Set;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import com.greenproject.classway.dto.StudyPostFileDownload;
import com.greenproject.classway.dto.StudyPostResponse;
import com.greenproject.classway.dto.StudyPostSaveRequest;
import com.greenproject.classway.entity.StudyPostFile;
import com.greenproject.classway.service.file.FileStorageService;
import org.springframework.core.io.Resource;
import org.springframework.http.MediaType;
import org.springframework.web.multipart.MultipartFile;
import com.greenproject.classway.dto.ClassQnaCreateRequest;
import com.greenproject.classway.dto.ClassQnaListResponse;
import com.greenproject.classway.entity.ClassQna;
import com.greenproject.classway.global.AlarmType;
import com.greenproject.classway.repository.ClassQnaRepository;
import org.springframework.data.domain.Page;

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
    private final ClassImageFileRepository classImageFileRepository;
    private final ClassScheduleRepository classScheduleRepository;
    private final StudyPostFileRepository studyPostFileRepository;
    private final FileStorageService fileStorageService;
    private final ClassQnaRepository classQnaRepository;
    private final AlarmService alarmService;
    private final ApplicationEventPublisher eventPublisher;

    // 수업이 끝난(COMPLETED) 수강생도 공지와 자료는 계속 볼 수 있게 함
    private static final List<ReservationStatus> STUDY_STATUSES =
            List.of(ReservationStatus.RESERVED, ReservationStatus.COMPLETED);

    // 취소(CANCELED), 끝난(DONE) 회차는 강사 상단 날짜에서 뺌
    private static final List<ScheduleStatus> LIVE_SCHEDULE_STATUSES =
            List.of(ScheduleStatus.OPEN, ScheduleStatus.FULL);

    private static final List<String> YOUTUBE_HOSTS = List.of("youtube.com", "www.youtube.com", "m.youtube.com");
    private static final List<String> VIMEO_HOSTS = List.of("vimeo.com", "www.vimeo.com");
    private static final String VIDEO_URL_MESSAGE = "올바른 영상 주소가 아닙니다. YouTube, Vimeo 주소만 등록할 수 있습니다.";
    private static final int MAX_POST_FILE_COUNT = 3;
    private static final long MAX_POST_FILE_SIZE = 10 * 1024 * 1024;
    private static final int MAX_FILE_NAME_LENGTH = 100; // file_url(255자)에 UUID와 폴더 경로가 같이 들어감
    private static final List<String> POST_FILE_EXTENSIONS =        // html, svg처럼 브라우저에서 실행될 수 있는 형식은 받지 않음
            List.of("pdf", "jpg", "jpeg", "png", "zip", "pptx", "docx", "xlsx", "hwp", "txt");
    private static final int MAX_LECTURE_QNA_PAGE_SIZE = 20;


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

        Lecture lecture = findClassLecture(classId, lectureId);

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
                .chapterId(lecture.getChapterId())
                .classId(clazz.getClassId())
                .classTitle(clazz.getTitle())
                .chapterTitle(chapterTitle)
                .lectureId(lecture.getLectureId())
                .title(lecture.getTitle())
                .tutorNickname(clazz.getTutor().getUser().getNickname())
                .durationMinutes(toMinutes(lecture.getDurationSec()))
                .durationSec(lecture.getDurationSec())
                .videoUrl(lecture.getVideoUrl())
                .content(lecture.getContent())
                .isTutor(isClassTutor(clazz, loginUser))
                .prevLecture(prevLecture)
                .nextLecture(nextLecture)
                .chapters(chapterInfos)
                .build();
    }

    @Transactional(readOnly = true)
    public ClassQnaListResponse getLectureQnas(Integer classId, Integer lectureId, int page, int size) {
        User loginUser = getLoginUser();
        ClassEntity clazz = findClass(classId);
        checkStudyAccess(clazz, loginUser);

        // 다른 클래스 강의 번호로 그 강의 질문을 보지 못하게 이 클래스 강의인지 확인
        findClassLecture(classId, lectureId);

        int safePage = Math.max(page, 0);
        int safeSize = Math.min(Math.max(size, 1), MAX_LECTURE_QNA_PAGE_SIZE);
        Page<ClassQna> qnaPage = classQnaRepository.findLectureQnaList(lectureId, PageRequest.of(safePage, safeSize));

        // 강의 질문은 비밀글이 없어서 모두 볼 수 있음
        List<ClassQnaListResponse.QnaItem> items = new ArrayList<>();
        for (ClassQna qna : qnaPage.getContent()) {
            items.add(ClassQnaListResponse.QnaItem.builder()
                    .qnaId(qna.getQnaId())
                    .writerNickname(qna.getUser().getNickname())
                    .isSecret(false)
                    .isAnswered(qna.getAnswer() != null)
                    .canView(true)
                    .question(qna.getQuestion())
                    .answer(qna.getAnswer())
                    .answeredAt(qna.getAnsweredAt())
                    .createdAt(qna.getCreatedAt())
                    .build());
        }

        return ClassQnaListResponse.builder()
                .qnas(items)
                .totalCount(qnaPage.getTotalElements())
                .hasNext(qnaPage.hasNext())
                .build();
    }

    @Transactional
    public Integer createLectureQna(Integer classId, Integer lectureId, ClassQnaCreateRequest request) {
        User loginUser = getLoginUser();
        ClassEntity clazz = findClass(classId);
        checkStudyAccess(clazz, loginUser);

        // 강사가 자기에게 질문하고 자기 알림을 받는 일 막기 (관리자도 수강생이 아님)
        if (isClassTutor(clazz, loginUser) || loginUser.getRole() == UserRole.ADMIN) {
            throw new AuthorizationFailureException("수강생만 강의 질문을 등록할 수 있습니다.");
        }

        // 강의 질문은 같은 강의 수강생 모두에게 공개라서, 비밀글 요청을 공개로 몰래 바꾸지 않고 거절
        if (Boolean.TRUE.equals(request.getIsSecret())) {
            throw new InvalidStateException("강의 질문은 비밀글로 등록할 수 없습니다.");
        }

        Lecture lecture = findClassLecture(classId, lectureId);

        ClassQna qna = new ClassQna();
        qna.setClazz(clazz);
        qna.setLecture(lecture);
        qna.setUser(loginUser);
        qna.setQuestion(request.getQuestion().trim());
        qna.setIsSecret(false);
        classQnaRepository.save(qna);

        // 같은 트랜잭션이라 질문 저장이 실패하면 알림도 같이 취소됨
        alarmService.send(clazz.getTutor().getUser(), AlarmType.QNA,
                "[" + clazz.getTitle() + "] 새 강의 질문이 등록되었습니다.",
                "/study/" + classId + "/" + lectureId);

        return qna.getQnaId();
    }

    @Transactional
    public void updateLecture(Integer classId, Integer lectureId, StudyLectureSaveRequest request) {
        checkLectureManage(classId);
        Lecture lecture = findClassLecture(classId, lectureId);
        String safeContent = validateLectureRequest(classId, request);

        if (!lecture.getChapterId().equals(request.getChapterId())) {
            // 챕터를 바꾸기 전에 순서를 구해야 함 (바꾼 뒤 조회하면 이 강의의 예전 순서까지 최댓값에 섞임)
            int lastOrder = lectureRepository.findMaxSortOrder(classId, request.getChapterId());
            lecture.setChapterId(request.getChapterId());
            lecture.setSortOrder(lastOrder + 1);
        }
        // 커리큘럼에서 만든 강의는 영상 주소가 비어 있어서, 비어 있었다면 이번이 첫 등록
        boolean firstContent = lecture.getVideoUrl() == null;
        applyLectureRequest(lecture, request, safeContent);

        if (firstContent) {
            sendClassContentAlarm(findClass(classId), "새 강의가 등록되었습니다.",
                    "/study/" + classId + "/" + lectureId);
        }
    }

    @Transactional
    public void deleteLectures(Integer classId, List<Integer> lectureIds) {
        checkLectureManage(classId);
        if (lectureIds == null || lectureIds.isEmpty()) {
            throw new InvalidStateException("삭제할 강의를 선택해주세요.");
        }
        // 같은 번호가 두 번 오면 아래 개수 비교가 틀어져서 하나로 합침
        List<Integer> uniqueIds = new ArrayList<>(new HashSet<>(lectureIds));

        // 다른 클래스 강의 번호가 하나라도 섞이면 아무것도 지우지 않음
        if (lectureRepository.countClassLectures(classId, uniqueIds) != uniqueIds.size()) {
            throw new ResourceNotFoundException("존재하지 않는 강의입니다.");
        }
        // 이미지 행이 강의를 가리키고 있어서 먼저 지워야 강의가 지워짐
        classImageFileRepository.deleteByLectureIdIn(uniqueIds);
        lectureRepository.deleteByClassIdAndLectureIdIn(classId, uniqueIds);
    }

    @Transactional
    public StudyPostResponse getPost(Integer classId, Integer postId) {
        User loginUser = getLoginUser();
        ClassEntity clazz = findClass(classId);

        // 게시물을 찾기 전에 막아야 미구매자가 게시물 번호로 존재 여부를 알 수 없음
        checkStudyAccess(clazz, loginUser);

        StudyPost post = findClassPost(classId, postId);
        boolean isTutor = isClassTutor(clazz, loginUser);
        // 조회수는 수강생이 읽은 횟수만 셈 (강사가 등록 직후 자기 글로 이동해도 올라가지 않게)
        if (!isTutor && loginUser.getRole() != UserRole.ADMIN) {
            // 읽은 직후 강사가 지웠으면 0줄이 바뀜: 지워진 글을 보여주지 않음
            if (studyPostRepository.increaseViewCount(postId) == 0) {
                throw new ResourceNotFoundException("존재하지 않는 게시물입니다.");
            }
        }

        List<StudyPostResponse.FileInfo> fileInfos = new ArrayList<>();
        for (StudyPostFile file : studyPostFileRepository.findPostFiles(postId, FileStatus.ACTIVE)) {
            fileInfos.add(StudyPostResponse.FileInfo.builder()
                    .fileId(file.getFileId())
                    .fileName(file.getFileName())
                    .build());
        }

        return StudyPostResponse.builder()
                .classId(clazz.getClassId())
                .classTitle(clazz.getTitle())
                .postId(post.getPostId())
                .type(post.getType().name())
                .isPinned(post.getIsPinned())
                .title(post.getTitle())
                .content(post.getContent())
                .tutorNickname(clazz.getTutor().getUser().getNickname())
                .createdAt(post.getCreatedAt())
                .updatedAt(post.getUpdatedAt())
                .viewCount(studyPostRepository.findViewCount(postId))
                .isTutor(isTutor)
                .files(fileInfos)
                .build();
    }

    @Transactional
    public Integer createPost(Integer classId, StudyPostSaveRequest request) {
        User loginUser = getLoginUser();
        ClassEntity clazz = findClass(classId);
        checkPostManage(clazz, loginUser);

        String safeContent = cleanContent(request.getContent());
        List<MultipartFile> files = getValidFiles(request.getFiles());
        if (files.size() > MAX_POST_FILE_COUNT) {
            throw new InvalidStateException("파일은 최대 3개까지 첨부할 수 있습니다.");
        }

        StudyPost post = new StudyPost();
        post.setClazz(clazz);
        post.setUser(loginUser);
        applyPostRequest(post, request, safeContent);
        studyPostRepository.save(post);

        savePostFiles(post, files);

        String postName = post.getType() == StudyPostType.NOTICE ? "공지" : "자료";
        sendClassContentAlarm(clazz, "새 " + postName + "가 등록되었습니다.",
                "/study/" + classId + "/notice/" + post.getPostId());
        return post.getPostId();
    }

    @Transactional
    public void updatePost(Integer classId, Integer postId, StudyPostSaveRequest request) {
        User loginUser = getLoginUserForUpdate();
        ClassEntity clazz = findClass(classId);
        checkPostManage(clazz, loginUser);
        StudyPost post = findClassPost(classId, postId);

        String safeContent = cleanContent(request.getContent());
        List<MultipartFile> newFiles = getValidFiles(request.getFiles());

        List<Integer> deleteFileIds = new ArrayList<>();
        if (request.getDeleteFileIds() != null) {
            // 같은 번호가 두 번 오면 아래 개수 비교가 틀어져서 하나로 합침
            deleteFileIds = new ArrayList<>(new HashSet<>(request.getDeleteFileIds()));
        }

        List<StudyPostFile> activeFiles = studyPostFileRepository.findPostFiles(postId, FileStatus.ACTIVE);
        int matchedCount = 0;
        for (StudyPostFile file : activeFiles) {
            if (deleteFileIds.contains(file.getFileId())) {
                matchedCount++;
            }
        }
        // 다른 게시물 파일 번호가 하나라도 섞이면 아무것도 지우지 않음
        if (matchedCount != deleteFileIds.size()) {
            throw new ResourceNotFoundException("존재하지 않는 파일입니다.");
        }
        if (activeFiles.size() - deleteFileIds.size() + newFiles.size() > MAX_POST_FILE_COUNT) {
            throw new InvalidStateException("파일은 최대 3개까지 첨부할 수 있습니다.");
        }

        if (!deleteFileIds.isEmpty()) {
            studyPostFileRepository.deletePostFiles(postId, deleteFileIds);
        }
        applyPostRequest(post, request, safeContent);
        // DB 칸에 ON UPDATE가 없어서 직접 넣음
        post.setUpdatedAt(LocalDateTime.now());
        savePostFiles(post, newFiles);
    }

    @Transactional
    public void deletePosts(Integer classId, List<Integer> postIds) {
        User loginUser = getLoginUserForUpdate();
        ClassEntity clazz = findClass(classId);
        checkPostManage(clazz, loginUser);
        if (postIds == null || postIds.isEmpty()) {
            throw new InvalidStateException("삭제할 게시물을 선택해주세요.");
        }
        // 같은 번호가 두 번 오면 아래 개수 비교가 틀어져서 하나로 합침
        List<Integer> uniqueIds = new ArrayList<>(new HashSet<>(postIds));

        // 다른 클래스 게시물 번호가 하나라도 섞이면 아무것도 지우지 않음
        if (studyPostRepository.countClassPosts(classId, uniqueIds) != uniqueIds.size()) {
            throw new ResourceNotFoundException("존재하지 않는 게시물입니다.");
        }
        // 첨부 행이 게시물을 가리키고 있어서 먼저 지워야 게시물이 지워짐 (디스크 파일은 남음)
        studyPostFileRepository.deleteByPostIdIn(uniqueIds);
        studyPostRepository.deleteClassPosts(classId, uniqueIds);
    }

    @Transactional(readOnly = true)
    public StudyPostFileDownload getPostFile(Integer classId, Integer postId, Integer fileId) {
        User loginUser = getLoginUser();
        ClassEntity clazz = findClass(classId);
        checkStudyAccess(clazz, loginUser);

        StudyPostFile file = studyPostFileRepository.findDownloadFile(classId, postId, fileId, FileStatus.ACTIVE)
                .orElseThrow(() -> new ResourceNotFoundException("존재하지 않는 파일입니다."));
        Resource resource = fileStorageService.loadFile(file.getFileUrl());
        // 항상 내려받기만 해서 형식을 따로 판별하지 않음
        return new StudyPostFileDownload(resource, MediaType.APPLICATION_OCTET_STREAM_VALUE, file.getFileName());
    }

    // 강사가 채운 컨텐츠를 관리자에게 검토 요청 (DRAFT -> PENDING)
    @Transactional
    public void requestApproval(Integer classId) {
        User loginUser = getLoginUser();
        ClassEntity clazz = findClass(classId);

        if (!isClassTutor(clazz, loginUser)) {
            throw new AuthorizationFailureException("클래스를 만든 강사만 승인 요청할 수 있습니다.");
        }
        // 상태 칸만 바꿈: 엔티티로 저장하면 그사이 수정된 제목, 가격 같은 다른 칸까지 예전 값으로 덮어씀
        int changed = classEntityRepository.changeStatus(classId, ClassStatus.DRAFT, ClassStatus.PENDING);
        if (changed == 0) {
            throw new InvalidStateException("임시 저장 상태의 클래스만 승인 요청할 수 있습니다.");
        }
    }

    private User getLoginUser() {
        String loginEmail = SecurityContextHolder.getContext().getAuthentication().getName();
        return userRepository.findByEmail(loginEmail)
                .orElseThrow(() -> new UnauthenticatedException("로그인이 필요합니다."));
    }

    // 확인 후 저장하는 수정 API용: 같은 회원 요청을 줄 세움 (트랜잭션의 첫 쿼리여야 앞 요청 결과가 보임)
    private User getLoginUserForUpdate() {
        String loginEmail = SecurityContextHolder.getContext().getAuthentication().getName();
        return userRepository.findByEmailForUpdate(loginEmail)
                .orElseThrow(() -> new UnauthenticatedException("로그인이 필요합니다."));
    }

    // 공개 상태는 따지지 않음: 비공개로 바뀐 뒤에도 산 사람과 강사는 들어와야 함
    private ClassEntity findClass(Integer classId) {
        return classEntityRepository.findById(classId)
                .orElseThrow(() -> new ResourceNotFoundException("존재하지 않는 강의입니다."));
    }

    // 강의 번호만으로 찾으면 다른 클래스 강의가 열려서 클래스 번호도 같이 확인
    private Lecture findClassLecture(Integer classId, Integer lectureId) {
        return lectureRepository.findClassLecture(classId, lectureId)
                .orElseThrow(() -> new ResourceNotFoundException("존재하지 않는 강의입니다."));
    }

    private void sendClassContentAlarm(ClassEntity clazz, String message, String linkUrl) {
        List<Integer> receiverIds = reservationRepository.findClassContentAlarmUserIds(clazz.getClassId(), STUDY_STATUSES);
        if (receiverIds.isEmpty()) {
            return;
        }
        // 클래스명이 길어 100자에서 잘려도 알림 종류는 남도록 문구를 앞에 둠
        String title = message + " [" + clazz.getTitle() + "]";
        eventPublisher.publishEvent(new ClassContentCreatedEvent(clazz.getClassId(), receiverIds, title, linkUrl));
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

    // 강의 등록, 수정, 삭제는 클래스를 만든 강사만
    private void checkLectureManage(Integer classId) {
        User loginUser = getLoginUserForUpdate();
        ClassEntity clazz = findClass(classId);

        if (!isClassTutor(clazz, loginUser)) {
            throw new AuthorizationFailureException("클래스를 만든 강사만 강의를 관리할 수 있습니다.");
        }
        if (clazz.getClassType() != ClassType.ONLINE) {
            throw new InvalidStateException("온라인 클래스만 강의를 등록할 수 있습니다.");
        }
        if (clazz.getStatus() == ClassStatus.PENDING) {
            throw new InvalidStateException("관리자 검토 대기 상태의 클래스는 수정할 수 없습니다.");
        }
        if (clazz.getStatus() == ClassStatus.STOPPED) {
            throw new AuthorizationFailureException("판매 중지 상태의 클래스는 수정할 수 없습니다.");
        }
    }

    // 등록, 수정 공통 검사. 정화한 본문을 돌려줌
    private String validateLectureRequest(Integer classId, StudyLectureSaveRequest request) {
        if (!isAllowedVideoUrl(request.getVideoUrl())) {
            throw new InvalidStateException(VIDEO_URL_MESSAGE);
        }
        // 챕터 번호는 클래스마다 1부터라 클래스 번호와 같이 찾아야 다른 클래스 챕터에 붙지 않음
        if (!classChapterRepository.existsById(new ClassChapterId(classId, request.getChapterId()))) {
            throw new ResourceNotFoundException("존재하지 않는 챕터입니다.");
        }
        return cleanContent(request.getContent());
    }

    // 화면 DOMPurify만 믿지 않고 저장 전에 script 같은 위험한 태그를 지움 (s, hr은 Tiptap 취소선, 구분선이라 추가)
    private String cleanContent(String content) {
        String safeContent = Jsoup.clean(content, "", Safelist.relaxed().addTags("s", "hr"),
                new Document.OutputSettings().prettyPrint(false));
        if (Jsoup.parse(safeContent).text().isBlank()) {
            throw new InvalidStateException("내용을 입력해주세요.");
        }
        return safeContent;
    }

    // 게시물은 클래스 종류, 상태를 따지지 않음: 판매 중지 뒤에도 수강생에게 공지가 필요함
    private void checkPostManage(ClassEntity clazz, User loginUser) {
        if (!isClassTutor(clazz, loginUser)) {
            throw new AuthorizationFailureException("클래스를 만든 강사만 게시물을 관리할 수 있습니다.");
        }
    }

    private StudyPost findClassPost(Integer classId, Integer postId) {
        return studyPostRepository.findClassPost(classId, postId)
                .orElseThrow(() -> new ResourceNotFoundException("존재하지 않는 게시물입니다."));
    }

    private void applyPostRequest(StudyPost post, StudyPostSaveRequest request, String safeContent) {
        post.setType(request.getType());
        post.setTitle(request.getTitle().trim());
        post.setContent(safeContent);
        // 고정은 공지 안에서 순서를 정하는 기능이라 자료는 항상 풀고, 공지는 값을 보냈을 때만 바꿈 (안 보내면 기존 고정 유지)
        if (request.getType() != StudyPostType.NOTICE) {
            post.setIsPinned(false);
        } else if (request.getIsPinned() != null) {
            post.setIsPinned(request.getIsPinned());
        }
    }

    private List<MultipartFile> getValidFiles(List<MultipartFile> files) {
        List<MultipartFile> result = new ArrayList<>();
        if (files == null) {
            return result;
        }

        for (MultipartFile file : files) {
            if (file.isEmpty()) continue;

            String name = file.getOriginalFilename();
            // 저장 코드가 원래 이름을 경로에 붙이므로 폴더를 벗어나는 이름(../)을 막음
            if (name == null || name.length() > MAX_FILE_NAME_LENGTH
                    || name.contains("/") || name.contains("\\") || name.contains("..")) {
                throw new InvalidStateException("파일 이름이 올바르지 않습니다.");
            }

            String extension = name.substring(name.lastIndexOf('.') + 1).toLowerCase(Locale.ROOT);
            if (!POST_FILE_EXTENSIONS.contains(extension)) {
                throw new InvalidStateException("PDF, 이미지(JPG, PNG), ZIP, 문서(PPTX, DOCX, XLSX, HWP, TXT) 파일만 첨부할 수 있습니다.");
            }
            if (file.getSize() > MAX_POST_FILE_SIZE) {
                throw new InvalidStateException("파일은 10MB까지 첨부할 수 있습니다.");
            }
            result.add(file);
        }
        return result;
    }

    // DB 저장이 실패해도 이미 저장된 파일은 폴더에 남음
    private void savePostFiles(StudyPost post, List<MultipartFile> files) {
        List<String> paths = fileStorageService.storeFiles(files, "private/study");
        for (int i = 0; i < files.size(); i++) {
            StudyPostFile postFile = new StudyPostFile();
            postFile.setPost(post);
            postFile.setFileName(files.get(i).getOriginalFilename());
            postFile.setFileUrl(paths.get(i));
            postFile.setStatus(FileStatus.ACTIVE);
            studyPostFileRepository.save(postFile);
        }
    }

    private void applyLectureRequest(Lecture lecture, StudyLectureSaveRequest request, String safeContent) {
        lecture.setTitle(request.getTitle().trim());
        lecture.setVideoUrl(request.getVideoUrl().trim());
        lecture.setDurationSec(request.getDurationSec());
        lecture.setContent(safeContent);
    }

    // 프론트 toEmbedUrl과 같은 규칙 (서버는 통과시켰는데 화면에서 영상이 안 나오는 일을 막음), 테스트에서 부르려고 static
    static boolean isAllowedVideoUrl(String videoUrl) {
        URI uri;
        try {
            uri = new URI(videoUrl.trim());
        } catch (URISyntaxException e) {
            return false;
        }
        String scheme = uri.getScheme();
        String host = uri.getHost();
        String path = uri.getPath();
        if (scheme == null || host == null || path == null || !path.startsWith("/")) {
            return false;
        }
        if (!scheme.equalsIgnoreCase("https") && !scheme.equalsIgnoreCase("http")) {
            return false;
        }
        // 브라우저는 사이트 이름을 소문자로 바꿔서 비교하므로 맞춰 줌
        host = host.toLowerCase();

        if (YOUTUBE_HOSTS.contains(host) && path.equals("/watch")) {
            return isYoutubeId(findQueryValue(uri.getRawQuery(), "v"));
        }
        if (host.equals("youtu.be")) {
            return isYoutubeId(path.substring(1));
        }
        if (VIMEO_HOSTS.contains(host)) {
            // 일부 공개 영상은 /ID/해시 또는 ?h=해시 (프론트 toEmbedUrl과 같은 규칙)
            String hash = findQueryValue(uri.getRawQuery(), "h");
            if (hash != null && !hash.matches("[A-Za-z0-9]+")) {
                return false;
            }
            return path.matches("/\\d+(/[A-Za-z0-9]+)?");
        }
        return false;
    }

    private static boolean isYoutubeId(String id) {
        return id != null && id.matches("[A-Za-z0-9_-]{11}");
    }

    // 주소 뒤 ?a=1&v=abc 에서 이름이 같은 첫 값을 꺼냄 (없으면 null)
    private static String findQueryValue(String query, String name) {
        if (query == null) {
            return null;
        }
        for (String pair : query.split("&")) {
            if (pair.startsWith(name + "=")) {
                return pair.substring(name.length() + 1);
            }
        }
        return null;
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
                    .isPinned(post.getIsPinned())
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