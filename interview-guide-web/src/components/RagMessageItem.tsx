import {memo} from 'react';
import ReactMarkdown, {type Components} from 'react-markdown';
import remarkGfm from 'remark-gfm';
import {BookmarkPlus, Check, ChevronDown, Copy, FileText, Loader2, RotateCcw, Sparkles} from 'lucide-react';
import type {RagSourceCitation, RagStreamStage} from '../api/ragChat';
import CodeBlock from './CodeBlock';
import {formatRagMarkdown} from '../pages/knowledgeQa';

// 模块级常量：避免每次渲染重建 components 对象导致 ReactMarkdown 卸载重挂载代码块，
// 配合 memo 可让历史消息在流式输出期间 0 次重渲染。
const MARKDOWN_COMPONENTS: Components = {
    h1: ({children}) => <h1 className="text-lg font-bold text-(--text) mt-4 mb-2">{children}</h1>,
    h2: ({children}) => <h2 className="text-base font-bold text-(--text) mt-4 mb-1.5">{children}</h2>,
    h3: ({children}) => <h3 className="text-sm sm:text-[15px] font-semibold text-(--text) mt-3 mb-1">{children}</h3>,
    p: ({children}) => <p className="text-(--text) leading-7">{children}</p>,
    ul: ({children}) => <ul className="list-disc pl-5 space-y-1.5 text-(--text)">{children}</ul>,
    ol: ({children}) => <ol className="list-decimal pl-5 space-y-1.5 text-(--text)">{children}</ol>,
    li: ({children}) => <li className="leading-7">{children}</li>,
    strong: ({children}) => <strong className="font-semibold text-(--text)">{children}</strong>,
    blockquote: ({children}) => (
        <blockquote className="border-l-2 border-(--border-color-strong) pl-4 py-0.5 text-(--text-subtle) my-3">
            {children}
        </blockquote>
    ),
    a: ({href, children}) => (
        <a href={href} target="_blank" rel="noopener noreferrer" className="text-(--info) underline underline-offset-2">
            {children}
        </a>
    ),
    table: ({children}) => (
        <div className="overflow-x-auto my-3 rounded-xl border border-(--border)">
            <table className="w-full text-xs sm:text-sm border-collapse">{children}</table>
        </div>
    ),
    th: ({children}) => (
        <th className="border-b border-(--border) bg-(--surface-sunken) px-3 py-2 text-left font-semibold text-(--text)">
            {children}
        </th>
    ),
    td: ({children}) => <td className="border-t border-(--border) px-3 py-2 text-(--text-subtle)">{children}</td>,
    code: ({className, children}) => {
        const match = /language-(\w+)/.exec(className || '');
        if (!match) {
            return (
                <code
                    className="px-1.5 py-0.5 rounded-md bg-(--surface-sunken) border border-(--border) font-mono text-[13px] text-(--text)">
                    {children}
                </code>
            );
        }
        return <CodeBlock language={match[1]}>{String(children).replace(/\n$/, '')}</CodeBlock>;
    },
    pre: ({children}) => <>{children}</>,
};

export interface RagMessageItemProps {
    index: number;
    type: 'user' | 'assistant';
    content: string;
    timeLabel: string;
    sources?: RagSourceCitation[];
    failed?: boolean;
    retryQuestion?: string;
    isStreamingLast: boolean;
    streamStage: { stage: RagStreamStage; hitCount?: number } | null;
    copied: boolean;
    sourcesExpanded: boolean;
    savingAsQuestion?: boolean;
    onCopy: (content: string, index: number) => void;
    onRetry?: (question: string) => void;
    onToggleSources: (index: number) => void;
    onSaveAsQuestion?: (index: number) => void;
}

export const RagMessageItem = memo(function RagMessageItem({
                                                               index,
                                                               type,
                                                               content,
                                                               timeLabel,
                                                               sources,
                                                               failed,
                                                               retryQuestion,
                                                               isStreamingLast,
                                                               streamStage,
                                                               copied,
                                                               sourcesExpanded,
                                                               savingAsQuestion,
                                                               onCopy,
                                                               onRetry,
                                                               onToggleSources,
                                                               onSaveAsQuestion,
                                                           }: RagMessageItemProps) {
    if (type === 'user') {
        return (
            <div className="max-w-3xl mx-auto px-1 sm:px-2 pb-6 first:pt-6">
                <div className="flex justify-end">
                    <div className="max-w-[85%] sm:max-w-[78%] space-y-1">
                        <div
                            className="rounded-2xl rounded-tr-sm px-4 py-3 bg-(--primary) text-(--on-primary) shadow-(--shadow-xs)">
                            <p className="whitespace-pre-wrap leading-relaxed text-sm sm:text-[15px]">{content}</p>
                        </div>
                        <div className="text-right font-mono text-[10px] text-(--text-muted) tabular-nums pr-1">
                            {timeLabel}
                        </div>
                    </div>
                </div>
            </div>
        );
    }

    return (
        <div className="max-w-3xl mx-auto px-1 sm:px-2 pb-6 first:pt-6">
            <div className="flex items-start gap-3.5">
                <div
                    className="w-7 h-7 rounded-lg flex items-center justify-center text-white shrink-0 mt-0.5 shadow-(--shadow-xs)"
                    style={{background: 'var(--gradient-ai)'}}
                >
                    <Sparkles className="w-3.5 h-3.5"/>
                </div>
                <div className="min-w-0 flex-1 space-y-2">
                    {content ? (
                        <div className="text-sm sm:text-[15px] leading-7 space-y-3 text-(--text) break-words">
                            <ReactMarkdown remarkPlugins={[remarkGfm]} components={MARKDOWN_COMPONENTS}>
                                {formatRagMarkdown(content)}
                            </ReactMarkdown>
                            {isStreamingLast && (
                                <span
                                    className="inline-block w-1.5 h-4 align-middle rounded-full ml-1 animate-pulse"
                                    style={{background: 'var(--gradient-ai)'}}
                                />
                            )}
                        </div>
                    ) : (
                        <div className="inline-flex items-center gap-2 py-1 text-xs text-(--text-muted)">
                            <Loader2 className="w-3.5 h-3.5 animate-spin"/>
                            {streamStage?.stage === 'rewriting'
                                ? '正在结合上下文理解问题...'
                                : streamStage?.stage === 'generating'
                                    ? `已命中 ${streamStage.hitCount ?? 0} 个相关片段，正在组织回答...`
                                    : '正在混合检索知识库片段...'}
                        </div>
                    )}

                    {!isStreamingLast && sources && sources.length > 0 && (
                        <div
                            className="mt-2 rounded-xl border border-(--border) bg-(--surface-sunken)/60 p-2.5 space-y-2">
                            <button
                                type="button"
                                onClick={() => onToggleSources(index)}
                                className="w-full flex items-center justify-between text-xs font-medium text-(--text-subtle) hover:text-(--text) cursor-pointer"
                            >
                                <span className="inline-flex items-center gap-1.5">
                                    <FileText className="w-3.5 h-3.5"/>
                                    参考来源（{sources.length} 个片段）
                                </span>
                                <ChevronDown
                                    className={`w-3.5 h-3.5 transition-transform ${sourcesExpanded ? 'rotate-180' : ''}`}/>
                            </button>
                            {sourcesExpanded && (
                                <div className="space-y-2 pt-1">
                                    {sources.map((src) => (
                                        <div key={src.ref}
                                             className="rounded-lg border border-(--border) bg-(--surface) p-2.5 text-xs space-y-1">
                                            <div className="flex items-center justify-between gap-2 text-(--text)">
                                                <span className="font-semibold truncate">
                                                    [{src.ref}] {src.knowledgeBaseName}
                                                    {src.chunkIndex != null && src.totalChunks != null
                                                        ? ` · 片段 ${src.chunkIndex + 1}/${src.totalChunks}` : ''}
                                                </span>
                                                {src.score != null && (
                                                    <span
                                                        className="font-mono text-[11px] text-(--text-muted) shrink-0">
                                                        相关度 {(src.score * 100).toFixed(0)}%
                                                    </span>
                                                )}
                                            </div>
                                            <p className="text-(--text-subtle) leading-relaxed whitespace-pre-wrap line-clamp-4">
                                                {src.excerpt}
                                            </p>
                                        </div>
                                    ))}
                                </div>
                            )}
                        </div>
                    )}

                    {!isStreamingLast && content && (
                        <div className="flex flex-wrap items-center gap-2 pt-1">
                            <button
                                type="button"
                                onClick={() => onCopy(content, index)}
                                className="inline-flex items-center gap-1 px-2 py-1 rounded-lg text-xs text-(--text-muted) hover:text-(--text) hover:bg-(--surface-sunken) transition-colors cursor-pointer"
                            >
                                {copied ? <><Check className="w-3.5 h-3.5 text-(--success)"/>已复制</> : <><Copy
                                    className="w-3.5 h-3.5"/>复制回答</>}
                            </button>
                            {!failed && onSaveAsQuestion && (
                                <button
                                    type="button"
                                    disabled={savingAsQuestion}
                                    onClick={() => onSaveAsQuestion(index)}
                                    className="inline-flex items-center gap-1 px-2 py-1 rounded-lg text-xs text-(--text-muted) hover:text-(--text) hover:bg-(--surface-sunken) transition-colors disabled:opacity-50 cursor-pointer"
                                    title="将该问答沉淀为知识库面试题"
                                >
                                    <BookmarkPlus className="w-3.5 h-3.5"/>
                                    {savingAsQuestion ? '保存中...' : '沉淀为面试题'}
                                </button>
                            )}
                            {failed && retryQuestion && onRetry && (
                                <button
                                    type="button"
                                    onClick={() => onRetry(retryQuestion)}
                                    className="inline-flex items-center gap-1 px-2 py-1 rounded-lg text-xs text-(--danger) hover:bg-(--danger-soft) transition-colors cursor-pointer"
                                >
                                    <RotateCcw className="w-3.5 h-3.5"/>
                                    重试
                                </button>
                            )}
                            <span className="font-mono text-[11px] text-(--text-muted) tabular-nums">{timeLabel}</span>
                        </div>
                    )}
                </div>
            </div>
        </div>
    );
});

export default RagMessageItem;
