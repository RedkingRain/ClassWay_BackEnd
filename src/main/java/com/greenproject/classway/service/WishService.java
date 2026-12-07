package com.greenproject.classway.service;

import com.greenproject.classway.dto.WishToggleResponse;
import com.greenproject.classway.dto.MyWishResponse;
import com.greenproject.classway.entity.ClassEntity;
import com.greenproject.classway.entity.User;
import com.greenproject.classway.entity.Wish;
import com.greenproject.classway.entity.WishId;
import com.greenproject.classway.exceptions.ResourceNotFoundException;
import com.greenproject.classway.exceptions.InvalidStateException;
import com.greenproject.classway.global.ClassStatus;
import com.greenproject.classway.repository.ClassEntityRepository;
import com.greenproject.classway.repository.UserRepository;
import com.greenproject.classway.repository.WishRepository;
import lombok.AllArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.LinkedHashSet;
import java.util.List;

// 찜하기 (CLASS-003)
@Service
@AllArgsConstructor
public class WishService {
    private static final int MAX_PAGE_SIZE = 50;
    private final WishRepository wishRepository;
    private final UserRepository userRepository;
    private final ClassEntityRepository classEntityRepository;

    @Transactional(readOnly = true)
    public Page<MyWishResponse> getMyWishes(Pageable pageable) {
        User user = currentUser();
        PageRequest safePage = PageRequest.of(Math.max(0, pageable.getPageNumber()),
                Math.min(Math.max(1, pageable.getPageSize()), MAX_PAGE_SIZE));
        return wishRepository.findMyWishes(user.getId(), ClassStatus.PUBLISHED, safePage)
                .map(wish -> {
                    ClassEntity clazz = wish.getClazz();
                    return new MyWishResponse(clazz.getClassId(), clazz.getTitle(), clazz.getThumbnailUrl(),
                            clazz.getCategory().getName(), clazz.getClassType().name(), clazz.getRegion(),
                            clazz.getPrice(), clazz.getSalePrice());
                });
    }

    @Transactional
    public void deleteMyWishes(List<Integer> classIds) {
        User user = userRepository.findByEmailForUpdate(SecurityContextHolder.getContext().getAuthentication().getName())
                .orElseThrow(() -> new ResourceNotFoundException("존재하지 않는 회원입니다."));
        if (classIds.size() > MAX_PAGE_SIZE || classIds.stream().anyMatch(id -> id == null || id <= 0)) {
            throw new InvalidStateException("해제할 찜 목록이 올바르지 않습니다.");
        }
        LinkedHashSet<Integer> uniqueIds = new LinkedHashSet<>(classIds);
        for (Integer classId : uniqueIds) {
            WishId wishId = new WishId(user.getId(), classId);
            if (!wishRepository.existsById(wishId)) {
                throw new ResourceNotFoundException("찜한 클래스를 찾을 수 없습니다.");
            }
        }
        for (Integer classId : uniqueIds) {
            WishId wishId = new WishId(user.getId(), classId);
            wishRepository.deleteById(wishId);
            classEntityRepository.decreaseWishCount(classId);
        }
    }

    private User currentUser() {
        return userRepository.findByEmail(SecurityContextHolder.getContext().getAuthentication().getName())
                .orElseThrow(() -> new ResourceNotFoundException("존재하지 않는 회원입니다."));
    }

    // 찜 토글: 안 했으면 추가, 했으면 해제
    @Transactional
    public WishToggleResponse toggleWish(Integer classId, String loginEmail) {
        // 잠금이 첫 쿼리여야 함: 앞 요청이 끝난 뒤의 찜 여부를 읽어서 두 번 클릭해도 에러 없이 순서대로 토글됨
        User user = userRepository.findByEmailForUpdate(loginEmail)
                .orElseThrow(() -> new ResourceNotFoundException("존재하지 않는 회원입니다."));

        // 비공개 클래스는 있는지조차 알려주지 않으려고 상세 조회와 같은 404
        ClassEntity clazz = classEntityRepository.findByClassIdAndStatus(classId, ClassStatus.PUBLISHED)
                .orElseThrow(() -> new ResourceNotFoundException("존재하지 않는 강의입니다."));

        WishId wishId = new WishId(user.getId(), classId);
        boolean wished;
        if (wishRepository.existsById(wishId)) {
            wishRepository.deleteById(wishId);
            classEntityRepository.decreaseWishCount(classId);
            wished = false;
        } else {
            // createdAt은 DB 기본값(CURRENT_TIMESTAMP)이 채워서 null
            wishRepository.save(new Wish(wishId, user, clazz, null));
            classEntityRepository.increaseWishCount(classId);
            wished = true;
        }

        // @Modifying은 이미 꺼내둔 clazz 숫자를 바꾸지 않아서 DB에서 새로 읽음
        Integer wishCount = classEntityRepository.findWishCount(classId);

        return WishToggleResponse.builder()
                .wished(wished)
                .wishCount(wishCount)
                .build();
    }
}
