import {useCallback, useEffect, useMemo, useState} from 'react';
import {
    Activity,
    Check,
    Copy,
    Edit3,
    Globe,
    KeyRound,
    Layers,
    Lock,
    Plus,
    Search,
    Server,
    Sparkles,
    Star,
    Trash2,
    X,
} from 'lucide-react';
import {aiConfigApi} from '../../api/aiConfig';
import {getErrorMessage} from '../../api/request';
import type {
    AiModelDTO,
    AiModelType,
    ProtocolDescriptor,
    ProviderConfigDTO,
    ProviderTestStatus,
} from '../../types/aiConfig';
import {VENDOR_META} from '../../utils/aiConfigValidation';
import {
    filterAndSortModels,
    filterProviders,
    formatProtocolShortLabel,
    formatTokenCount,
    getVendorShortBadge,
    MODEL_TYPE_LABELS,
    type ModelTypeFilter,
    type ProviderScopeFilter,
} from '../../pages/modelSettings';
import {Badge, Button, Modal, Switch, useToast} from '../ui';
import {ModelFormModal} from './ModelFormModal';
import {ModelDiscoveryModal} from './ModelDiscoveryModal';

interface ProviderWorkspacePanelProps {
    providers: ProviderConfigDTO[];
    protocols: ProtocolDescriptor[];
    loading: boolean;
    isAdmin: boolean;
    selectedProviderId: number | null;
    activeModelIdsByType: Partial<Record<AiModelType, number>>;
    switchingKey: string | null;
    onSelectProvider: (id: number) => void;
    onAddProvider: () => void;
    onEditProvider: (provider: ProviderConfigDTO) => void;
    onActivateModel: (type: AiModelType, modelId: number) => void;
    onChanged: () => void;
    autoOpenDiscoveryForId?: number | null;
    onAutoOpenDiscoveryHandled?: () => void;
}

const SCOPE_TABS: { value: ProviderScopeFilter; label: string }[] = [
    {value: 'ALL', label: '全部'},
    {value: 'USER', label: '我的'},
    {value: 'SYSTEM', label: '系统'},
];

const TEST_STATUS_META: Record<
    ProviderTestStatus,
    { label: string; variant: 'neutral' | 'success' | 'danger'; dotClass: string }
> = {
    UNTESTED: {label: '未测试', variant: 'neutral', dotClass: 'bg-(--text-disabled)'},
    SUCCESS: {label: '连通正常', variant: 'success', dotClass: 'bg-(--success)'},
    FAILED: {label: '连通异常', variant: 'danger', dotClass: 'bg-(--danger)'},
};

const MODEL_TYPE_TONE: Record<AiModelType, 'info' | 'neutral' | 'success' | 'warning' | 'ai'> = {
    CHAT: 'ai',
    EMBEDDING: 'neutral',
    ASR: 'info',
    TTS: 'success',
    RERANK: 'warning',
    IMAGE: 'warning',
};

export function ProviderWorkspacePanel({
                                           providers,
                                           protocols,
                                           loading,
                                           isAdmin,
                                           selectedProviderId,
                                           activeModelIdsByType,
                                           switchingKey,
                                           onSelectProvider,
                                           onAddProvider,
                                           onEditProvider,
                                           onActivateModel,
                                           onChanged,
                                           autoOpenDiscoveryForId = null,
                                           onAutoOpenDiscoveryHandled,
                                       }: ProviderWorkspacePanelProps) {
    const toast = useToast();

    // 左侧筛选
    const [scopeFilter, setScopeFilter] = useState<ProviderScopeFilter>('ALL');
    const [providerKeyword, setProviderKeyword] = useState('');

    // 右侧模型目录
    const [models, setModels] = useState<AiModelDTO[]>([]);
    const [loadingModels, setLoadingModels] = useState(false);
    const [modelTypeFilter, setModelTypeFilter] = useState<ModelTypeFilter>('ALL');
    const [modelKeyword, setModelKeyword] = useState('');

    // 操作状态
    const [testingProviderId, setTestingProviderId] = useState<number | null>(null);
    const [togglingProviderId, setTogglingProviderId] = useState<number | null>(null);
    const [busyModelId, setBusyModelId] = useState<number | null>(null);
    const [copiedUrl, setCopiedUrl] = useState(false);

    // 弹窗状态
    const [deletingProvider, setDeletingProvider] = useState<ProviderConfigDTO | null>(null);
    const [deletingProviderBusy, setDeletingProviderBusy] = useState(false);
    const [modelFormOpen, setModelFormOpen] = useState(false);
    const [discoveryModalOpen, setDiscoveryModalOpen] = useState(false);

    useEffect(() => {
        if (autoOpenDiscoveryForId != null && selectedProviderId === autoOpenDiscoveryForId) {
            setDiscoveryModalOpen(true);
            onAutoOpenDiscoveryHandled?.();
        }
    }, [autoOpenDiscoveryForId, selectedProviderId, onAutoOpenDiscoveryHandled]);
    const [editingModel, setEditingModel] = useState<AiModelDTO | null>(null);
    const [deletingModel, setDeletingModel] = useState<AiModelDTO | null>(null);
    const [deletingModelBusy, setDeletingModelBusy] = useState(false);

    // 普通用户强制只看个人作用域，杜绝系统供应商信息泄露
    const effectiveScopeFilter: ProviderScopeFilter = isAdmin ? scopeFilter : 'USER';

    const filteredProviders = useMemo(
        () => filterProviders(providers, effectiveScopeFilter, providerKeyword),
        [providers, effectiveScopeFilter, providerKeyword],
    );

    const activeProvider = useMemo(() => {
        if (filteredProviders.length === 0) return null;
        return (
            filteredProviders.find((p) => p.id === selectedProviderId)
            ?? filteredProviders[0]
        );
    }, [filteredProviders, selectedProviderId]);

    // 确保筛选后选中 ID 与当前列表对齐
    useEffect(() => {
        if (activeProvider && activeProvider.id !== selectedProviderId) {
            onSelectProvider(activeProvider.id);
        }
    }, [activeProvider, selectedProviderId, onSelectProvider]);

    const loadModels = useCallback(async (providerId: number) => {
        setLoadingModels(true);
        try {
            const list = await aiConfigApi.listModelsByProvider(providerId);
            setModels(list);
        } catch (error) {
            toast.error(getErrorMessage(error));
            setModels([]);
        } finally {
            setLoadingModels(false);
        }
    }, [toast]);

    useEffect(() => {
        setModelTypeFilter('ALL');
        setModelKeyword('');
        if (activeProvider) {
            void loadModels(activeProvider.id);
        } else {
            setModels([]);
        }
    }, [activeProvider?.id, loadModels]);

    const availableTypesInProvider = useMemo(() => {
        const set = new Set<AiModelType>();
        models.forEach((m) => set.add(m.modelType));
        return Array.from(set);
    }, [models]);

    const filteredModels = useMemo(
        () => filterAndSortModels(models, modelTypeFilter, modelKeyword),
        [models, modelTypeFilter, modelKeyword],
    );

    const scopeCounts = useMemo(() => ({
        ALL: providers.length,
        USER: providers.filter((p) => p.scope === 'USER').length,
        SYSTEM: providers.filter((p) => p.scope === 'SYSTEM').length,
    }), [providers]);

    const canManage = (provider: ProviderConfigDTO) => provider.scope === 'USER' || isAdmin;

    const handleCopyBaseUrl = async (url: string) => {
        try {
            await navigator.clipboard.writeText(url);
            setCopiedUrl(true);
            toast.success('已复制 Base URL');
            window.setTimeout(() => setCopiedUrl(false), 1600);
        } catch {
            toast.error('复制失败，请手动复制');
        }
    };

    const handleToggleProviderEnabled = async (provider: ProviderConfigDTO, next: boolean) => {
        setTogglingProviderId(provider.id);
        try {
            await aiConfigApi.setProviderEnabled(provider.id, next);
            toast.success(next ? `已启用「${provider.displayName}」` : `已停用「${provider.displayName}」`);
            onChanged();
        } catch (error) {
            toast.error(getErrorMessage(error));
        } finally {
            setTogglingProviderId(null);
        }
    };

    const handleTestProvider = async (provider: ProviderConfigDTO) => {
        setTestingProviderId(provider.id);
        try {
            const result = await aiConfigApi.testProvider(provider.id);
            if (result.success) {
                toast.success(
                    `连通正常${result.model ? `（${result.model}）` : ''}：${result.message}`,
                );
            } else {
                toast.error(`探活失败：${result.message}`);
            }
            onChanged();
        } catch (error) {
            toast.error(getErrorMessage(error));
        } finally {
            setTestingProviderId(null);
        }
    };

    const handleConfirmDeleteProvider = async () => {
        if (!deletingProvider) return;
        setDeletingProviderBusy(true);
        try {
            await aiConfigApi.deleteProvider(deletingProvider.id);
            toast.success(`已删除供应商「${deletingProvider.displayName}」`);
            setDeletingProvider(null);
            onChanged();
        } catch (error) {
            toast.error(getErrorMessage(error));
        } finally {
            setDeletingProviderBusy(false);
        }
    };

    const handleToggleModelEnabled = async (model: AiModelDTO, enabled: boolean) => {
        setBusyModelId(model.id);
        try {
            await aiConfigApi.setModelEnabled(model.id, enabled);
            toast.success(enabled ? `已启用「${model.displayName}」` : `已停用「${model.displayName}」`);
            if (activeProvider) await loadModels(activeProvider.id);
            onChanged();
        } catch (error) {
            toast.error(getErrorMessage(error));
        } finally {
            setBusyModelId(null);
        }
    };

    const handleTestModel = async (provider: ProviderConfigDTO, model: AiModelDTO) => {
        setBusyModelId(model.id);
        try {
            const res = await aiConfigApi.testProvider(provider.id, model.id);
            if (res.success) {
                toast.success(`${model.displayName} 连通正常：${res.message}`);
            } else {
                toast.error(`${model.displayName} 探活失败：${res.message}`);
            }
            onChanged();
        } catch (error) {
            toast.error(getErrorMessage(error));
        } finally {
            setBusyModelId(null);
        }
    };

    const handleSetSystemDefault = async (model: AiModelDTO) => {
        setBusyModelId(model.id);
        try {
            await aiConfigApi.setSystemDefaultModel(model.id);
            toast.success(`已将 ${model.displayName} 设为 ${model.modelType} 系统默认模型`);
            if (activeProvider) await loadModels(activeProvider.id);
            onChanged();
        } catch (error) {
            toast.error(getErrorMessage(error));
        } finally {
            setBusyModelId(null);
        }
    };

    const handleConfirmDeleteModel = async () => {
        if (!deletingModel || !activeProvider) return;
        setDeletingModelBusy(true);
        try {
            await aiConfigApi.deleteModel(deletingModel.id);
            toast.success(`已删除模型「${deletingModel.displayName}」`);
            setDeletingModel(null);
            await loadModels(activeProvider.id);
            onChanged();
        } catch (error) {
            toast.error(getErrorMessage(error));
        } finally {
            setDeletingModelBusy(false);
        }
    };

    if (loading) {
        return (
            <div className="grid grid-cols-1 lg:grid-cols-12 gap-5">
                <div
                    className="lg:col-span-4 rounded-2xl border border-(--border) bg-(--surface) p-4 space-y-2.5 animate-pulse">
                    <div className="h-9 rounded-xl bg-(--skeleton-bg)"/>
                    <div className="h-14 rounded-xl bg-(--skeleton-bg)"/>
                    <div className="h-14 rounded-xl bg-(--skeleton-bg)"/>
                    <div className="h-14 rounded-xl bg-(--skeleton-bg)"/>
                </div>
                <div
                    className="lg:col-span-8 rounded-2xl border border-(--border) bg-(--surface) p-6 space-y-4 animate-pulse">
                    <div className="h-7 w-48 rounded-lg bg-(--skeleton-bg)"/>
                    <div className="h-20 rounded-xl bg-(--skeleton-bg)"/>
                    <div className="h-14 rounded-xl bg-(--skeleton-bg)"/>
                    <div className="h-14 rounded-xl bg-(--skeleton-bg)"/>
                </div>
            </div>
        );
    }

    if (providers.length === 0) {
        return (
            <div
                className="rounded-2xl border border-dashed border-(--border-color-strong) bg-(--surface) px-6 py-14 text-center space-y-4">
                <div
                    className="w-11 h-11 mx-auto rounded-2xl bg-(--surface-sunken) border border-(--border) flex items-center justify-center text-(--text)">
                    <Server className="w-5 h-5"/>
                </div>
                <div className="space-y-1 max-w-md mx-auto">
                    <h3 className="text-base font-semibold text-(--text)">
                        {isAdmin ? '还没有配置任何模型供应商' : '还没有配置个人模型供应商'}
                    </h3>
                    <p className="text-xs text-(--text-muted) leading-relaxed">
                        {isAdmin
                            ? '支持 OpenAI、Anthropic、DeepSeek、阿里云百炼、Ollama 及自定义兼容端点，接入后即可配置专属模型目录。'
                            : '当前将自动使用平台默认模型；如需使用自己的 API Key，可新增个人供应商并配置专属模型。'}
                    </p>
                </div>
                <Button variant="ai" onClick={onAddProvider}>
                    <Plus className="w-4 h-4"/>
                    添加第一个供应商
                </Button>
            </div>
        );
    }

    const writable = activeProvider ? canManage(activeProvider) : false;
    const activeTestMeta = activeProvider
        ? TEST_STATUS_META[activeProvider.lastTestStatus ?? 'UNTESTED']
        : TEST_STATUS_META.UNTESTED;

    return (
        <div className="grid grid-cols-1 lg:grid-cols-12 gap-5 items-start">
            {/* ==================== 左栏：供应商列表 ==================== */}
            <section
                aria-label="供应商列表"
                className="lg:col-span-4 rounded-2xl border border-(--border) bg-(--surface) overflow-hidden"
            >
                <div className="p-3.5 border-b border-(--border) space-y-2.5">
                    <div className="relative">
                        <Search
                            className="w-3.5 h-3.5 text-(--text-muted) absolute left-3 top-1/2 -translate-y-1/2 pointer-events-none"/>
                        <input
                            type="text"
                            value={providerKeyword}
                            onChange={(e) => setProviderKeyword(e.target.value)}
                            placeholder="搜索供应商、编码或协议..."
                            aria-label="搜索供应商"
                            className="w-full h-9 pl-8 pr-7 rounded-xl text-xs bg-(--surface-sunken) border border-transparent focus:border-(--border-color-strong) focus:bg-(--surface) text-(--text) placeholder:text-(--text-muted) focus:outline-none transition-colors"
                        />
                        {providerKeyword && (
                            <button
                                type="button"
                                onClick={() => setProviderKeyword('')}
                                aria-label="清空搜索"
                                className="absolute right-2.5 top-1/2 -translate-y-1/2 text-(--text-muted) hover:text-(--text) cursor-pointer"
                            >
                                <X className="w-3.5 h-3.5"/>
                            </button>
                        )}
                    </div>

                    {isAdmin && (
                        <div className="flex items-center gap-1">
                            {SCOPE_TABS.map((tab) => {
                                const selected = scopeFilter === tab.value;
                                return (
                                    <button
                                        key={tab.value}
                                        type="button"
                                        onClick={() => setScopeFilter(tab.value)}
                                        className={[
                                            'flex-1 h-7 px-2 rounded-lg text-xs font-medium inline-flex items-center justify-center gap-1.5 transition-colors cursor-pointer whitespace-nowrap',
                                            selected
                                                ? 'bg-(--surface-sunken) text-(--text) font-semibold'
                                                : 'text-(--text-muted) hover:text-(--text) hover:bg-(--state-hover-overlay)',
                                        ].join(' ')}
                                    >
                                        <span>{tab.label}</span>
                                        <span className="font-mono text-[11px] tabular-nums opacity-70">
                                            {scopeCounts[tab.value]}
                                        </span>
                                    </button>
                                );
                            })}
                        </div>
                    )}
                </div>

                {filteredProviders.length === 0 ? (
                    <div className="px-4 py-10 text-center space-y-2">
                        <p className="text-xs text-(--text-muted)">当前筛选下没有匹配的供应商</p>
                        <Button
                            size="sm"
                            variant="ghost"
                            onClick={() => {
                                setScopeFilter(isAdmin ? 'ALL' : 'USER');
                                setProviderKeyword('');
                            }}
                        >
                            重置筛选
                        </Button>
                    </div>
                ) : (
                    <div className="p-2 space-y-1 max-h-135 overflow-y-auto scrollbar-thin">
                        {filteredProviders.map((provider) => {
                            const isSelected = activeProvider?.id === provider.id;
                            const statusMeta = TEST_STATUS_META[provider.lastTestStatus ?? 'UNTESTED'];
                            return (
                                <button
                                    key={provider.id}
                                    type="button"
                                    onClick={() => onSelectProvider(provider.id)}
                                    aria-current={isSelected ? 'true' : undefined}
                                    className={[
                                        'w-full text-left px-3 py-2.5 rounded-xl border transition-colors flex items-center gap-3 cursor-pointer',
                                        isSelected
                                            ? 'bg-(--surface-sunken) border-(--border-color-strong)'
                                            : 'bg-transparent border-transparent hover:bg-(--state-hover-overlay)',
                                        !provider.enabled ? 'opacity-65' : '',
                                    ].join(' ')}
                                >
                                    <div
                                        className={[
                                            'w-9 h-9 rounded-lg border text-[11px] font-mono font-semibold flex items-center justify-center shrink-0',
                                            isSelected
                                                ? 'bg-(--primary) text-(--on-primary) border-(--primary)'
                                                : 'bg-(--surface-sunken) text-(--text-subtle) border-(--border)',
                                        ].join(' ')}
                                    >
                                        {getVendorShortBadge(provider.vendorType)}
                                    </div>

                                    <div className="min-w-0 flex-1">
                                        <div className="flex items-center justify-between gap-2">
                                            <span className="text-sm font-semibold text-(--text) truncate">
                                                {provider.displayName}
                                            </span>
                                            <span
                                                title={statusMeta.label}
                                                className={`w-2 h-2 rounded-full shrink-0 ${statusMeta.dotClass}`}
                                            />
                                        </div>
                                        <div
                                            className="flex items-center gap-1.5 mt-0.5 text-[11px] text-(--text-muted)">
                                            <span className="font-mono truncate">{provider.providerCode}</span>
                                            <span>·</span>
                                            <span className="shrink-0">
                                                {provider.scope === 'USER' ? 'BYOK' : '系统'}
                                            </span>
                                            {!provider.enabled && (
                                                <>
                                                    <span>·</span>
                                                    <span className="text-(--warning) shrink-0">已停用</span>
                                                </>
                                            )}
                                        </div>
                                    </div>
                                </button>
                            );
                        })}
                    </div>
                )}

                <div className="p-2.5 border-t border-(--border)">
                    <button
                        type="button"
                        onClick={onAddProvider}
                        className="w-full h-9 rounded-xl border border-dashed border-(--border-color-strong) text-xs font-medium text-(--text-subtle) hover:text-(--text) hover:bg-(--surface-sunken) inline-flex items-center justify-center gap-1.5 transition-colors cursor-pointer"
                    >
                        <Plus className="w-3.5 h-3.5"/>
                        接入新供应商
                    </button>
                </div>
            </section>

            {/* ==================== 右栏：选中供应商详情 + 模型目录 ==================== */}
            <section
                aria-label="供应商详情与模型目录"
                className="lg:col-span-8 rounded-2xl border border-(--border) bg-(--surface) overflow-hidden"
            >
                {activeProvider ? (
                    <>
                        {/* A. 供应商头部信息与操作 */}
                        <div className="p-5 sm:p-6 border-b border-(--border) space-y-4">
                            <div className="flex flex-wrap items-start justify-between gap-4">
                                <div className="flex items-start gap-3 min-w-0">
                                    <div
                                        className="w-10 h-10 rounded-xl bg-(--surface-sunken) border border-(--border) text-xs font-mono font-bold text-(--text) flex items-center justify-center shrink-0">
                                        {getVendorShortBadge(activeProvider.vendorType)}
                                    </div>
                                    <div className="min-w-0">
                                        <div className="flex items-center gap-2 flex-wrap">
                                            <h2 className="text-lg font-bold text-(--text) tracking-tight truncate">
                                                {activeProvider.displayName}
                                            </h2>
                                            <Badge variant={activeProvider.scope === 'USER' ? 'ai' : 'neutral'}>
                                                {activeProvider.scope === 'USER' ? '个人 BYOK' : '系统全局'}
                                            </Badge>
                                            {!writable && (
                                                <Badge variant="neutral">
                                                    <Lock className="w-3 h-3"/>
                                                    只读
                                                </Badge>
                                            )}
                                        </div>
                                        <p className="text-xs font-mono text-(--text-muted) mt-1 truncate">
                                            {activeProvider.providerCode} · {VENDOR_META[activeProvider.vendorType]?.label ?? activeProvider.vendorType}
                                        </p>
                                    </div>
                                </div>

                                <div className="flex items-center gap-2 flex-wrap">
                                    <Button
                                        size="sm"
                                        variant="secondary"
                                        loading={testingProviderId === activeProvider.id}
                                        onClick={() => void handleTestProvider(activeProvider)}
                                    >
                                        <Activity className="w-3.5 h-3.5"/>
                                        测试连通
                                    </Button>

                                    {writable && (
                                        <>
                                            <Button
                                                size="sm"
                                                variant="ghost"
                                                onClick={() => onEditProvider(activeProvider)}
                                            >
                                                <Edit3 className="w-3.5 h-3.5"/>
                                                编辑
                                            </Button>
                                            <Button
                                                size="sm"
                                                variant="ghost"
                                                aria-label="删除供应商"
                                                onClick={() => setDeletingProvider(activeProvider)}
                                            >
                                                <Trash2 className="w-3.5 h-3.5 text-(--danger)"/>
                                            </Button>
                                            <div className="pl-1.5 border-l border-(--border)">
                                                <Switch
                                                    checked={activeProvider.enabled}
                                                    disabled={togglingProviderId === activeProvider.id}
                                                    onChange={(checked) => void handleToggleProviderEnabled(activeProvider, checked)}
                                                    label={`启停 ${activeProvider.displayName}`}
                                                />
                                            </div>
                                        </>
                                    )}
                                </div>
                            </div>

                            {/* 连接元数据一览条（单层通透，无多盒嵌套） */}
                            <div
                                className="rounded-xl bg-(--surface-sunken) px-4 py-3 grid grid-cols-1 sm:grid-cols-2 gap-x-6 gap-y-3 text-xs">
                                <div className="min-w-0 space-y-1">
                                    <div className="flex items-center gap-1.5 text-(--text-muted)">
                                        <Globe className="w-3.5 h-3.5 shrink-0"/>
                                        <span>接口地址 (Base URL)</span>
                                    </div>
                                    <div className="flex items-center gap-1.5">
                                        <span
                                            className="font-mono text-(--text) truncate"
                                            title={activeProvider.baseUrl}
                                        >
                                            {activeProvider.baseUrl}
                                        </span>
                                        <button
                                            type="button"
                                            onClick={() => void handleCopyBaseUrl(activeProvider.baseUrl)}
                                            aria-label="复制接口地址"
                                            className="p-1 rounded text-(--text-muted) hover:text-(--text) hover:bg-(--surface) shrink-0 cursor-pointer"
                                        >
                                            {copiedUrl ? (
                                                <Check className="w-3 h-3 text-(--success)"/>
                                            ) : (
                                                <Copy className="w-3 h-3"/>
                                            )}
                                        </button>
                                    </div>
                                </div>

                                <div className="min-w-0 space-y-1">
                                    <div className="flex items-center gap-1.5 text-(--text-muted)">
                                        <KeyRound className="w-3.5 h-3.5 shrink-0"/>
                                        <span>凭据与连通状态</span>
                                    </div>
                                    <div className="flex items-center gap-2 flex-wrap">
                                        <span className="font-mono text-(--text)">
                                            {activeProvider.hasApiKey
                                                ? (activeProvider.apiKeyMask ?? '已配置密钥')
                                                : '未配置密钥'}
                                        </span>
                                        <Badge variant={activeTestMeta.variant}>{activeTestMeta.label}</Badge>
                                        <span className="font-mono text-[11px] text-(--text-muted) tabular-nums">
                                            {Math.round((activeProvider.timeoutMs ?? 60000) / 1000)}s · 重试 {activeProvider.maxRetries ?? 0}
                                        </span>
                                    </div>
                                </div>

                                <div
                                    className="sm:col-span-2 flex items-center flex-wrap gap-1.5 pt-2 border-t border-(--border)">
                                    <span className="text-(--text-muted) mr-1">支持协议：</span>
                                    {activeProvider.supportedProtocols.map((protocol) => {
                                        const isDefault = protocol === activeProvider.defaultProtocol;
                                        return (
                                            <span
                                                key={protocol}
                                                className={[
                                                    'inline-flex items-center gap-1 px-2 py-0.5 rounded-md text-[11px] font-mono border',
                                                    isDefault
                                                        ? 'bg-(--surface) border-(--border-color-strong) text-(--text) font-medium'
                                                        : 'bg-transparent border-(--border) text-(--text-subtle)',
                                                ].join(' ')}
                                            >
                                                {formatProtocolShortLabel(protocol)}
                                                {isDefault &&
                                                    <span className="text-[10px] text-(--text-muted)">默认</span>}
                                            </span>
                                        );
                                    })}
                                </div>
                            </div>
                        </div>

                        {/* B. 同屏模型目录 */}
                        <div className="p-5 sm:p-6 space-y-4">
                            <div className="flex flex-wrap items-center justify-between gap-3">
                                <div className="flex items-center gap-2 flex-wrap">
                                    <h3 className="text-sm font-semibold text-(--text) inline-flex items-center gap-1.5">
                                        <Layers className="w-4 h-4 text-(--text-muted)"/>
                                        模型目录
                                    </h3>
                                    <Badge variant="neutral" className="font-mono tabular-nums">
                                        {models.length}
                                    </Badge>

                                    {availableTypesInProvider.length > 1 && (
                                        <div className="flex items-center gap-1 ml-1">
                                            <button
                                                type="button"
                                                onClick={() => setModelTypeFilter('ALL')}
                                                className={[
                                                    'h-6 px-2 rounded-full text-[11px] font-medium transition-colors cursor-pointer',
                                                    modelTypeFilter === 'ALL'
                                                        ? 'bg-(--primary) text-(--on-primary)'
                                                        : 'bg-(--surface-sunken) text-(--text-subtle) hover:text-(--text)',
                                                ].join(' ')}
                                            >
                                                全部
                                            </button>
                                            {availableTypesInProvider.map((type) => (
                                                <button
                                                    key={type}
                                                    type="button"
                                                    onClick={() => setModelTypeFilter(type)}
                                                    className={[
                                                        'h-6 px-2 rounded-full text-[11px] font-medium transition-colors cursor-pointer',
                                                        modelTypeFilter === type
                                                            ? 'bg-(--primary) text-(--on-primary)'
                                                            : 'bg-(--surface-sunken) text-(--text-subtle) hover:text-(--text)',
                                                    ].join(' ')}
                                                >
                                                    {MODEL_TYPE_LABELS[type] ?? type}
                                                </button>
                                            ))}
                                        </div>
                                    )}
                                </div>

                                <div className="flex items-center gap-2">
                                    {models.length >= 6 && (
                                        <div className="relative">
                                            <Search
                                                className="w-3.5 h-3.5 text-(--text-muted) absolute left-2.5 top-1/2 -translate-y-1/2 pointer-events-none"/>
                                            <input
                                                type="text"
                                                value={modelKeyword}
                                                onChange={(e) => setModelKeyword(e.target.value)}
                                                placeholder="筛选模型..."
                                                aria-label="筛选模型"
                                                className="h-8 w-36 sm:w-44 pl-7 pr-6 rounded-lg text-xs bg-(--surface-sunken) border border-transparent focus:border-(--border-color-strong) text-(--text) placeholder:text-(--text-muted) focus:outline-none"
                                            />
                                            {modelKeyword && (
                                                <button
                                                    type="button"
                                                    onClick={() => setModelKeyword('')}
                                                    aria-label="清空模型搜索"
                                                    className="absolute right-2 top-1/2 -translate-y-1/2 text-(--text-muted) hover:text-(--text) cursor-pointer"
                                                >
                                                    <X className="w-3 h-3"/>
                                                </button>
                                            )}
                                        </div>
                                    )}

                                    {writable && (
                                        <div className="flex items-center gap-2">
                                            <Button
                                                size="sm"
                                                onClick={() => setDiscoveryModalOpen(true)}
                                            >
                                                <Sparkles className="w-3.5 h-3.5"/>
                                                获取模型
                                            </Button>
                                            <Button
                                                size="sm"
                                                variant="secondary"
                                                onClick={() => {
                                                    setEditingModel(null);
                                                    setModelFormOpen(true);
                                                }}
                                            >
                                                <Plus className="w-3.5 h-3.5"/>
                                                手动添加
                                            </Button>
                                        </div>
                                    )}
                                </div>
                            </div>

                            {loadingModels ? (
                                <div className="space-y-2 animate-pulse">
                                    {[0, 1, 2].map((i) => (
                                        <div key={i} className="h-16 rounded-xl bg-(--skeleton-bg)"/>
                                    ))}
                                </div>
                            ) : models.length === 0 ? (
                                <div
                                    className="py-10 px-4 text-center rounded-xl bg-(--surface-sunken) border border-dashed border-(--border) space-y-3">
                                    <p className="text-sm font-medium text-(--text)">该供应商尚未添加模型</p>
                                    <p className="text-xs text-(--text-muted)">
                                        {writable
                                            ? '添加具体模型标识（如 deepseek-chat、gpt-4o、qwen3-tts-flash-realtime）后即可在上方路由中启用。'
                                            : '该系统供应商暂未开放模型条目。'}
                                    </p>
                                    {writable && (
                                        <div className="flex items-center justify-center gap-2 flex-wrap">
                                            <Button
                                                size="sm"
                                                onClick={() => setDiscoveryModalOpen(true)}
                                            >
                                                <Sparkles className="w-3.5 h-3.5"/>
                                                一键获取模型列表
                                            </Button>
                                            <Button
                                                size="sm"
                                                variant="secondary"
                                                onClick={() => {
                                                    setEditingModel(null);
                                                    setModelFormOpen(true);
                                                }}
                                            >
                                                <Plus className="w-3.5 h-3.5"/>
                                                手动添加模型
                                            </Button>
                                        </div>
                                    )}
                                </div>
                            ) : filteredModels.length === 0 ? (
                                <div className="py-8 text-center text-xs text-(--text-muted)">
                                    没有匹配的模型条目
                                </div>
                            ) : (
                                <div
                                    className="divide-y divide-(--border) border border-(--border) rounded-xl overflow-hidden">
                                    {filteredModels.map((model) => {
                                        const isCurrentActive =
                                            activeModelIdsByType[model.modelType] === model.id;
                                        const canQuickActivate =
                                            !isCurrentActive
                                            && activeProvider.enabled
                                            && model.enabled
                                            && (model.modelType === 'CHAT'
                                                || model.modelType === 'ASR'
                                                || model.modelType === 'TTS');
                                        const canSetSystemDefault =
                                            isAdmin
                                            && model.scope === 'SYSTEM'
                                            && model.enabled
                                            && !model.defaultModel;
                                        const isActivating =
                                            switchingKey === `switch-${model.modelType}-${model.id}`;
                                        const ctxLabel = formatTokenCount(model.contextWindow);
                                        const outLabel = formatTokenCount(model.maxOutputTokens);

                                        return (
                                            <div
                                                key={model.id}
                                                className={[
                                                    'px-4 py-3.5 flex flex-col sm:flex-row sm:items-center justify-between gap-3 transition-colors',
                                                    isCurrentActive
                                                        ? 'bg-(--surface-sunken)'
                                                        : 'bg-(--surface) hover:bg-(--state-hover-overlay)',
                                                    !model.enabled ? 'opacity-65' : '',
                                                ].join(' ')}
                                            >
                                                <div className="min-w-0 flex-1 space-y-1">
                                                    <div className="flex items-center gap-1.5 flex-wrap">
                                                        <span className="text-sm font-semibold text-(--text) truncate">
                                                            {model.displayName}
                                                        </span>
                                                        <Badge variant={MODEL_TYPE_TONE[model.modelType] ?? 'neutral'}>
                                                            {MODEL_TYPE_LABELS[model.modelType] ?? model.modelType}
                                                        </Badge>
                                                        {isCurrentActive && (
                                                            <Badge variant="success">
                                                                <Check className="w-3 h-3"/>
                                                                生效中
                                                            </Badge>
                                                        )}
                                                        {model.defaultModel && (
                                                            <Badge variant="info">系统默认</Badge>
                                                        )}
                                                        {!model.enabled && (
                                                            <Badge variant="warning">已停用</Badge>
                                                        )}
                                                    </div>

                                                    <div
                                                        className="flex items-center flex-wrap gap-x-1.5 gap-y-0.5 text-[11px] font-mono text-(--text-muted)">
                                                        <span
                                                            className="truncate max-w-55">{model.modelName}</span>
                                                        <span>·</span>
                                                        <span
                                                            className="whitespace-nowrap">{formatProtocolShortLabel(model.effectiveProtocol)}</span>
                                                        {ctxLabel && (
                                                            <>
                                                                <span>·</span>
                                                                <span
                                                                    className="tabular-nums whitespace-nowrap">{ctxLabel} ctx</span>
                                                            </>
                                                        )}
                                                        {outLabel && (
                                                            <>
                                                                <span>·</span>
                                                                <span
                                                                    className="tabular-nums whitespace-nowrap">{outLabel} out</span>
                                                            </>
                                                        )}
                                                    </div>
                                                </div>

                                                <div
                                                    className="flex items-center justify-between sm:justify-end gap-1.5 shrink-0">
                                                    <div className="flex items-center gap-1 flex-wrap">
                                                        {canQuickActivate && (
                                                            <Button
                                                                size="sm"
                                                                variant="secondary"
                                                                loading={isActivating}
                                                                onClick={() => onActivateModel(model.modelType, model.id)}
                                                            >
                                                                设为生效
                                                            </Button>
                                                        )}

                                                        {canSetSystemDefault && (
                                                            <Button
                                                                size="sm"
                                                                variant="ghost"
                                                                disabled={busyModelId === model.id}
                                                                onClick={() => void handleSetSystemDefault(model)}
                                                                title="设为该能力的系统默认模型"
                                                            >
                                                                <Star className="w-3.5 h-3.5"/>
                                                                默认
                                                            </Button>
                                                        )}

                                                        <Button
                                                            size="sm"
                                                            variant="ghost"
                                                            loading={busyModelId === model.id}
                                                            onClick={() => void handleTestModel(activeProvider, model)}
                                                            title="单模型连通探活"
                                                        >
                                                            <Activity className="w-3.5 h-3.5"/>
                                                            探活
                                                        </Button>

                                                        {writable && (
                                                            <>
                                                                <Button
                                                                    size="sm"
                                                                    variant="ghost"
                                                                    onClick={() => {
                                                                        setEditingModel(model);
                                                                        setModelFormOpen(true);
                                                                    }}
                                                                    aria-label="编辑模型"
                                                                >
                                                                    <Edit3 className="w-3.5 h-3.5"/>
                                                                </Button>
                                                                <Button
                                                                    size="sm"
                                                                    variant="ghost"
                                                                    disabled={busyModelId === model.id}
                                                                    onClick={() => setDeletingModel(model)}
                                                                    aria-label="删除模型"
                                                                >
                                                                    <Trash2 className="w-3.5 h-3.5 text-(--danger)"/>
                                                                </Button>
                                                            </>
                                                        )}
                                                    </div>

                                                    {writable && (
                                                        <div className="pl-1.5 border-l border-(--border) shrink-0">
                                                            <Switch
                                                                checked={model.enabled}
                                                                disabled={busyModelId === model.id}
                                                                onChange={(checked) =>
                                                                    void handleToggleModelEnabled(model, checked)
                                                                }
                                                                label={`启停 ${model.displayName}`}
                                                            />
                                                        </div>
                                                    )}
                                                </div>
                                            </div>
                                        );
                                    })}
                                </div>
                            )}
                        </div>
                    </>
                ) : (
                    <div className="py-16 text-center text-sm text-(--text-muted)">
                        请从左侧选择一个供应商查看详情
                    </div>
                )}
            </section>

            {/* 新增/编辑模型弹窗 */}
            {activeProvider && (
                <ModelFormModal
                    open={modelFormOpen}
                    provider={activeProvider}
                    model={editingModel}
                    protocols={protocols}
                    onClose={() => setModelFormOpen(false)}
                    onSaved={() => {
                        void loadModels(activeProvider.id);
                        onChanged();
                    }}
                />
            )}

            {/* 远程/预置模型发现与批量导入弹窗 */}
            {activeProvider && (
                <ModelDiscoveryModal
                    open={discoveryModalOpen}
                    provider={activeProvider}
                    onClose={() => setDiscoveryModalOpen(false)}
                    onImported={() => {
                        void loadModels(activeProvider.id);
                        onChanged();
                    }}
                    onFallbackManualAdd={() => {
                        setEditingModel(null);
                        setModelFormOpen(true);
                    }}
                />
            )}

            {/* 删除供应商确认弹窗 */}
            <Modal
                open={deletingProvider !== null}
                onClose={() => !deletingProviderBusy && setDeletingProvider(null)}
                title="确认删除供应商"
                description="若该供应商下仍有关联模型，请先清理其模型目录。"
                maxWidthClassName="max-w-md"
                footer={
                    <>
                        <Button
                            variant="secondary"
                            onClick={() => setDeletingProvider(null)}
                            disabled={deletingProviderBusy}
                        >
                            取消
                        </Button>
                        <Button
                            variant="danger"
                            loading={deletingProviderBusy}
                            onClick={() => void handleConfirmDeleteProvider()}
                        >
                            确认删除
                        </Button>
                    </>
                }
            >
                <p className="text-sm text-(--text-subtle)">
                    确定删除供应商{' '}
                    <strong className="text-(--text)">{deletingProvider?.displayName}</strong>（
                    <span className="font-mono">{deletingProvider?.providerCode}</span>）吗？
                </p>
            </Modal>

            {/* 删除模型确认弹窗 */}
            <Modal
                open={deletingModel !== null}
                onClose={() => !deletingModelBusy && setDeletingModel(null)}
                title="确认删除模型"
                description="删除后该模型将无法继续被选中或调用。"
                maxWidthClassName="max-w-md"
                footer={
                    <>
                        <Button
                            variant="secondary"
                            onClick={() => setDeletingModel(null)}
                            disabled={deletingModelBusy}
                        >
                            取消
                        </Button>
                        <Button
                            variant="danger"
                            loading={deletingModelBusy}
                            onClick={() => void handleConfirmDeleteModel()}
                        >
                            确认删除
                        </Button>
                    </>
                }
            >
                <p className="text-sm text-(--text-subtle)">
                    确定从当前供应商删除模型{' '}
                    <strong className="text-(--text)">{deletingModel?.displayName}</strong>（
                    <span className="font-mono">{deletingModel?.modelName}</span>）吗？
                </p>
            </Modal>
        </div>
    );
}
