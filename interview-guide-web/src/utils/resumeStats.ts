import type {ResumeListItem, ResumeStats} from '../api/history';

export function computeResumeStats(resumes: ResumeListItem[]): ResumeStats {
    let totalInterviewCount = 0;
    let totalAccessCount = 0;

    for (const resume of resumes) {
        totalInterviewCount += Math.max(0, resume.interviewCount || 0);
        totalAccessCount += Math.max(0, resume.accessCount || 0);
    }

    return {
        totalCount: resumes.length,
        totalInterviewCount,
        totalAccessCount,
    };
}
