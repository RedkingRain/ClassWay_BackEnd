package com.greenproject.classway.config;

import com.greenproject.classway.security.CookieCsrfOriginFilter;
import com.greenproject.classway.security.JwtAccessDeniedHandler;
import com.greenproject.classway.security.JwtAuthenticationEntryPoint;
import com.greenproject.classway.security.JwtAuthenticationFilter;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpMethod;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.config.annotation.authentication.configuration.AuthenticationConfiguration;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

import java.util.Arrays;
import java.util.List;

@Configuration
@RequiredArgsConstructor
@EnableWebSecurity
@EnableMethodSecurity
public class SecurityConfig {
    private final JwtAuthenticationFilter authenticationFilter;
    private final CookieCsrfOriginFilter cookieCsrfOriginFilter;
    private final JwtAuthenticationEntryPoint authenticationEntryPoint;
    private final JwtAccessDeniedHandler accessDeniedHandler;

    @Value("${app.cors.allowed-origins:http://localhost:5500,http://127.0.0.1:5500,http://localhost:5173,http://127.0.0.1:5173}")
    private String allowedOrigins;

    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }

    @Bean
    AuthenticationManager authenticationManager(AuthenticationConfiguration authenticationConfiguration) {
        return authenticationConfiguration.getAuthenticationManager();
    }

    @Bean
    public SecurityFilterChain filterChain(HttpSecurity http) {
        http
            .cors(cors -> cors.configurationSource(corsConfigurationSource()))
            .csrf(AbstractHttpConfigurer::disable)
            .sessionManagement(session -> session
                    .sessionCreationPolicy(SessionCreationPolicy.STATELESS)
            )
            .exceptionHandling(exception -> exception
                        .authenticationEntryPoint(authenticationEntryPoint)
                        .accessDeniedHandler(accessDeniedHandler)
            )
            .authorizeHttpRequests(auth -> auth
                    // 로그인, 회원가입, 토큰 재발급, 중복확인, 아이디 찾기, 비밀번호 초기화, 소셜 인증, 패스워드리스 로그인 허용
                    .requestMatchers(
                            "/auth/signup/student",
                            "/auth/signup/tutor",
                            "/auth/login",
                            "/auth/refresh",
                            "/auth/nickname_duplicate_check",
                            "/auth/email_check",
                            "/auth/email_confirm_code_send",
                            "/auth/email_code_check",
                            "/auth/find_email",
                            "/auth/password_reset",
                            "/auth/password_reset/check_email",
                            "/auth/social/**",
                            "/auth/passwordless/login",
                            "/auth/passwordless/result",
                            "/auth/passwordless/cancel",
                            "/auth/passwordless/reset/send_code",
                            "/auth/passwordless/reset"
                    )
                    .permitAll()
                    // 메인페이지 배너, 후기는 비로그인도 조회 가능
                    .requestMatchers(HttpMethod.GET, "/banners", "/reviews/main")
                    .permitAll()
                    // Swagger URL 허용
                    .requestMatchers("/swagger-ui/**", "/swagger-ui.html", "/v3/api-docs/**")
                    .permitAll()
                    // 비로그인도 볼 수 있는 클래스, 카테고리 조회 API (GET만 허용, 등록/수정/삭제는 로그인 필요)
                    .requestMatchers(HttpMethod.GET, "/classes/**", "/categories")
                    .permitAll()
                    // 정적 이미지 (카테고리 아이콘 등, static/images 폴더) — 누구나 보기만 가능
                    .requestMatchers(HttpMethod.GET, "/images/**")
                    .permitAll()
                    // 비로그인도 볼 수 있는 약관 조회 API
                    .requestMatchers(HttpMethod.GET, "/terms/**")
                    .permitAll()
                    // ALB 헬스 체크 허용 (readiness 프로브 전환 호환)
                    .requestMatchers(HttpMethod.GET, "/actuator/health", "/actuator/health/readiness").permitAll()
                    // 강사 신청·재신청 조회 및 제출은 로그인 회원 허용, 나머지 강사 API는 TUTOR 권한 필요
                    .requestMatchers("/tutor/application", "/tutor/application/**").authenticated()
                    .requestMatchers("/tutor/**").hasRole("TUTOR")
                    // 관리자 API 1차 방어선 (ADMIN 권한 필요)
                    .requestMatchers("/admin/**").hasRole("ADMIN")
                    .anyRequest().authenticated() // 나머지 모든 요청은 인증 필요
            ).addFilterBefore(cookieCsrfOriginFilter, UsernamePasswordAuthenticationFilter.class)
             .addFilterBefore(authenticationFilter, UsernamePasswordAuthenticationFilter.class);

        return http.build();
    }

    @Bean
    public CorsConfigurationSource corsConfigurationSource() {
        CorsConfiguration config = new CorsConfiguration();

        List<String> origins = Arrays.stream(allowedOrigins.split(","))
                .map(String::trim)
                .filter(origin -> !origin.isBlank())
                .toList();
        config.setAllowedOrigins(origins);

        config.setAllowedMethods(List.of(
                "GET", "POST", "PUT", "PATCH", "DELETE"
        ));

        config.setAllowedHeaders(List.of("*"));

        config.setAllowCredentials(true);

        UrlBasedCorsConfigurationSource source =
                new UrlBasedCorsConfigurationSource();

        source.registerCorsConfiguration("/**", config);

        return source;
    }
}
