# ============================================================
# Runtime Stage (단일 스테이지)
# - 호스트(로컬/CI)에서 `./gradlew bootJar -x test`로 먼저 생성한 JAR을 복사
# ============================================================
FROM eclipse-temurin:21-jre-alpine
WORKDIR /app

# Alpine 기본 이미지에 없는 타임존 데이터를 설치해 로그/스케줄러 기준 시간을 KST로 고정
ENV TZ=Asia/Seoul
RUN apk update && apk upgrade --no-cache && apk add --no-cache tzdata

# 실행 가능한 Fat JAR만 복사 (*-plain.jar는 .dockerignore에서 제외됨)
COPY build/libs/*-SNAPSHOT.jar app.jar

RUN addgroup -S appgroup && adduser -S appuser -G appgroup && chown -R appuser:appgroup /app
USER appuser

# ECS awsvpc 및 ALB Target Group(classway-tg) 헬스체크/트래픽 포트
EXPOSE 8080

# t3.small(2 GiB RAM) OOM 방지용 힙 제한 + prod 프로필 활성화
# - DB_URL, S3_BUCKET 등 운영 설정값은 ECS Task Definition 환경변수로 제어
ENTRYPOINT ["java", "-Xms256m", "-Xmx512m", "-jar", "app.jar", "--spring.profiles.active=prod"]
