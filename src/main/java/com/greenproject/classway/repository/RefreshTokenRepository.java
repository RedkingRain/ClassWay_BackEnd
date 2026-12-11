package com.greenproject.classway.repository;

import com.greenproject.classway.entity.RefreshToken;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

public interface RefreshTokenRepository extends JpaRepository<RefreshToken, Integer> {
    void deleteByUserId(int userId);
    Optional<RefreshToken> findByToken(String token);
    List<RefreshToken> findByUserId(int userId);
    // expirationDateTime이 매개변수의 시간보다 이전인 모든 데이터를 삭제한다.
    // 조회 후 하나씩 지우면 그 사이 새 토큰으로 덮어쓴 행도 지워져서, 지우는 순간 만료 시간을 다시 보는 한 문장으로
    @Modifying
    @Query("DELETE FROM RefreshToken r WHERE r.expirationDatetime < :expirationDatetime")
    void deleteAllByExpirationDatetimeBefore(@Param("expirationDatetime") LocalDateTime expirationDatetime);

    // 지우고 넣으면 다른 회원과 동시에 로그인할 때 서로의 잠금을 기다리다 한쪽이 실패해서(MySQL 1213), 한 문장으로 넣거나 바꿈
    @Modifying
    @Query(value = "INSERT INTO refresh_tokens (user_id, token, expiration_datetime) VALUES (:userId, :token, :expiration) "
            + "ON DUPLICATE KEY UPDATE token = :token, expiration_datetime = :expiration", nativeQuery = true)
    void saveOrUpdate(@Param("userId") int userId, @Param("token") String token, @Param("expiration") LocalDateTime expiration);
}
