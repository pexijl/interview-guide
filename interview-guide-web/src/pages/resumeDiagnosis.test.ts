import assert from 'node:assert/strict';
import test from 'node:test';
import type {ResumeListItem} from '../api/history';
import {
    buildDimensionBreakdown,
    computeDiagnosisSummary,
    extractFileExtension,
    filterAndSortResumes,
    formatFileSize,
} from './resumeDiagnosis.ts';

const SAMPLE_RESUMES: ResumeListItem[] = [
    {
        id: 1,
        filename: 'Java后端_v1.pdf',
        fileSize: 204800,
        uploadedAt: '2026-12-05T10:00:00Z',
        accessCount: 2,
        latestScore: 68,
        interviewCount: 1,
        analyzeStatus: 'COMPLETED',
    },
    {
        id: 2,
        filename: 'Java后端_精修版.docx',
        fileSize: 1572864,
        uploadedAt: '2026-12-08T10:00:00Z',
        accessCount: 5,
        latestScore: 92,
        interviewCount: 4,
        analyzeStatus: 'COMPLETED',
    },
    {
        id: 3,
        filename: 'AI工程师草稿.md',
        fileSize: 512,
        uploadedAt: '2026-12-08T11:00:00Z',
        accessCount: 1,
        interviewCount: 0,
        analyzeStatus: 'PROCESSING',
    },
    {
        id: 4,
        filename: '损坏扫描件.pdf',
        fileSize: 10240,
        uploadedAt: '2026-12-07T08:00:00Z',
        accessCount: 0,
        interviewCount: 0,
        analyzeStatus: 'FAILED',
        analyzeError: '无法提取文本',
    },
];

test('formatFileSize and extractFileExtension format metadata cleanly', () => {
    assert.equal(formatFileSize(0), '—');
    assert.equal(formatFileSize(512), '512 B');
    assert.equal(formatFileSize(204800), '200 KB');
    assert.equal(formatFileSize(1572864), '1.50 MB');
    assert.equal(extractFileExtension('Java后端_v1.pdf'), 'PDF');
    assert.equal(extractFileExtension('README'), 'FILE');
});

test('computeDiagnosisSummary calculates counts, best/avg scores, and tiers', () => {
    const summary = computeDiagnosisSummary(SAMPLE_RESUMES);
    assert.equal(summary.totalCount, 4);
    assert.equal(summary.completedCount, 2);
    assert.equal(summary.analyzingCount, 1);
    assert.equal(summary.failedCount, 1);
    assert.equal(summary.bestScore, 92);
    assert.equal(summary.bestResumeName, 'Java后端_精修版.docx');
    assert.equal(summary.averageScore, 80);
    assert.equal(summary.totalInterviewCount, 5);
    assert.deepEqual(summary.tierCounts, {excellent: 1, good: 0, needsWork: 1});
});

test('filterAndSortResumes filters by status/search and sorts by score ascending/descending', () => {
    const failedOnly = filterAndSortResumes(SAMPLE_RESUMES, {
        searchTerm: '',
        filter: 'failed',
        sort: 'newest',
    });
    assert.deepEqual(failedOnly.map((r) => r.id), [4]);

    const scoreAsc = filterAndSortResumes(SAMPLE_RESUMES, {
        searchTerm: 'java',
        filter: 'all',
        sort: 'score_asc',
    });
    assert.deepEqual(scoreAsc.map((r) => r.id), [1, 2]);

    const scoreDesc = filterAndSortResumes(SAMPLE_RESUMES, {
        searchTerm: '',
        filter: 'completed',
        sort: 'score_desc',
    });
    assert.deepEqual(scoreDesc.map((r) => r.id), [2, 1]);
});

test('buildDimensionBreakdown identifies strongest and weakest dimensions by percentage', () => {
    const {dimensions, strongest, weakest} = buildDimensionBreakdown({
        projectScore: 36,      // 90%
        skillMatchScore: 14,   // 70%
        contentScore: 12,      // 80%
        structureScore: 15,    // 100%
        expressionScore: 6,    // 60%
    });
    assert.equal(dimensions.length, 5);
    assert.equal(strongest?.key, 'structure');
    assert.equal(strongest?.percentage, 100);
    assert.equal(weakest?.key, 'expression');
    assert.equal(weakest?.percentage, 60);
});
