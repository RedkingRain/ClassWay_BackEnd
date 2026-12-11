package com.greenproject.classway.repository;

import com.greenproject.classway.entity.User;
import com.greenproject.classway.global.UserProvider;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface UserRepository extends JpaRepository<User, Integer> {
    long countByStatus(com.greenproject.classway.global.UserState status);
    long countByStatusAndCreatedAtGreaterThanEqualAndCreatedAtLessThan(
            com.greenproject.classway.global.UserState status, java.time.LocalDateTime from,
            java.time.LocalDateTime to);
    long countByStatusAndRole(com.greenproject.classway.global.UserState status,
                              com.greenproject.classway.global.UserRole role);

    Optional<User> findByEmail(String email);
    Optional<User> findById(int userId);
    List<User> findByNameAndPhone(String name, String phone);
    boolean existsByEmail(String email);
    boolean existsByNickname(String nickname);

    // 같은 회원의 쓰기 요청을 줄 세우려고 회원 행을 잠금, 트랜잭션이 끝나면 풀림 (서버가 여러 대여도 DB에서 막힘)
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT u FROM User u WHERE u.email = :email")
    Optional<User> findByEmailForUpdate(@Param("email") String email);

    // 소셜 회원은 이메일이 아니라 제공자 쪽 회원 번호로 찾음 (이메일은 바뀔 수 있음)
    @Query("SELECT u FROM User u WHERE u.provider = :provider AND u.providerUserId = :providerUserId")
    Optional<User> findSocialUser(@Param("provider") UserProvider provider,
                                  @Param("providerUserId") String providerUserId);
}
