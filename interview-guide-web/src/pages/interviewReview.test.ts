import assert from 'node:assert/strict';
import test from 'node:test';
import {
    computeReviewInsights,
    filterAnswersForReview,
    type ReviewItemBase,
    sortReviewItems,
    summarizeAnswerReview,
} from './interviewReview.ts';

const SAMPLE_ITEMS: ReviewItemBase[] = [
    {
        id: 'text-1',
        type: 'text',
        status: 'EVALUATED',
        evaluateStatus: 'COMPLETED',
        overallScore: 76,
        createdAt: '2026-12-06T10:00:00Z',
    },
    {
        id: 'text-2',
        type: 'text',
        status: 'EVALUATED',
        evaluateStatus: 'COMPLETED',
        overallScore: 88,
        createdAt: '2026-12-08T10:00:00Z',
    },
    {
        id: 'text-3',
        type: 'text',
        status: 'IN_PROGRESS',
        evaluateStatus: null,
        overallScore: null,
        createdAt: '2026-12-08T12:00:00Z',
    },
    {
        id: 'voice-1',
        type: 'voice',
        status: 'COMPLETED',
        evaluateStatus: 'PROCESSING',
        overallScore: null,
        createdAt: '2026-12-08T11:00:00Z',
    },
];

test('computeReviewInsights computes best score, delta, tiers, and live counts', () => {
    const insights = computeReviewInsights(SAMPLE_ITEMS);
    assert.equal(insights.bestScore, 88);
    assert.equal(insights.latestScore, 88);
    assert.equal(insights.latestDelta, 12);
    assert.equal(insights.textCount, 3);
    assert.equal(insights.voiceCount, 1);
    assert.equal(insights.evaluatingCount, 1);
    assert.equal(insights.resumableCount, 1);
    assert.deepEqual(insights.tierCounts, {excellent: 1, good: 1, needsWork: 0});
});

test('sortReviewItems sorts by newest, score descending, and score ascending', () => {
    const byNewest = sortReviewItems(SAMPLE_ITEMS, 'newest');
    assert.equal(byNewest[0]?.id, 'text-3');

    const byScoreDesc = sortReviewItems(SAMPLE_ITEMS, 'score_desc');
    assert.deepEqual(
        byScoreDesc.slice(0, 2).map((i) => i.id),
        ['text-2', 'text-1']
    );

    const byScoreAsc = sortReviewItems(SAMPLE_ITEMS, 'score_asc');
    assert.deepEqual(
        byScoreAsc.slice(0, 2).map((i) => i.id),
        ['text-1', 'text-2']
    );
});

test('summarizeAnswerReview and filterAnswersForReview classify weak and strong answers', () => {
    const answers = [
        {questionIndex: 0, question: 'Q1', category: 'JVM', userAnswer: 'A1', score: 90, feedback: '', answeredAt: ''},
        {
            questionIndex: 1,
            question: 'Q2',
            category: 'MySQL',
            userAnswer: 'A2',
            score: 62,
            feedback: '',
            answeredAt: ''
        },
        {
            questionIndex: 2,
            question: 'Q3',
            category: 'Redis',
            userAnswer: 'A3',
            score: 78,
            feedback: '',
            answeredAt: ''
        },
    ];
    const summary = summarizeAnswerReview(answers);
    assert.equal(summary.total, 3);
    assert.equal(summary.weakCount, 1);
    assert.equal(summary.strongCount, 1);
    assert.equal(summary.averageQuestionScore, 77);
    assert.deepEqual(filterAnswersForReview(answers, 'weak').map((a) => a.questionIndex), [1]);
    assert.deepEqual(filterAnswersForReview(answers, 'strong').map((a) => a.questionIndex), [0]);
});
