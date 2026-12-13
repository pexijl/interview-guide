package com.manbo.modules.interview.repository;

import com.manbo.modules.interview.model.InterviewAnswer;
import com.manbo.modules.interview.model.InterviewSession;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

/**
 * 面试答案Repository
 */
@Repository
public interface InterviewAnswerRepository extends JpaRepository<InterviewAnswer, Long> {
    
    /**
     * 根据会话查找所有答案
     */
    List<InterviewAnswer> findBySessionOrderByQuestionIndex(InterviewSession session);
    
    /**
     * 根据会话ID查找所有答案
     */
    List<InterviewAnswer> findBySessionIdOrderByQuestionIndex(Long sessionId);
    
    /**
     * 根据会话 sessionId 字符串查找所有答案
     */
    List<InterviewAnswer> findBySession_SessionIdOrderByQuestionIndex(String sessionId);

    /**
     * 根据会话 sessionId 和问题索引查找单条答案（用于 upsert）
     */
    Optional<InterviewAnswer> findBySession_SessionIdAndQuestionIndex(String sessionId, Integer questionIndex);
}
