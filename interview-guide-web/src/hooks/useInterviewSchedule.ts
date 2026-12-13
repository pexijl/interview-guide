import {useCallback, useEffect, useState} from 'react';
import {interviewScheduleApi} from '../api/interviewSchedule';
import {getErrorMessage} from '../api/request';
import type {CreateInterviewRequest, InterviewSchedule, InterviewStatus,} from '../types/interviewSchedule';

function sortSchedulesByTimeAsc(list: InterviewSchedule[]): InterviewSchedule[] {
    return [...list].sort(
        (a, b) => new Date(a.interviewTime).getTime() - new Date(b.interviewTime).getTime()
    );
}

export function useInterviewSchedule() {
    const [interviews, setInterviews] = useState<InterviewSchedule[]>([]);
    const [loading, setLoading] = useState(false);
    const [error, setError] = useState<string | null>(null);

    const fetchInterviews = useCallback(async (params?: {
        status?: string;
        start?: string;
        end?: string;
    }) => {
        setLoading(true);
        setError(null);
        try {
            const data = await interviewScheduleApi.getAll(params);
            setInterviews(sortSchedulesByTimeAsc(data));
        } catch (err) {
            setError(getErrorMessage(err) || '获取面试列表失败');
            console.error('Failed to fetch interviews:', err);
        } finally {
            setLoading(false);
        }
    }, []);

    const createInterview = useCallback(async (data: CreateInterviewRequest): Promise<InterviewSchedule> => {
        const created = await interviewScheduleApi.create(data);
        setInterviews((prev) => sortSchedulesByTimeAsc([...prev, created]));
        return created;
    }, []);

    const updateInterview = useCallback(async (id: number, data: CreateInterviewRequest): Promise<InterviewSchedule> => {
        const updated = await interviewScheduleApi.update(id, data);
        setInterviews((prev) =>
            sortSchedulesByTimeAsc(prev.map((item) => (item.id === id ? updated : item)))
        );
        return updated;
    }, []);

    const deleteInterview = useCallback(async (id: number): Promise<void> => {
        await interviewScheduleApi.delete(id);
        setInterviews((prev) => prev.filter((item) => item.id !== id));
    }, []);

    const updateStatus = useCallback(async (id: number, status: InterviewStatus): Promise<InterviewSchedule> => {
        const updated = await interviewScheduleApi.updateStatus(id, status);
        setInterviews((prev) =>
            prev.map((item) => (item.id === id ? updated : item))
        );
        return updated;
    }, []);

    useEffect(() => {
        void fetchInterviews();
    }, [fetchInterviews]);

    return {
        interviews,
        loading,
        error,
        fetchInterviews,
        createInterview,
        updateInterview,
        deleteInterview,
        updateStatus,
    };
}