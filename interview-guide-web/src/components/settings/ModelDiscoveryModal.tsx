import {useCallback, useEffect, useMemo, useState} from 'react';
import {AlertCircle, Check, Plus, RefreshCw, Search, Sparkles, X} from 'lucide-react';
import {aiConfigApi} from '../../api/aiConfig';
import {getErrorMessage} from '../../api/request';
import type {AiModelType, DiscoveredModelItem, ProviderConfigDTO, RemoteModelDiscoveryDTO,} from '../../types/aiConfig';
import {formatTokenCount, MODEL_TYPE_LABELS} from '../../pages/modelSettings';
import {Badge, Button, Modal, useToast} from '../ui';

interface ModelDiscoveryModalProps {
    open: boolean;
    provider: ProviderConfigDTO;
    onClose: () => void;
    onImported: () => void;
    onFallbackManualAdd: () => void;
}

type TypeFilter = 'ALL' | AiModelType;

export function ModelDiscoveryModal({
                                        open,
                                        provider,
                                        onClose,
                                        onImported,
                                        onFallbackManualAdd,
                                    }: ModelDiscoveryModalProps) {
    const toast = useToast();
    const [loading, setLoading] = useState(false);
    const [importing, setImporting] = useState(false);
    const [result, setResult] = useState<RemoteModelDiscoveryDTO | null>(null);
    const [errorText, setErrorText] = useState('');
    const [keyword, setKeyword] = useState('');
    const [typeFilter, setTypeFilter] = useState<TypeFilter>('ALL');
    const [onlyRecommended, setOnlyRecommended] = useState(false);
    const [selectedKeys, setSelectedKeys] = useState<Set<string>>(new Set());

    const loadRemoteModels = useCallback(async () => {
        setLoading(true);
        setErrorText('');
        try {
            const data = await aiConfigApi.discoverRemoteModels(provider.id);
            setResult(data);
            setSelectedKeys(new Set());
            const recCount = data.models.filter((m) => m.recommended && m.selectable).length;
            // 模型总数超过 12 个且存在推荐模型时，默认切到「常用推荐」降噪
            setOnlyRecommended(data.models.length > 12 && recCount > 0);
        } catch (error) {
            setResult(null);
            setErrorText(getErrorMessage(error));
        } finally {
            setLoading(false);
        }
    }, [provider.id]);

    useEffect(() => {
        if (!open) return;
        setKeyword('');
        setTypeFilter('ALL');
        setSelectedKeys(new Set());
        void loadRemoteModels();
    }, [open, loadRemoteModels]);

    const models = result?.models ?? [];

    const availableTypes = useMemo(() => {
        const set = new Set<AiModelType>();
        models.forEach((m) => set.add(m.modelType));
        return Array.from(set);
    }, [models]);

    const recommendedCount = useMemo(
        () => models.filter((m) => m.recommended).length,
        [models]
    );

    const filteredModels = useMemo(() => {
        const q = keyword.trim().toLowerCase();
        return models.filter((m) => {
            if (!q && onlyRecommended && !m.recommended) return false;
            if (typeFilter !== 'ALL' && m.modelType !== typeFilter) return false;
            if (!q) return true;
            return (
                m.modelName.toLowerCase().includes(q) ||
                m.displayName.toLowerCase().includes(q) ||
                m.group.toLowerCase().includes(q)
            );
        });
    }, [models, keyword, typeFilter, onlyRecommended]);

    const groupedModels = useMemo(() => {
        const map = new Map<string, DiscoveredModelItem[]>();
        for (const item of filteredModels) {
            const list = map.get(item.group) ?? [];
            list.push(item);
            map.set(item.group, list);
        }
        return Array.from(map.entries());
    }, [filteredModels]);

    const itemKey = (m: DiscoveredModelItem) => `${m.modelName}::${m.apiProtocol ?? ''}`;

    const toggleItem = (item: DiscoveredModelItem) => {
        if (!item.selectable || item.alreadyAdded) return;
        const key = itemKey(item);
        setSelectedKeys((prev) => {
            const next = new Set(prev);
            if (next.has(key)) next.delete(key);
            else next.add(key);
            return next;
        });
    };

    const selectableFiltered = useMemo(
        () => filteredModels.filter((m) => m.selectable && !m.alreadyAdded),
        [filteredModels]
    );

    const handleToggleAllFiltered = () => {
        const allSelected =
            selectableFiltered.length > 0 &&
            selectableFiltered.every((m) => selectedKeys.has(itemKey(m)));
        setSelectedKeys((prev) => {
            const next = new Set(prev);
            for (const m of selectableFiltered) {
                const k = itemKey(m);
                if (allSelected) next.delete(k);
                else next.add(k);
            }
            return next;
        });
    };

    const handleImport = async () => {
        const picked = models.filter(
            (m) => m.selectable && !m.alreadyAdded && selectedKeys.has(itemKey(m))
        );
        if (picked.length === 0) return;
        setImporting(true);
        try {
            const res = await aiConfigApi.batchCreateModels(provider.id, {
                models: picked.map((m) => ({
                    modelName: m.modelName,
                    displayName: m.displayName,
                    modelType: m.modelType,
                    apiProtocol: m.apiProtocol,
                    contextWindow: m.contextWindow,
                    maxOutputTokens: m.maxOutputTokens,
                    capabilities: m.capabilities ?? undefined,
                    defaultParams: m.defaultParams ?? undefined,
                })),
            });
            toast.success(
                res.skippedCount > 0
                    ? `已导入 ${res.createdCount} 个模型（跳过 ${res.skippedCount} 个已存在）`
                    : `已成功导入 ${res.createdCount} 个模型`
            );
            onImported();
            onClose();
        } catch (error) {
            toast.error(getErrorMessage(error));
        } finally {
            setImporting(false);
        }
    };

    return (
        <Modal
            open={open}
            onClose={onClose}
            title={`获取模型 · ${provider.displayName}`}
            description="勾选需要启用的模型一键导入，导入后可在顶部切换为当前生效模型"
            maxWidthClassName="max-w-2xl"
            footer={
                <div className="flex flex-wrap items-center justify-between gap-2 w-full">
                    <Button
                        variant="ghost"
                        size="sm"
                        onClick={() => {
                            onClose();
                            onFallbackManualAdd();
                        }}
                        disabled={importing}
                    >
                        <Plus className="w-3.5 h-3.5"/>
                        手动添加模型
                    </Button>
                    <div className="flex items-center gap-2">
                        <Button variant="secondary" onClick={onClose} disabled={importing}>
                            取消
                        </Button>
                        <Button
                            onClick={() => void handleImport()}
                            loading={importing}
                            disabled={selectedKeys.size === 0 || loading}
                        >
                            导入已选 ({selectedKeys.size})
                        </Button>
                    </div>
                </div>
            }
        >
            <div className="space-y-3.5">
                {/* 顶部搜索与刷新栏 */}
                <div className="flex flex-wrap items-center gap-2">
                    <div className="relative flex-1 min-w-50">
                        <Search
                            className="w-3.5 h-3.5 text-(--text-muted) absolute left-3 top-1/2 -translate-y-1/2 pointer-events-none"/>
                        <input
                            type="text"
                            value={keyword}
                            onChange={(e) => setKeyword(e.target.value)}
                            placeholder="搜索模型 ID 或系列（如 deepseek / qwen / gpt-4o）..."
                            className="w-full h-9 pl-8 pr-7 rounded-lg text-xs bg-(--surface-sunken) border border-(--border) focus:border-(--border-color-strong) text-(--text) placeholder:text-(--text-muted) focus:outline-none"
                        />
                        {keyword && (
                            <button
                                type="button"
                                onClick={() => setKeyword('')}
                                className="absolute right-2.5 top-1/2 -translate-y-1/2 text-(--text-muted) hover:text-(--text) cursor-pointer"
                            >
                                <X className="w-3.5 h-3.5"/>
                            </button>
                        )}
                    </div>
                    <Button
                        size="sm"
                        variant="secondary"
                        loading={loading}
                        onClick={() => void loadRemoteModels()}
                    >
                        <RefreshCw className="w-3.5 h-3.5"/>
                        重新拉取
                    </Button>
                </div>

                {/* 类型过滤 + 快捷全选 */}
                {!loading && models.length > 0 && (
                    <div className="flex flex-wrap items-center justify-between gap-2">
                        <div className="flex flex-wrap items-center gap-1.5">
                            {recommendedCount > 0 && recommendedCount < models.length && (
                                <button
                                    type="button"
                                    onClick={() => setOnlyRecommended((v) => !v)}
                                    className={[
                                        'h-6 px-2.5 rounded-full text-[11px] font-medium transition-colors cursor-pointer inline-flex items-center gap-1',
                                        onlyRecommended
                                            ? 'bg-(--primary) text-(--on-primary)'
                                            : 'bg-(--surface-sunken) text-(--text-subtle) hover:text-(--text)',
                                    ].join(' ')}
                                >
                                    <Sparkles className="w-3 h-3"/>
                                    {onlyRecommended ? `仅看推荐 (${recommendedCount})` : `看推荐 (${recommendedCount})`}
                                </button>
                            )}
                            <button
                                type="button"
                                onClick={() => setTypeFilter('ALL')}
                                className={[
                                    'h-6 px-2.5 rounded-full text-[11px] font-medium transition-colors cursor-pointer',
                                    typeFilter === 'ALL'
                                        ? 'bg-(--primary) text-(--on-primary)'
                                        : 'bg-(--surface-sunken) text-(--text-subtle) hover:text-(--text)',
                                ].join(' ')}
                            >
                                全部 ({models.length})
                            </button>
                            {availableTypes.map((t) => (
                                <button
                                    key={t}
                                    type="button"
                                    onClick={() => setTypeFilter(t)}
                                    className={[
                                        'h-6 px-2.5 rounded-full text-[11px] font-medium transition-colors cursor-pointer',
                                        typeFilter === t
                                            ? 'bg-(--primary) text-(--on-primary)'
                                            : 'bg-(--surface-sunken) text-(--text-subtle) hover:text-(--text)',
                                    ].join(' ')}
                                >
                                    {MODEL_TYPE_LABELS[t] ?? t}
                                </button>
                            ))}
                        </div>
                        {selectableFiltered.length > 0 && (
                            <button
                                type="button"
                                onClick={handleToggleAllFiltered}
                                className="text-xs text-(--primary) hover:underline cursor-pointer"
                            >
                                {selectableFiltered.every((m) => selectedKeys.has(itemKey(m)))
                                    ? '取消全选当前列表'
                                    : `全选当前可导入 (${selectableFiltered.length})`}
                            </button>
                        )}
                    </div>
                )}

                {/* 提示/回退横幅 */}
                {result?.notice && (
                    <div
                        className={[
                            'px-3 py-2 rounded-lg text-xs flex items-start gap-2 border',
                            result.source === 'FAILED'
                                ? 'bg-(--danger-soft) text-(--danger) border-(--danger)/25'
                                : 'bg-(--surface-sunken) text-(--text-subtle) border-(--border)',
                        ].join(' ')}
                    >
                        {result.source === 'FAILED' ? (
                            <AlertCircle className="w-4 h-4 shrink-0 mt-0.5"/>
                        ) : (
                            <Sparkles className="w-4 h-4 shrink-0 mt-0.5 text-(--primary)"/>
                        )}
                        <span>{result.notice}</span>
                    </div>
                )}

                {errorText && (
                    <div
                        className="px-3 py-2.5 rounded-lg text-xs bg-(--danger-soft) text-(--danger) border border-(--danger)/25">
                        {errorText}
                    </div>
                )}

                {/* 模型列表主体 */}
                {loading ? (
                    <div className="space-y-2 py-2 animate-pulse">
                        {[0, 1, 2, 3, 4].map((i) => (
                            <div key={i} className="h-11 rounded-lg bg-(--skeleton-bg)"/>
                        ))}
                    </div>
                ) : groupedModels.length === 0 ? (
                    <div
                        className="py-10 text-center rounded-xl bg-(--surface-sunken) border border-dashed border-(--border) space-y-2">
                        <p className="text-sm font-medium text-(--text)">没有匹配的模型</p>
                        <p className="text-xs text-(--text-muted)">
                            可调整搜索关键词，或点击左下角「手动添加模型」直接录入模型 ID。
                        </p>
                    </div>
                ) : (
                    <div className="max-h-105 overflow-y-auto pr-1 space-y-4">
                        {groupedModels.map(([groupName, groupItems]) => (
                            <div key={groupName} className="space-y-1.5">
                                <div className="flex items-center justify-between px-1">
                                    <span
                                        className="text-[11px] font-semibold uppercase tracking-wide text-(--text-muted)">
                                        {groupName}
                                    </span>
                                    <span className="text-[11px] font-mono text-(--text-muted)">
                                        {groupItems.length}
                                    </span>
                                </div>
                                <div className="space-y-1.5">
                                    {groupItems.map((item) => {
                                        const key = itemKey(item);
                                        const checked = selectedKeys.has(key);
                                        const disabled = !item.selectable || item.alreadyAdded;
                                        return (
                                            <button
                                                key={key}
                                                type="button"
                                                disabled={disabled}
                                                onClick={() => toggleItem(item)}
                                                className={[
                                                    'w-full px-3 py-2.5 rounded-xl border text-left flex items-center justify-between gap-3 transition-colors',
                                                    disabled
                                                        ? 'bg-(--surface-sunken)/60 border-(--border) opacity-65 cursor-not-allowed'
                                                        : checked
                                                            ? 'bg-(--surface-sunken) border-(--primary) cursor-pointer'
                                                            : 'bg-(--surface) border-(--border) hover:border-(--border-color-strong) cursor-pointer',
                                                ].join(' ')}
                                            >
                                                <div className="min-w-0 flex-1">
                                                    <div className="flex items-center gap-1.5 flex-wrap">
                                                        <span className="text-xs font-semibold text-(--text) truncate">
                                                            {item.displayName}
                                                        </span>
                                                        {item.recommended && (
                                                            <Badge variant="ai" className="text-[10px]">推荐</Badge>
                                                        )}
                                                        <Badge variant="neutral" className="text-[10px]">
                                                            {MODEL_TYPE_LABELS[item.modelType] ?? item.modelType}
                                                        </Badge>
                                                        {Boolean(item.capabilities?.reasoning) && (
                                                            <Badge variant="info" className="text-[10px]">推理</Badge>
                                                        )}
                                                        {Boolean(item.capabilities?.vision) && (
                                                            <Badge variant="info" className="text-[10px]">视觉</Badge>
                                                        )}
                                                        {Boolean(item.capabilities?.tools) && (
                                                            <Badge variant="neutral"
                                                                   className="text-[10px]">工具</Badge>
                                                        )}
                                                        {formatTokenCount(item.contextWindow) && (
                                                            <span className="text-[10px] font-mono text-(--text-muted)">
                                                                {formatTokenCount(item.contextWindow)}
                                                            </span>
                                                        )}
                                                    </div>
                                                    <p className="text-[11px] font-mono text-(--text-muted) truncate mt-0.5">
                                                        {item.modelName}
                                                        {item.disabledReason ? ` · ${item.disabledReason}` : ''}
                                                    </p>
                                                </div>
                                                <div className="shrink-0">
                                                    {item.alreadyAdded ? (
                                                        <Badge variant="success">已导入</Badge>
                                                    ) : !item.selectable ? (
                                                        <Badge variant="neutral">不可选</Badge>
                                                    ) : (
                                                        <span
                                                            className={[
                                                                'w-5 h-5 rounded-md border flex items-center justify-center transition-colors',
                                                                checked
                                                                    ? 'bg-(--primary) border-(--primary) text-(--on-primary)'
                                                                    : 'border-(--border-color-strong) bg-(--surface)',
                                                            ].join(' ')}
                                                        >
                                                            {checked && <Check className="w-3.5 h-3.5"/>}
                                                        </span>
                                                    )}
                                                </div>
                                            </button>
                                        );
                                    })}
                                </div>
                            </div>
                        ))}
                    </div>
                )}
            </div>
        </Modal>
    );
}