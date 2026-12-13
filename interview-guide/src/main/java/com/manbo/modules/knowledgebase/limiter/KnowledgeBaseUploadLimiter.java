package com.manbo.modules.knowledgebase.limiter;

import com.manbo.modules.knowledgebase.config.KnowledgeBaseProperties;
import com.manbo.common.exception.BusinessException;
import com.manbo.common.exception.ErrorCode;
import org.springframework.stereotype.Component;

import java.util.concurrent.Semaphore;
import java.util.function.Supplier;

/**
 * 限制一个应用实例中正在执行的知识库上传，不排队等待。
 *
 * <p>不替代请求频率限制，也不限制 multipart 接收或后台向量化任务。
 */
@Component
public class KnowledgeBaseUploadLimiter {

    private final Semaphore permits;

    public KnowledgeBaseUploadLimiter(KnowledgeBaseProperties properties) {
        permits = new Semaphore(properties.getMaxConcurrentUploads());
    }

    public <T> T execute(Supplier<T> upload) {
        if (!permits.tryAcquire()) {
            throw new BusinessException(ErrorCode.RATE_LIMIT_EXCEEDED, "知识库上传繁忙，请稍后重试");
        }
        try {
            return upload.get();
        } finally {
            permits.release();
        }
    }
}
