package com.greenproject.classway.repository;

import com.greenproject.classway.entity.InquiryFile;
import com.greenproject.classway.global.FileStatus;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface InquiryFileRepository extends JpaRepository<InquiryFile, Integer> {
    // 여러 문의 ID에 해당하는 ACTIVE 첨부 파일을 한 번에 조회 (N+1 방지)
    List<InquiryFile> findByInquiry_InquiryIdInAndStatusOrderByFileIdAsc(
            List<Integer> inquiryIds, FileStatus status);
}
