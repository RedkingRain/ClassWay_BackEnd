package com.greenproject.classway.global;

import com.greenproject.classway.dto.ApiResponse;
import com.greenproject.classway.exceptions.*;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.validation.FieldError;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

import java.util.List;
import java.util.Set;

/**
 *  [전역 예외 처리기]
 *  1. 어플리케이션 내 모든 컨트롤러에서 throw되는 예외를 이 곳에서 가로채어 처리한다.
 *  2. 예외 처리 결과를 자동으로 JSON 응답 본문으로 변환한다.
 *  3. 개별 컨틀롤러의 try-catch 코드 중복을 제거하고, 클라이언트에게 일관된 에러 응답 형식을 보장할 수 있다.
 */
@RestControllerAdvice
@Slf4j  // 로깅 시스템을 활성화(로깅 추상화(Facade) 라이브러리)
public class GlobalExceptionHandler {

//    @ExceptionHandler(예외 클래스)
//    public 반환형 메서드명(예외 클래스) {
//        // 어노테이션에 해당하는 예외가 발생했을때 일괄적으로 처리할 작업 내용
//    }

    // 요청한 데이터, 있어야 할 데이터가 없을 때 공통 처리(404)
    @ExceptionHandler(ResourceNotFoundException.class)
    public ResponseEntity<ApiResponse<Void>> handleNotFound(ResourceNotFoundException e) {
        log.warn("404 ResourceNotFound: {}", e.getMessage());
        return ResponseEntity.status(HttpStatus.NOT_FOUND).body(ApiResponse.fail(e.getMessage()));
    }

    // 인증 정보가 없거나 적절하지 않을 때 공통 처리(사용자 정의 에러 - UnauthenticatedException)(401)
    @ExceptionHandler(UnauthenticatedException.class)
    public ResponseEntity<ApiResponse<Void>> handleUnauthenticated(UnauthenticatedException e) {
        log.warn("401 Unauthenticated: {}", e.getMessage());
        return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(ApiResponse.fail(e.getMessage()));
    }

    // Validator 등 입력 검증 과정에서 문제 발생 시 공통 처리(400) - 비밀번호 등 거절 값(rejected value)은 로그에 남기지 않음
    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ApiResponse<String>> handleValidationError(MethodArgumentNotValidException e) {
        List<FieldError> errors = e.getBindingResult().getFieldErrors();
        List<String> fields = errors.stream().map(FieldError::getField).toList();
        log.warn("400 Validation failed fields={}", fields);

        String resultMessage = "";
        for (FieldError error : errors) {
            resultMessage = resultMessage + error.getField() + "은(는)" + error.getDefaultMessage() + "\n";
        }
        return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(ApiResponse.fail(resultMessage));
    }

    // 요청 본문(body)이 없거나 JSON 형식이 깨졌을 때 공통 처리(400)
    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<ApiResponse<String>> handleNotReadable(HttpMessageNotReadableException e) {
        log.warn("400 MessageNotReadable: {}", e.getClass().getSimpleName());
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .body(ApiResponse.fail("요청 본문이 없거나 형식이 올바르지 않습니다."));
    }

    // DB에서 고유값이 중복되어 저장에 실패하거나, 존재하지 않는 외채키 이용해 데이터 생성 시도등 문제 상황 공통 처리(400)
    @ExceptionHandler(DataIntegrityViolationException.class)
    public ResponseEntity<ApiResponse<String>> handleDataConflict(DataIntegrityViolationException e) {
        log.warn("400 DataIntegrityViolation: {}", e.getMostSpecificCause().getMessage());

        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .body(ApiResponse.fail("중복되거나 저장할 수 없는 데이터입니다."));
    }

    // 세션 로그인 방식 이메일 중복 방지
    // TODO::JMT 로그인 구현 후 불필요
    @ExceptionHandler(ResourceConflictException.class)
    public ResponseEntity<ApiResponse<String>> handleConflict(ResourceConflictException e) {
        log.warn("409 ResourceConflict: {}", e.getMessage());
        return ResponseEntity.status(HttpStatus.CONFLICT).body(ApiResponse.fail(e.getMessage()));
    }

    // 요청 값 형식이 틀렸을 때 (예: ?categoryId=abc) 공통 처리(400)
    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    public ResponseEntity<ApiResponse<String>> handleTypeMismatch(MethodArgumentTypeMismatchException e) {
        log.warn("400 TypeMismatch: parameter={}", e.getName());
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .body(ApiResponse.fail(e.getName() + " 값의 형식이 올바르지 않습니다."));
    }

    // 지원하지 않는 HTTP 메서드로 요청했을 때 공통 처리(405)
    @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
    public ResponseEntity<ApiResponse<Void>> handleMethodNotSupported(HttpRequestMethodNotSupportedException e) {
        log.warn("405 MethodNotSupported: method={}", e.getMethod());
        HttpHeaders headers = new HttpHeaders();
        Set<HttpMethod> supportedMethods = e.getSupportedHttpMethods();
        if (supportedMethods != null && !supportedMethods.isEmpty()) {
            headers.setAllow(supportedMethods);
        }
        return ResponseEntity.status(HttpStatus.METHOD_NOT_ALLOWED)
                .headers(headers)
                .body(ApiResponse.fail("지원하지 않는 요청 방식입니다."));
    }

    // 없는 주소로 요청했을 때 공통 처리(404)
    @ExceptionHandler(NoResourceFoundException.class)
    public ResponseEntity<ApiResponse<Void>> handleNoResource(NoResourceFoundException e) {
        log.warn("없는 주소 요청 - {}", e.getMessage());
        return ResponseEntity.status(HttpStatus.NOT_FOUND).body(ApiResponse.fail("존재하지 않는 주소입니다."));
    }

    // 이 외의 예외들은 모두 여기서 공통 처리(500)
    @ExceptionHandler(Exception.class)
    public ResponseEntity<ApiResponse<String>> handleException(Exception e) {
        log.error(e.getMessage(), e);
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                .body(ApiResponse.fail("서버에서 오류가 발생했습니다."));
    }

    // 작업 실행 권한이 없을 때(403)
    @ExceptionHandler(AuthorizationFailureException.class)
    public ResponseEntity<ApiResponse<String>> handleForbidden(AuthorizationFailureException e) {
        log.warn("403 Forbidden: {}", e.getMessage());
        return ResponseEntity.status(HttpStatus.FORBIDDEN).body(ApiResponse.fail(e.getMessage()));
    }

    // (400)
    @ExceptionHandler(InvalidStateException.class)
    public ResponseEntity<ApiResponse<String>> handleBadRequest(InvalidStateException e) {
        log.warn("400 InvalidState: {}", e.getMessage());
        return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(ApiResponse.fail(e.getMessage()));
    }

    // 업로드 파일이 application.properties의 multipart 크기 제한을 넘었을 때(413)
    @ExceptionHandler(MaxUploadSizeExceededException.class)
    public ResponseEntity<ApiResponse<String>> handleMaxUploadSize(MaxUploadSizeExceededException e) {
        log.warn("413 MaxUploadSizeExceeded: {}", e.getMessage());
        return ResponseEntity.status(HttpStatus.CONTENT_TOO_LARGE)
                .body(ApiResponse.fail("업로드 크기가 초과되었습니다. (파일당 10MB, 최대 30MB까지)"));
    }
}
