package com.greenproject.classway.security;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.SignatureAlgorithm;
import io.jsonwebtoken.security.Keys;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.security.Key;
import java.util.Date;
import java.util.Map;
import java.util.UUID;

// Token 생성 및 검증, 정보 추출 및 만료 처리 기능들을 모아놓은 클래스
@Component
public class JwtTokenProvider {
    private final Key key;
    // 엑세스 토큰의 유효 기간 (밀리초)
    private static final long ACCESS_TOKEN_VALIDITY = 1000 * 60 * 60;
    // 리프레시 토큰의 유효기간 (밀리초) (7일)
    private static final long REFRESH_TOKEN_VALIDITY = 1000 * 60 * 60 * 24 * 7;
    // 소셜 인증은 화면을 오가는 동안만 필요해서 10분
    private static final long SOCIAL_FLOW_TOKEN_VALIDITY = 1000 * 60 * 10;

    public JwtTokenProvider(
            @Value("${spring.jwt.secret}") String secretKey
    ) {
        this.key = Keys.hmacShaKeyFor(secretKey.getBytes());
    }

    // 엑세스 토큰 생성
    public String generateAccessToken(String email, int userId, String role) {
        Date now = new Date();
        Date expiry = new Date(now.getTime() + ACCESS_TOKEN_VALIDITY);

        return Jwts.builder()
                .setSubject(email)
                .setId(UUID.randomUUID().toString())
                .claim("tokenType","ACCESS")
                .claim("userId",userId)
                .claim("role", role)
                .setIssuedAt(now)
                .setExpiration(expiry)
                .signWith(key, SignatureAlgorithm.HS256)
                .compact();
    }

    // 리프레시 토큰 생성
    public String generateRefreshToken(String username) {
        Date now = new Date();
        Date expiry = new Date(now.getTime() + REFRESH_TOKEN_VALIDITY);

        return Jwts.builder()
                .setSubject(username)
                .setId(UUID.randomUUID().toString())
                .claim("tokenType","REFRESH")
                .setIssuedAt(now)
                .setExpiration(expiry)
                .signWith(key, SignatureAlgorithm.HS256)
                .compact();
    }

    // 엑세스 토큰 유효성 (위/변조 여부) 검증
    public boolean validateAccessToken(String token) {
        try {
            String tokenType = Jwts.parserBuilder()
                .setSigningKey(key)
                .build()
                .parseClaimsJws(token)
                .getBody()
                .get("tokenType", String.class);

            return "ACCESS".equals(tokenType);
        } catch (JwtException | IllegalArgumentException e) {
            return false;
        }
    }

    // 리프레시 토큰 유효성 (위/변조 여부) 검증
    public boolean validateRefreshToken(String token) {
        try {
            String tokenType = Jwts.parserBuilder()
                .setSigningKey(key)
                .build()
                .parseClaimsJws(token)
                .getBody()
                .get("tokenType", String.class);

            return "REFRESH".equals(tokenType);
        } catch (JwtException | IllegalArgumentException e) {
            return false;
        }
    }

    // JWT 토큰에서 username(subject) 추출
    public String getUsernameFromToken(String token) {
        return Jwts.parserBuilder()
                .setSigningKey(key)
                .build()
                .parseClaimsJws(token)
                .getBody()
                .getSubject();
    }

    // JWT 토큰에서 만료일자 추출
    public Date getExpirationToken(String token) {
        return Jwts.parserBuilder()
                .setSigningKey(key)
                .build()
                .parseClaimsJws(token)
                .getBody()
                .getExpiration();
    }

    // JWT 토큰에서 userId 추출
    public int getUserIdFromToken(String token) {
        return Jwts.parserBuilder()
                .setSigningKey(key)
                .build()
                .parseClaimsJws(token)
                .getBody()
                .get("userId", Integer.class);
    }

    // JWT 토큰에서 role(권한) 추출
    public String getRoleFromToken(String token) {
        return Jwts.parserBuilder()
                .setSigningKey(key)
                .build()
                .parseClaimsJws(token)
                .getBody()
                .get("role", String.class);
    }

    // 소셜 인증 진행 토큰 생성 (state, 제공자, 소셜 회원 정보를 담음)
    public String generateSocialFlowToken(Map<String, Object> claims) {
        Date now = new Date();
        Date expiry = new Date(now.getTime() + SOCIAL_FLOW_TOKEN_VALIDITY);

        return Jwts.builder()
                .addClaims(claims)
                .setId(UUID.randomUUID().toString())
                .claim("tokenType", "SOCIAL_FLOW")
                .setIssuedAt(now)
                .setExpiration(expiry)
                .signWith(key, SignatureAlgorithm.HS256)
                .compact();
    }

    // 소셜 인증 진행 토큰 읽기, 위조, 만료, 다른 종류 토큰이면 null
    public Claims getSocialFlowClaims(String token) {
        return getFlowClaims(token, "SOCIAL_FLOW");
    }

    // 패스워드리스 로그인 진행 토큰 생성, 인증 서버 요청이 끝나는 term초 뒤 만료
    public String generatePasswordlessFlowToken(int userId, String sessionId, int termSeconds) {
        Date now = new Date();
        Date expiry = new Date(now.getTime() + termSeconds * 1000L);

        return Jwts.builder()
                .claim("userId", userId)
                .claim("sessionId", sessionId)
                .claim("tokenType", "PASSWORDLESS")
                .setIssuedAt(now)
                .setExpiration(expiry)
                .signWith(key, SignatureAlgorithm.HS256)
                .compact();
    }

    // 패스워드리스 로그인 진행 토큰 읽기, 위조, 만료, 다른 종류 토큰이면 null
    public Claims getPasswordlessFlowClaims(String token) {
        return getFlowClaims(token, "PASSWORDLESS");
    }

    // 다른 흐름의 토큰을 넣어 통과하지 못하게 종류까지 확인
    private Claims getFlowClaims(String token, String tokenType) {
        try {
            Claims claims = Jwts.parserBuilder()
                    .setSigningKey(key)
                    .build()
                    .parseClaimsJws(token)
                    .getBody();

            if (!tokenType.equals(claims.get("tokenType", String.class))) {
                return null;
            }
            return claims;
        } catch (JwtException | IllegalArgumentException e) {
            return null;
        }
    }
}
