package com.manbo.modules.resume.controller;

import com.manbo.common.exception.BusinessException;
import com.manbo.common.exception.ErrorCode;
import com.manbo.infrastructure.file.FileStorageService;
import com.manbo.modules.resume.model.Resume;
import com.manbo.modules.resume.service.ResumeDeleteService;
import com.manbo.modules.resume.service.ResumeHistoryService;
import com.manbo.modules.resume.service.ResumePersistenceService;
import com.manbo.modules.resume.service.ResumeUploadService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@DisplayName("简历原文件下载接口与归属校验测试")
class ResumeControllerDownloadTest {

    @Nested
    @DisplayName("Controller 响应头与异常透传")
    class ControllerDownloadTests {

        @Mock
        private ResumeUploadService uploadService;

        @Mock
        private ResumeDeleteService deleteService;

        @Mock
        private ResumeHistoryService historyService;

        @InjectMocks
        private ResumeController resumeController;

        @Test
        @DisplayName("下载简历应返回正确的 Content-Disposition、Content-Type 与字节内容")
        void shouldReturnAttachmentHeadersAndBytes() {
            byte[] fileBytes = "pdf-content".getBytes(StandardCharsets.UTF_8);
            String filename = "张三 简历.pdf";
            when(historyService.downloadResumeFile(100L))
                    .thenReturn(new ResumeHistoryService.ResumeFileDownload(
                            fileBytes, filename, MediaType.APPLICATION_PDF_VALUE));

            ResponseEntity<byte[]> response = resumeController.downloadResume(100L);

            String expectedEncoded = URLEncoder.encode(filename, StandardCharsets.UTF_8)
                    .replaceAll("\\+", "%20");
            assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
            assertThat(response.getHeaders().getFirst(HttpHeaders.CONTENT_DISPOSITION))
                    .isEqualTo("attachment; filename=\"" + expectedEncoded + "\"; filename*=UTF-8''" + expectedEncoded);
            assertThat(response.getHeaders().getFirst(HttpHeaders.CONTENT_TYPE))
                    .isEqualTo(MediaType.APPLICATION_PDF_VALUE);
            assertThat(response.getBody()).isEqualTo(fileBytes);
        }

        @Test
        @DisplayName("Content-Type 为空时应回退为 application/octet-stream")
        void shouldFallbackContentTypeToOctetStreamWhenBlank() {
            byte[] fileBytes = new byte[]{1, 2, 3};
            when(historyService.downloadResumeFile(101L))
                    .thenReturn(new ResumeHistoryService.ResumeFileDownload(fileBytes, "resume.bin", null));

            ResponseEntity<byte[]> response = resumeController.downloadResume(101L);

            assertThat(response.getHeaders().getFirst(HttpHeaders.CONTENT_TYPE))
                    .isEqualTo(MediaType.APPLICATION_OCTET_STREAM_VALUE);
        }

        @Test
        @DisplayName("跨用户越权或归属校验失败时应原样抛出 BusinessException")
        void shouldPropagateOwnershipException() {
            when(historyService.downloadResumeFile(999L))
                    .thenThrow(new BusinessException(ErrorCode.FORBIDDEN, "无权访问该简历"));

            assertThatThrownBy(() -> resumeController.downloadResume(999L))
                    .isInstanceOf(BusinessException.class)
                    .satisfies(ex -> assertThat(((BusinessException) ex).getCode())
                            .isEqualTo(ErrorCode.FORBIDDEN.getCode()));
        }
    }

    @Nested
    @DisplayName("Service 归属校验与存储键校验")
    class ServiceDownloadTests {

        @Mock
        private ResumePersistenceService resumePersistenceService;

        @Mock
        private FileStorageService fileStorageService;

        @InjectMocks
        private ResumeHistoryService resumeHistoryService;

        @Test
        @DisplayName("归属校验通过且 storageKey 有效时应从对象存储读取文件")
        void shouldDownloadOwnedResumeFile() {
            Resume resume = new Resume();
            resume.setId(5L);
            resume.setOriginalFilename("后端简历.pdf");
            resume.setContentType(MediaType.APPLICATION_PDF_VALUE);
            resume.setStorageKey("resumes/2026/01/01/abc.pdf");

            byte[] content = "hello-resume".getBytes(StandardCharsets.UTF_8);
            when(resumePersistenceService.getOwnedResumeOrThrow(5L)).thenReturn(resume);
            when(fileStorageService.downloadFile("resumes/2026/01/01/abc.pdf")).thenReturn(content);

            ResumeHistoryService.ResumeFileDownload result = resumeHistoryService.downloadResumeFile(5L);

            assertThat(result.content()).isEqualTo(content);
            assertThat(result.filename()).isEqualTo("后端简历.pdf");
            assertThat(result.contentType()).isEqualTo(MediaType.APPLICATION_PDF_VALUE);
            verify(resumePersistenceService).getOwnedResumeOrThrow(5L);
            verify(fileStorageService).downloadFile("resumes/2026/01/01/abc.pdf");
        }

        @Test
        @DisplayName("storageKey 缺失时应抛出 STORAGE_DOWNLOAD_FAILED 且不访问存储服务")
        void shouldThrowWhenStorageKeyBlank() {
            Resume resume = new Resume();
            resume.setId(6L);
            resume.setOriginalFilename("empty.pdf");
            resume.setStorageKey("   ");
            when(resumePersistenceService.getOwnedResumeOrThrow(6L)).thenReturn(resume);

            assertThatThrownBy(() -> resumeHistoryService.downloadResumeFile(6L))
                    .isInstanceOf(BusinessException.class)
                    .satisfies(ex -> assertThat(((BusinessException) ex).getCode())
                            .isEqualTo(ErrorCode.STORAGE_DOWNLOAD_FAILED.getCode()));
            verifyNoInteractions(fileStorageService);
        }
    }
}
