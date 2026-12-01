package com.greenproject.classway.repository;

import com.greenproject.classway.entity.User;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface UserRepository extends JpaRepository<User, Integer> {
    Optional<User> findByEmail(String email);
    Optional<User> findById(int userId);
    List<User> findByNameAndPhone(String name, String phone);
    boolean existsByEmail(String email);
    boolean existsByNickname(String nickname);

    // 같은 회원의 쓰기 요청을 줄 세우려고 회원 행을 잠금, 트랜잭션이 끝나면 풀림 (서버가 여러 대여도 DB에서 막힘)
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT u FROM User u WHERE u.email = :email")
    Optional<User> findByEmailForUpdate(@Param("email") String email);
}
