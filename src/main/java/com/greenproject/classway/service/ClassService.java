package com.greenproject.classway.service;

import com.greenproject.classway.dto.ClassDetailResponse;
import com.greenproject.classway.entity.ClassChapter;
import com.greenproject.classway.entity.ClassEntity;
import com.greenproject.classway.entity.ClassSchedule;
import com.greenproject.classway.entity.Lecture;
import com.greenproject.classway.entity.Tutor;
import com.greenproject.classway.entity.User;
import com.greenproject.classway.exceptions.ResourceNotFoundException;
import com.greenproject.classway.global.ClassStatus;
import com.greenproject.classway.global.ClassType;
import com.greenproject.classway.global.ReservationStatus;
import com.greenproject.classway.repository.ClassChapterRepository;
import com.greenproject.classway.repository.ClassEntityRepository;
import com.greenproject.classway.repository.ClassScheduleRepository;
import com.greenproject.classway.repository.LectureRepository;
import com.greenproject.classway.repository.ReservationRepository;
import com.greenproject.classway.repository.WishRepository;
import lombok.AllArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import com.greenproject.classway.dto.ReviewListResponse;
import com.greenproject.classway.entity.Reservation;
import com.greenproject.classway.entity.Review;
import com.greenproject.classway.repository.ReviewRepository;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import com.greenproject.classway.dto.ScheduleResponse;
import com.greenproject.classway.global.ScheduleStatus;
import com.greenproject.classway.dto.ClassCardResponse;
import com.greenproject.classway.dto.ClassListResponse;
import com.greenproject.classway.entity.ClassEvent;
import com.greenproject.classway.repository.ClassEventRepository;
import com.greenproject.classway.exceptions.InvalidStateException;

import java.util.HashMap;
import java.util.Collections;
import java.util.Map;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;

// 클래스 상세 정보 (CLASS-001 ~ 003)
@Service
@AllArgsConstructor
public class ClassService {
    private final ClassEntityRepository classEntityRepository;
    private final ClassChapterRepository classChapterRepository;
    private final LectureRepository lectureRepository;
    private final ClassScheduleRepository classScheduleRepository;
    private final ReservationRepository reservationRepository;
    private final ReviewRepository reviewRepository;
    private final ClassEventRepository classEventRepository;
    private final WishRepository wishRepository;

    // 클래스 목록 한 번에 최대 몇 개까지 줄지
    private static final int MAX_CLASS_PAGE_SIZE = 20;

    // 검색어 최대 글자 수
    private static final int MAX_KEYWORD_LENGTH = 50;

    // 메인 인기 클래스 개수 (TOP 10)
    private static final int POPULAR_CLASS_COUNT = 10;

    // 메인 이벤트 클래스 최대 개수 (2줄 × 4개)
    private static final int EVENT_CLASS_COUNT = 8;

    // 수강평 한 번에 최대 몇 개까지 줄지 (size=100000 같은 요청 막기)
    private static final int MAX_REVIEW_PAGE_SIZE = 20;

    // loginEmail: 로그인한 사람의 이메일 (비로그인이면 null)
    @Transactional(readOnly = true)
    public ClassDetailResponse getClassDetail(Integer classId, String loginEmail) {

        // 1. 공개(PUBLISHED) 클래스만 보여줌
        //    작성 중 · 숨김 · 중지 클래스도 똑같이 「없음」으로 답해서, 있는지조차 알려주지 않음
        ClassEntity clazz = classEntityRepository.findByClassIdAndStatus(classId, ClassStatus.PUBLISHED)
                .orElseThrow(() -> new ResourceNotFoundException("존재하지 않는 강의입니다."));

        // 2. 커리큘럼: 챕터 목록 + 강의 전체를 한 번씩만 조회한 뒤, 챕터별로 나눠 담기
        List<ClassChapter> chapters = classChapterRepository.findByClazz_ClassIdOrderBySortOrderAsc(classId);
        List<Lecture> lectures = lectureRepository.findByClassIdOrderBySortOrderAsc(classId);

        List<ClassDetailResponse.ChapterInfo> chapterInfos = new ArrayList<>();
        for (ClassChapter chapter : chapters) {
            List<ClassDetailResponse.LectureInfo> lectureInfos = new ArrayList<>();
            for (Lecture lecture : lectures) {
                // 이 챕터에 속한 강의만 담기
                if (lecture.getChapter().getChapterId().equals(chapter.getChapterId())) {
                    lectureInfos.add(ClassDetailResponse.LectureInfo.builder()
                            .lectureId(lecture.getLectureId())
                            .title(lecture.getTitle())
                            .durationMinutes(toMinutes(lecture.getDurationSec()))
                            // 영상 주소(videoUrl)는 결제 전이라 담지 않음
                            .build());
                }
            }
            chapterInfos.add(ClassDetailResponse.ChapterInfo.builder()
                    .chapterId(chapter.getChapterId())
                    .title(chapter.getTitle())
                    .lectures(lectureInfos)
                    .build());
        }

        // 3. 총 강의 시간 (초 → 분)
        int totalSeconds = 0;
        for (Lecture lecture : lectures) {
            if (lecture.getDurationSec() != null) {
                totalSeconds += lecture.getDurationSec();
            }
        }

        // 4. 할인율 % (소수점 버림) — 할인가가 없거나 정가보다 크면 0
        Integer price = clazz.getPrice();
        Integer salePrice = clazz.getSalePrice();
        int discountRate = 0;
        if (salePrice != null && salePrice < price) {
            discountRate = (price - salePrice) * 100 / price; // 정수끼리 나누면 소수점이 자동으로 버려짐
        }

        // 5. 수강생 수: 예약 확정 , 수업 완료 건수 (취소 제외)
        long studentCount = reservationRepository.countByClazz_ClassIdAndStatusIn(
                classId, List.of(ReservationStatus.RESERVED, ReservationStatus.COMPLETED));

        // 6. 오프라인 최대 정원과 진행 시간 (온라인은 null)
        boolean isOnline = clazz.getClassType() == ClassType.ONLINE;
        Integer maxCapacity = null;
        if (!isOnline) {
            ClassSchedule schedule = classScheduleRepository.findTopByClazz_ClassIdOrderByCapacityDesc(classId)
                    .orElse(null);
            if (schedule != null) {
                maxCapacity = schedule.getCapacity();
                // 오프라인은 강의가 없어서 회차 진행 시간을 씀
                if (schedule.getRunningTime() != null) {
                    totalSeconds = schedule.getRunningTime().toSecondOfDay();
                }
            }
        }

        // 7. 이미 수강 중인지 — 로그인했고 온라인 클래스일 때만 확인
        //    오프라인은 다른 날짜로 다시 예약할 수 있어서 항상 false
        boolean isEnrolled = false;
        if (loginEmail != null && isOnline) {
            isEnrolled = reservationRepository.existsByUser_EmailAndClazz_ClassIdAndStatus(
                    loginEmail, classId, ReservationStatus.RESERVED);
        }

        // 7-1. 찜했는지 — 하트를 채워서 보여주려고
        boolean isWished = false;
        if (loginEmail != null) {
            isWished = wishRepository.existsWish(loginEmail, classId);
        }

        // 8. 강사 — 닉네임만 (실명 · 이메일 · 연락처는 담지 않음)
        Tutor tutor = clazz.getTutor();
        User tutorUser = tutor.getUser();
        long tutorClassCount = classEntityRepository.countByTutor_TutorIdAndStatus(
                tutor.getTutorId(), ClassStatus.PUBLISHED);

        ClassDetailResponse.TutorInfo tutorInfo = ClassDetailResponse.TutorInfo.builder()
                .tutorId(tutor.getTutorId())
                .nickname(tutorUser.getNickname())
                .profileImage(tutorUser.getProfileImage())
                .intro(tutor.getIntro())
                .career(tutor.getCareer())
                .classCount(tutorClassCount)
                .build();

        // 9. 전부 담아서 돌려주기
        return ClassDetailResponse.builder()
                .classId(clazz.getClassId())
                .title(clazz.getTitle())
                .summary(clazz.getSummary())
                .description(clazz.getDescription())
                .classType(clazz.getClassType().name())
                .category(ClassDetailResponse.CategoryInfo.builder()
                        .categoryId(clazz.getCategory().getCategoryId())
                        .name(clazz.getCategory().getName())
                        .build())
                .thumbnailUrl(clazz.getThumbnailUrl())
                .price(price)
                .salePrice(salePrice)
                .discountRate(discountRate)
                .avgRating(clazz.getAvgRating())
                .reviewCount(clazz.getReviewCount())
                .wishCount(clazz.getWishCount())
                .studentCount(studentCount)
                .totalDurationMinutes(toMinutes(totalSeconds))
                .lectureCount(lectures.size())
                .region(clazz.getRegion())
                .address(clazz.getAddress())
                .maxCapacity(maxCapacity)
                .isEnrolled(isEnrolled)
                .isWished(isWished)
                .tutor(tutorInfo)
                .chapters(chapterInfos)
                .build();
    }

    // 수강평 목록 (CLASS-001 수강평 탭)
    // sort: latest(최신순) / rating(별점순), page: 0부터 시작, size: 한 번에 몇 개
    @Transactional(readOnly = true)
    public ReviewListResponse getReviews(Integer classId, String sort, int page, int size) {

        // 1. 공개 클래스인지 확인 (상세와 같은 규칙)
        if (classEntityRepository.findByClassIdAndStatus(classId, ClassStatus.PUBLISHED).isEmpty()) {
            throw new ResourceNotFoundException("존재하지 않는 강의입니다.");
        }

        // 2. 정렬 — 정해둔 두 가지만 허용, 그 외 값은 최신순
        //    요청 값을 그대로 정렬 칸 이름으로 쓰면 아무 칸으로나 정렬할 수 있어서 위험
        Sort order;
        if ("rating".equals(sort)) {
            order = Sort.by(Sort.Order.desc("rating"), Sort.Order.desc("createdAt")); // 별점 같으면 최신순
        } else {
            order = Sort.by(Sort.Order.desc("createdAt"));
        }

        // 3. 페이지 번호 · 개수 범위 제한 (음수 · 너무 큰 값 막기)
        int safePage = Math.max(page, 0);
        int safeSize = Math.min(Math.max(size, 1), MAX_REVIEW_PAGE_SIZE);
        Pageable pageable = PageRequest.of(safePage, safeSize, order);

        // 4. 조회 (숨김 · 삭제 제외)
        Page<Review> reviewPage = reviewRepository
                .findByReservation_Clazz_ClassIdAndIsHiddenFalseAndIsDeletedFalse(classId, pageable);

        // 5. 화면용으로 옮겨 담기 — 작성자는 닉네임만
        List<ReviewListResponse.ReviewItem> items = new ArrayList<>();
        for (Review review : reviewPage.getContent()) {
            Reservation reservation = review.getReservation();
            ClassSchedule schedule = reservation.getSchedule(); // 온라인은 null

            items.add(ReviewListResponse.ReviewItem.builder()
                    .reviewId(review.getReservationId())
                    .writerNickname(reservation.getUser().getNickname())
                    .rating(review.getRating())
                    .content(review.getContent())
                    .attendedAt(schedule != null ? schedule.getStartAt() : null)
                    .createdAt(review.getCreatedAt())
                    .build());
        }

        return ReviewListResponse.builder()
                .reviews(items)
                .totalCount(reviewPage.getTotalElements()) // 숨김 · 삭제 뺀 전체 개수
                .hasNext(reviewPage.hasNext())             // 다음 페이지 있는지
                .build();
    }

    // 일정 목록 (CLASS-002 날짜 · 시간 선택)
    @Transactional(readOnly = true)
    public List<ScheduleResponse> getSchedules(Integer classId) {

        // 1. 공개 클래스인지 확인
        ClassEntity clazz = classEntityRepository.findByClassIdAndStatus(classId, ClassStatus.PUBLISHED)
                .orElseThrow(() -> new ResourceNotFoundException("존재하지 않는 강의입니다."));

        // 2. 온라인은 일정이 없음 → 빈 목록
        if (clazz.getClassType() == ClassType.ONLINE) {
            return List.of();
        }

        // 3. 지금 이후 시작하는 예약 가능 · 마감 일정 (취소 · 종료 제외)
        List<ClassSchedule> schedules = classScheduleRepository.findUpcomingSchedules(
                classId, LocalDateTime.now(), List.of(ScheduleStatus.OPEN, ScheduleStatus.FULL));

        // 4. 화면용으로 옮겨 담기
        DateTimeFormatter timeFormat = DateTimeFormatter.ofPattern("HH:mm:ss");
        List<ScheduleResponse> result = new ArrayList<>();
        for (ClassSchedule schedule : schedules) {
            // 남은 자리 (예약 인원이 정원보다 많게 잘못 들어가 있어도 0 아래로는 안 내려가게)
            int remainingSeats = Math.max(0, schedule.getCapacity() - schedule.getReservedCount());

            result.add(ScheduleResponse.builder()
                    .scheduleId(schedule.getScheduleId())
                    .startAt(schedule.getStartAt())
                    .runningTime(schedule.getRunningTime() != null
                            ? schedule.getRunningTime().format(timeFormat)
                            : null)
                    .remainingSeats(remainingSeats)
                    .status(schedule.getStatus().name())
                    .build());
        }
        return result;
    }

    // 공개 클래스 목록 + 검색 (MAIN-002 검색 / 카테고리, MAIN-003 메인 전체 클래스)
    // keyword, categoryId, classType, region: 비어 있으면 조건 안 씀 / region을 고르면 오프라인만
    // sort: latest(최신) / popular(찜 많은 순) / rating(별점, 후기 수) / random(메인 전용)
    @Transactional(readOnly = true)
    public ClassListResponse getClasses(String keyword, Integer categoryId, String classType, String region,
                                        int page, int size, String sort) {

        // 1. 값 보정
        int safePage = Math.max(page, 0);
        int safeSize = Math.min(Math.max(size, 1), MAX_CLASS_PAGE_SIZE);

        // 2. 빈 값 → null (null = 이 조건 안 씀)
        String safeKeyword = (keyword == null || keyword.isBlank()) ? null : keyword.trim();
        String safeRegion = (region == null || region.isBlank()) ? null : region.trim();

        // 3. 검색어 길이 제한
        if (safeKeyword != null && safeKeyword.length() > MAX_KEYWORD_LENGTH) {
            throw new InvalidStateException("검색어는 " + MAX_KEYWORD_LENGTH + "자 이하로 입력해주세요.");
        }

        // 랜덤은 메인 전용 (classType만 사용) → 검색 조건과 같이 오면 거부
        if ("random".equals(sort)) {
            if (safeKeyword != null || categoryId != null || safeRegion != null) {
                throw new InvalidStateException("랜덤 정렬은 검색 조건과 함께 쓸 수 없습니다.");
            }
            return getRandomClasses(classType, safeSize);
        }

        // 4. classType: ONLINE / OFFLINE만 인정, 그 외는 null(전체)
        ClassType type = null;
        if ("ONLINE".equals(classType)) {
            type = ClassType.ONLINE;
        } else if ("OFFLINE".equals(classType)) {
            type = ClassType.OFFLINE;
        }
        // 지역을 고르면 오프라인만 (온라인은 지역이 없음)
        if (safeRegion != null) {
            type = ClassType.OFFLINE;
        }


        // 5. 정렬 주문서 ─ 정해 둔 값만 사용, 마지막에 classId를 붙여 같은 값끼리 순서 고정
        Sort order = switch (sort) {
            case "popular" -> Sort.by(Sort.Order.desc("wishCount"), Sort.Order.desc("classId"));
            case "rating" -> Sort.by(Sort.Order.desc("avgRating"), Sort.Order.desc("reviewCount"),
                    Sort.Order.desc("classId"));
            default -> Sort.by(Sort.Order.desc("classId")); // latest
        };
        Pageable pageable = PageRequest.of(safePage, safeSize, order);

        // 6. 조건에 맞는 공개 클래스 꺼내기 (쿼리 1개)
        Page<ClassEntity> classPage = classEntityRepository.searchClasses(
                ClassStatus.PUBLISHED, safeKeyword, categoryId, type, safeRegion, pageable);

        // 7. 카드 만들기
        List<ClassCardResponse> cards = toCards(classPage.getContent());

        // 8. 응답
        return ClassListResponse.builder()
                .classes(cards) // 카드 목록
                .totalCount(classPage.getTotalElements()) // 조건에 맞는 공개 클래스
                .totalPages(classPage.getTotalPages()) // 전체 페이지 수
                .build();
    }

    // 전체 클래스 랜덤 (MAIN-003): 공개 클래스 번호를 전부 꺼내 섞은 뒤 앞에서 size개
    // 번호만 꺼내서 섞기 때문에 가볍고, 카드는 섞은 순서 그대로 만듦
    private ClassListResponse getRandomClasses(String classType, int size) {

        // 1. classType에 맞는 공개 클래스 번호 전부
        List<Integer> ids;
        if ("ONLINE".equals(classType)) {
            ids = classEntityRepository.findIdsByStatusAndClassType(ClassStatus.PUBLISHED, ClassType.ONLINE);
        } else if ("OFFLINE".equals(classType)) {
            ids = classEntityRepository.findIdsByStatusAndClassType(ClassStatus.PUBLISHED, ClassType.OFFLINE);
        } else {
            ids = classEntityRepository.findIdsByStatus(ClassStatus.PUBLISHED);
        }

        // 2. 복사해서 섞기 (조회 결과를 직접 섞지 않고 새 목록에)
        List<Integer> shuffled = new ArrayList<>(ids);
        Collections.shuffle(shuffled);

        // 3. 앞에서 size개만 (전체가 더 적으면 있는 만큼)
        List<Integer> picked = shuffled.subList(0, Math.min(size, shuffled.size()));

        // 4. 카드 만들기 (번호가 없으면 조회하지 않음)
        List<ClassCardResponse> cards = picked.isEmpty() ? List.of() : toCardsInOrder(picked);

        // 5. 응답 (랜덤은 페이지 1개)
        return ClassListResponse.builder()
                .classes(cards)
                .totalCount((long) ids.size()) // 조건에 맞는 공개 클래스 전체 개수
                .totalPages(1)
                .build();
    }

    // 인기 클래스 (MAIN-003): 최근 30일 예약 수 TOP 10, 취소 제외, 공개 클래스만
    @Transactional(readOnly = true)
    public List<ClassCardResponse> getPopularClasses() {

        // 1. 기준 시각 = 지금 - 30일
        LocalDateTime since = LocalDateTime.now().minusDays(30);

        // 2. 개수 제한 주문서 (첫 페이지에서 10개)
        Pageable top = PageRequest.of(0, POPULAR_CLASS_COUNT);

        // 3. 인기 클래스 번호 (순위 순서)  예: [1, 6, 4, 9, 5, 2, 13]
        List<Integer> popularIds = reservationRepository.findPopularClassIds(
                since, ReservationStatus.CANCELED, ClassStatus.PUBLISHED, top);

        // 4. 비어 있으면 바로 끝 (최근 30일 예약이 없을 때)
        if (popularIds.isEmpty()) {
            return List.of();
        }

        // 5~7. 순위 순서대로 카드 만들기
        return toCardsInOrder(popularIds);
    }

    // 이벤트 중인 클래스 (MAIN-003): 노출 켜짐 + 지금이 노출 기간 안, 공개 클래스만, 최대 8개
    @Transactional(readOnly = true)
    public List<ClassCardResponse> getEventClasses() {

        // 1~2. 개수 제한 주문서 (첫 페이지에서 8개)
        Pageable top = PageRequest.of(0, EVENT_CLASS_COUNT);

        // 3. 이벤트 중인 클래스 번호 (마감 임박순)
        List<Integer> eventClassIds = classEventRepository.findEventClassIds(
                LocalDateTime.now(), ClassStatus.PUBLISHED, top);

        // 4. 비어 있으면 바로 끝
        if (eventClassIds.isEmpty()) {
            return List.of();
        }

        // 5~7. 번호 순서대로 카드 만들기
        return toCardsInOrder(eventClassIds);
    }

    // 번호 목록 순서 그대로 카드 만들기 (인기 / 이벤트에서 같이 사용)
    // findByClassIdIn은 순서를 지켜주지 않아서, 표로 만든 뒤 번호 순서대로 다시 담음
    private List<ClassCardResponse> toCardsInOrder(List<Integer> classIds) {

        // 1. 클래스 한 번에 꺼내기 (순서 섞여 있음)
        List<ClassEntity> classes = classEntityRepository.findByClassIdIn(classIds);

        // 2. 「번호 → 클래스」 표 만들기
        Map<Integer, ClassEntity> classById = new HashMap<>();
        for (ClassEntity clazz : classes) {
            classById.put(clazz.getClassId(), clazz);
        }

        // 3. 번호 목록을 앞에서부터 돌면서 표에서 꺼내 담기 → 순서 회복
        List<ClassEntity> sorted = new ArrayList<>();
        for (Integer id : classIds) {
            ClassEntity clazz = classById.get(id);
            if (clazz != null) {          // 조회 사이에 지워진 클래스 대비
                sorted.add(clazz);
            }
        }

        // 4. 카드 만들기
        return toCards(sorted);
    }

    // 클래스 목록 -> 카드 목록 ( 전체/인기/이벤트 에서 같이 사용 )
    // 강의 시간 | 이벤트 배지는 클래스 번호를 모아 한 번에 조회 ( N+1 방지 )
    private List<ClassCardResponse> toCards(List<ClassEntity> classes) {
        // 4. 이번 페이지 클래스 번호 모으기
        List<Integer> classIds = new ArrayList<>();
        for (ClassEntity clazz : classes) {
            classIds.add(clazz.getClassId());
        }

        // 5. 강의 시간 합계 → 「번호 → 합계(초)」 표
        Map<Integer, Long> secondsByClassId = new HashMap<>();
        // 6. 노출 중인 이벤트 배지 → 「번호 → 배지 문구」 표
        Map<Integer, String> labelByClassId = new HashMap<>();

        // 목록이 비어 있으면 IN ( ) 조회를 할 필요가 없음
        if (!classIds.isEmpty()) {
            for (LectureRepository.ClassDurationRow row : lectureRepository.sumDurationByClassIds(classIds)) {
                secondsByClassId.put(row.getClassId(), row.getTotalSeconds());
            }
            for (ClassEvent event : classEventRepository.findActiveEvents(classIds, LocalDateTime.now())) {
                labelByClassId.put(event.getClazz().getClassId(), event.getLabel());
            }
        }

        // 7. 카드 만들기
        List<ClassCardResponse> cards = new ArrayList<>();
        for (ClassEntity clazz : classes) {
            Integer price = clazz.getPrice();
            Integer salePrice = clazz.getSalePrice();
            int discountRate = 0;
            if (salePrice != null && salePrice < price) {
                discountRate = (price - salePrice) * 100 / price;
            }
            // 표에서 내 번호로 꺼내기 (없으면 0초)
            Long seconds = secondsByClassId.getOrDefault(clazz.getClassId(), 0L);

            cards.add(ClassCardResponse.builder()
                    .classId(clazz.getClassId())
                    .title(clazz.getTitle())
                    .thumbnailUrl(clazz.getThumbnailUrl())
                    .classType(clazz.getClassType().name())
                    .categoryId(clazz.getCategory().getCategoryId())
                    .categoryName(clazz.getCategory().getName())
                    .price(price)
                    .salePrice(salePrice)
                    .discountRate(discountRate)
                    .avgRating(clazz.getAvgRating())
                    .reviewCount(clazz.getReviewCount())
                    .wishCount(clazz.getWishCount())
                    .totalDurationMinutes(toMinutes(seconds.intValue()))
                    .tutorNickname(clazz.getTutor().getUser().getNickname())
                    .eventLabel(labelByClassId.get(clazz.getClassId())) // 없으면 null
                    .build());
        }

        return cards;
        }

    // 초 → 분 (반올림, 값이 없으면 0)
    private Integer toMinutes(Integer seconds) {
        if (seconds == null) return 0;
        return Math.round(seconds / 60.0f);
    }
}