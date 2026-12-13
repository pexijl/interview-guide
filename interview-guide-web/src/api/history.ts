import {request} from './request';

export type AnalyzeStatus = 'PENDING' | 'PROCESSING' | 'COMPLETED' | 'FAILED';
export type EvaluateStatus = 'PENDING' | 'PROCESSING' | 'COMPLETED' | 'FAILED';

export interface ResumeListItem {
    id: number;
    filename: string;
    fileSize: number;
    uploadedAt: string;
    accessCount: number;
    latestScore?: number;
    lastAnalyzedAt?: string;
    interviewCount: number;
    analyzeStatus?: AnalyzeStatus;
    analyzeError?: string;
}

export interface ResumeStats {
    totalCount: number;
    totalInterviewCount: number;
    totalAccessCount: number;
}

export interface AnalysisItem {
    id: number;
    overallScore: number;
    contentScore: number;
    structureScore: number;
    skillMatchScore: number;
    expressionScore: number;
    projectScore: number;
    summary: string;
    analyzedAt: string;
    strengths: string[];
    suggestions: unknown[];
}

export interface InterviewItem {
    id: number;
    sessionId: string;
    totalQuestions: number;
    status: string;
    evaluateStatus?: EvaluateStatus;
    evaluateError?: string;
    overallScore: number | null;
    overallFeedback: string | null;
    createdAt: string;
    completedAt: string | null;
    questions?: unknown[];
    strengths?: string[];
    improvements?: string[];
    referenceAnswers?: unknown[];
}

export interface AnswerItem {
    questionIndex: number;
    question: string;
    category: string;
    userAnswer: string;
    score: number;
    feedback: string;
    referenceAnswer?: string;
    keyPoints?: string[];
    answeredAt: string;
}

export interface ResumeDetail {
    id: number;
    filename: string;
    fileSize: number;
    contentType: string;
    storageUrl: string;
    uploadedAt: string;
    accessCount: number;
    resumeText: string;
    analyzeStatus?: AnalyzeStatus;
    analyzeError?: string;
    analyses: AnalysisItem[];
    interviews: InterviewItem[];
}

export interface InterviewDetail extends InterviewItem {
    sourceType?: string | null;
    knowledgeBaseId?: number | null;
    evaluateStatus?: EvaluateStatus;
    evaluateError?: string;
    answers: AnswerItem[];
}

export interface ResumeAnalyzeStatus {
    id: number;
    analyzeStatus?: 'PENDING' | 'PROCESSING' | 'COMPLETED' | 'FAILED';
    analyzeError?: string;
    hasAnalysis: boolean;
}

export const historyApi = {
    /**
     * 获取所有简历列表
     */
    async getResumes(): Promise<ResumeListItem[]> {
        return request.get<ResumeListItem[]>('/api/resumes');
    },

    /**
     * 获取简历详情
     */
    async getResumeDetail(id: number, signal?: AbortSignal): Promise<ResumeDetail> {
        return request.get<ResumeDetail>(`/api/resumes/${id}/detail`, {signal});
    },

    /**
     * 轻量查询简历分析状态（用于轮询）
     */
    async getResumeAnalyzeStatus(id: number, signal?: AbortSignal): Promise<ResumeAnalyzeStatus> {
        return request.get<ResumeAnalyzeStatus>(`/api/resumes/${id}/analyze-status`, {signal});
    },

    /**
     * 获取面试详情
     */
    async getInterviewDetail(sessionId: string): Promise<InterviewDetail> {
        return request.get<InterviewDetail>(`/api/interview/sessions/${sessionId}/details`);
    },

    /**
     * 导出简历分析报告PDF
     */
    async exportAnalysisPdf(resumeId: number): Promise<Blob> {
        return request.download(`/api/resumes/${resumeId}/export`);
    },

    /**
     * 导出面试报告PDF
     */
    async exportInterviewPdf(sessionId: string): Promise<Blob> {
        return request.download(`/api/interview/sessions/${sessionId}/export`);
    },

    /**
     * 删除简历
     */
    async deleteResume(id: number): Promise<void> {
        return request.delete(`/api/resumes/${id}`);
    },

    /**
     * 删除面试记录
     */
    async deleteInterview(sessionId: string): Promise<void> {
        return request.delete(`/api/interview/sessions/${sessionId}`);
    },

    /**
     * 鉴权下载简历原文件（对接 Milestone 0 后端接口）
     */
    async downloadResume(id: number): Promise<Blob> {
        return request.download(`/api/resumes/${id}/download`);
    },

    /**
     * 重新分析简历
     */
    async reanalyze(id: number): Promise<void> {
        return request.post(`/api/resumes/${id}/reanalyze`);
    },
};
