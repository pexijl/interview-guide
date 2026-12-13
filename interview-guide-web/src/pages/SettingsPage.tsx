import {useCallback, useEffect, useMemo, useState} from 'react';
import {AlertTriangle, ArrowUpRight, Cpu, Layers, Lock, Mic, Plus, RefreshCw, RotateCcw, Volume2,} from 'lucide-react';
import {aiConfigApi} from '../api/aiConfig';
import {getErrorMessage} from '../api/request';
import {useAuth} from '../context/AuthContext';
import type {
    AiModelType,
    AvailableProviderModelsDTO,
    ProtocolDescriptor,
    ProviderConfigDTO,
    ProviderPresetDTO,
    UserAiPreferenceDTO,
} from '../types/aiConfig';
import {Badge, Button, useToast} from '../components/ui';
import {ProviderFormModal} from '../components/settings/ProviderFormModal';
import {CapabilityPickerModal} from '../components/settings/CapabilityPickerModal';
import {ProviderWorkspacePanel} from '../components/settings/ProviderWorkspacePanel';
import {
    type CapabilityDescriptor,
    CORE_CAPABILITIES,
    resolveActiveCapabilityRoute,
    summarizeProvidersHealth,
} from './modelSettings';

const CAPABILITY_ICON: Record<AiModelType, typeof Cpu> = {
    CHAT: Cpu,
    EMBEDDING: Layers,
    ASR: Mic,
    TTS: Volume2,
    RERANK: Layers,
    IMAGE: Cpu,
};

type AvailableModelsMap = Record<AiModelType, AvailableProviderModelsDTO[]>;

const EMPTY_AVAILABLE_MAP: AvailableModelsMap = {
    CHAT: [],
    EMBEDDING: [],
    RERANK: [],
    IMAGE: [],
    ASR: [],
    TTS: [],
};

export default function SettingsPage() {
    const {isAdmin} = useAuth();
    const toast = useToast();

    const [protocols, setProtocols] = useState<ProtocolDescriptor[]>([]);
    const [presets, setPresets] = useState<ProviderPresetDTO[]>([]);
    const [providers, setProviders] = useState<ProviderConfigDTO[]>([]);
    const [availableByType, setAvailableByType] = useState<AvailableModelsMap>(EMPTY_AVAILABLE_MAP);
    const [preferences, setPreferences] = useState<UserAiPreferenceDTO[]>([]);
    const [initialLoading, setInitialLoading] = useState(true);
    const [reloadingCache, setReloadingCache] = useState(false);
    const [busyKey, setBusyKey] = useState<string | null>(null);

    const [selectedProviderId, setSelectedProviderId] = useState<number | null>(null);
    const [pickerCapability, setPickerCapability] = useState<CapabilityDescriptor | null>(null);
    const [providerModalOpen, setProviderModalOpen] = useState(false);
    const [editingProvider, setEditingProvider] = useState<ProviderConfigDTO | null>(null);
    const [autoOpenDiscoveryForId, setAutoOpenDiscoveryForId] = useState<number | null>(null);

    const loadAllData = useCallback(async (isInitial = false) => {
        if (isInitial) setInitialLoading(true);
        try {
            const [
                protocolList,
                presetList,
                providerList,
                chatGroups,
                embeddingGroups,
                asrGroups,
                ttsGroups,
                myPrefs,
            ] = await Promise.all([
                aiConfigApi.listProtocols(),
                aiConfigApi.listProviderPresets(),
                aiConfigApi.listProviders(isAdmin ? undefined : 'USER'),
                aiConfigApi.listAvailableModels('CHAT', 'DEFAULT'),
                isAdmin ? aiConfigApi.listAvailableModels('EMBEDDING', 'DEFAULT') : Promise.resolve([]),
                aiConfigApi.listAvailableModels('ASR', 'DEFAULT'),
                aiConfigApi.listAvailableModels('TTS', 'DEFAULT'),
                aiConfigApi.listMyPreferences(),
            ]);

            // 普通用户仅可见个人 USER 供应商，避免健康统计与告警误含系统供应商
            const scopedProviders = isAdmin
                ? providerList
                : providerList.filter((p) => p.scope === 'USER');

            setProtocols(protocolList);
            setPresets(presetList);
            setProviders(scopedProviders);
            setAvailableByType({
                ...EMPTY_AVAILABLE_MAP,
                CHAT: chatGroups,
                EMBEDDING: embeddingGroups,
                ASR: asrGroups,
                TTS: ttsGroups,
            });
            setPreferences(myPrefs);
            setSelectedProviderId((prev) => {
                if (prev != null && scopedProviders.some((p) => p.id === prev)) return prev;
                return scopedProviders[0]?.id ?? null;
            });
        } catch (error) {
            toast.error(getErrorMessage(error));
        } finally {
            if (isInitial) setInitialLoading(false);
        }
    }, [isAdmin, toast]);

    useEffect(() => {
        void loadAllData(true);
    }, [loadAllData]);

    const routesByType = useMemo(() => {
        return {
            CHAT: resolveActiveCapabilityRoute('CHAT', availableByType.CHAT, preferences),
            EMBEDDING: resolveActiveCapabilityRoute('EMBEDDING', availableByType.EMBEDDING, preferences),
            ASR: resolveActiveCapabilityRoute('ASR', availableByType.ASR, preferences),
            TTS: resolveActiveCapabilityRoute('TTS', availableByType.TTS, preferences),
        };
    }, [availableByType, preferences]);

    const activeModelIdsByType = useMemo<Partial<Record<AiModelType, number>>>(() => ({
        CHAT: routesByType.CHAT.activeModel?.modelId,
        EMBEDDING: routesByType.EMBEDDING.activeModel?.modelId,
        ASR: routesByType.ASR.activeModel?.modelId,
        TTS: routesByType.TTS.activeModel?.modelId,
    }), [routesByType]);

    const healthSummary = useMemo(() => summarizeProvidersHealth(providers), [providers]);

    const failedProviders = useMemo(
        () => providers.filter((p) => p.lastTestStatus === 'FAILED'),
        [providers],
    );

    const handleSwitchModel = async (type: AiModelType, modelId: number) => {
        const key = `switch-${type}-${modelId}`;
        setBusyKey(key);
        try {
            await aiConfigApi.switchActiveModel({modelType: type, scene: 'DEFAULT', modelId});
            toast.success('已切换生效模型');
            await loadAllData(false);
        } catch (error) {
            toast.error(getErrorMessage(error));
        } finally {
            setBusyKey(null);
        }
    };

    const handleResetModel = async (type: AiModelType) => {
        const key = `reset-${type}`;
        setBusyKey(key);
        try {
            await aiConfigApi.resetActiveModel(type, 'DEFAULT');
            toast.success('已恢复跟随系统默认模型');
            await loadAllData(false);
        } catch (error) {
            toast.error(getErrorMessage(error));
        } finally {
            setBusyKey(null);
        }
    };

    const handleReloadCache = async () => {
        setReloadingCache(true);
        try {
            await aiConfigApi.reloadProviders();
            toast.success('已重新加载系统模型配置缓存');
            await loadAllData(false);
        } catch (error) {
            toast.error(getErrorMessage(error));
        } finally {
            setReloadingCache(false);
        }
    };

    const openCreateProviderModal = () => {
        setEditingProvider(null);
        setProviderModalOpen(true);
    };

    const pickerRoute = pickerCapability
        ? routesByType[pickerCapability.type as keyof typeof routesByType]
        : null;

    return (
        <div className="space-y-8">
            {/* ==================== 1. 页头 ==================== */}
            <header className="flex flex-wrap items-end justify-between gap-4">
                <div className="space-y-1.5">
                    <div className="flex items-center gap-2.5 flex-wrap">
                        <h1 className="text-2xl sm:text-[26px] font-bold tracking-tight text-(--text)">
                            模型配置
                        </h1>
                        <Badge variant={isAdmin ? 'ai' : 'neutral'}>
                            {isAdmin ? '管理员权限' : '个人空间 · BYOK'}
                        </Badge>
                        {!initialLoading && healthSummary.total > 0 && (
                            <span className="text-xs font-mono tabular-nums text-(--text-muted)">
                                {healthSummary.enabled}/{healthSummary.total} 供应商已启用
                            </span>
                        )}
                    </div>
                    <p className="text-sm text-(--text-subtle)">
                        一站式管理各能力当前生效模型、接入私有 API 供应商与维护模型目录
                    </p>
                </div>

                <div className="flex items-center gap-2">
                    {isAdmin && (
                        <Button
                            variant="secondary"
                            size="sm"
                            loading={reloadingCache}
                            onClick={() => void handleReloadCache()}
                        >
                            <RefreshCw className="w-3.5 h-3.5"/>
                            重载缓存
                        </Button>
                    )}
                    <Button size="sm" onClick={openCreateProviderModal}>
                        <Plus className="w-3.5 h-3.5"/>
                        新增供应商
                    </Button>
                </div>
            </header>

            {/* 条件异常提醒：仅存在连通失败的供应商时出现 */}
            {!initialLoading && failedProviders.length > 0 && (
                <div
                    role="alert"
                    className="rounded-xl border border-[color-mix(in_srgb,var(--danger)_30%,transparent)] bg-(--danger-soft) px-4 py-3 flex flex-wrap items-center justify-between gap-3"
                >
                    <div className="flex items-center gap-2.5 min-w-0">
                        <AlertTriangle className="w-4 h-4 text-(--danger) shrink-0"/>
                        <p className="text-xs sm:text-sm text-(--text)">
                            有 <strong
                            className="font-mono tabular-nums">{failedProviders.length}</strong> 个供应商最近一次连通性测试失败（
                            {failedProviders.map((p) => p.displayName).join('、')}），请检查 API Key 或接口地址。
                        </p>
                    </div>
                    <Button
                        size="sm"
                        variant="secondary"
                        onClick={() => setSelectedProviderId(failedProviders[0].id)}
                    >
                        定位检查
                    </Button>
                </div>
            )}

            {/* ==================== 2. 当前生效模型路由（4 能力总览） ==================== */}
            <section aria-label="当前生效模型" className="space-y-3">
                <div className="flex items-center justify-between gap-2">
                    <div>
                        <h2 className="text-sm font-semibold text-(--text)">当前生效模型</h2>
                        <p className="text-xs text-(--text-muted) mt-0.5">
                            点击卡片即可切换对应能力的默认路由模型；个人配置仅对你自己生效
                        </p>
                    </div>
                </div>

                {initialLoading ? (
                    <div className="grid grid-cols-1 sm:grid-cols-2 xl:grid-cols-4 gap-3.5">
                        {CORE_CAPABILITIES.map((cap) => (
                            <div
                                key={cap.type}
                                className="h-36 rounded-2xl border border-(--border) bg-(--surface) p-4 animate-pulse"
                            />
                        ))}
                    </div>
                ) : (
                    <div className="grid grid-cols-1 sm:grid-cols-2 xl:grid-cols-4 gap-3.5">
                        {CORE_CAPABILITIES.map((cap) => {
                            const Icon = CAPABILITY_ICON[cap.type];
                            const route = routesByType[cap.type as keyof typeof routesByType];
                            const isResetting = busyKey === `reset-${cap.type}`;
                            const interactive = !cap.readOnly;
                            // 隐藏系统模型具体名称：普通用户未选择个人模型时以「平台默认模型」占位
                            const primaryTitle = route.activeModel
                                ? route.activeModel.displayName
                                : !isAdmin
                                    ? (cap.readOnly ? '平台统一托管' : '平台默认模型')
                                    : '未配置生效模型';

                            return (
                                <div
                                    key={cap.type}
                                    onClick={interactive ? () => setPickerCapability(cap) : undefined}
                                    role={interactive ? 'button' : undefined}
                                    tabIndex={interactive ? 0 : undefined}
                                    onKeyDown={
                                        interactive
                                            ? (e) => {
                                                if (e.key === 'Enter' || e.key === ' ') {
                                                    e.preventDefault();
                                                    setPickerCapability(cap);
                                                }
                                            }
                                            : undefined
                                    }
                                    className={[
                                        'group rounded-2xl border border-(--border) bg-(--surface) p-4 flex flex-col justify-between gap-3.5 transition-all',
                                        interactive
                                            ? 'hover:border-(--border-color-strong) hover:bg-(--surface-sunken) cursor-pointer'
                                            : '',
                                    ].join(' ')}
                                >
                                    {/* 顶行：能力图标 + 状态徽标 */}
                                    <div className="flex items-center justify-between gap-2">
                                        <div className="flex items-center gap-2 min-w-0">
                                            <span
                                                className="w-7 h-7 rounded-lg bg-(--surface-sunken) border border-(--border) text-(--text) inline-flex items-center justify-center shrink-0">
                                                <Icon className="w-3.5 h-3.5"/>
                                            </span>
                                            <span className="text-xs font-semibold text-(--text-subtle) truncate">
                                                {cap.shortTitle}
                                            </span>
                                        </div>

                                        {cap.readOnly ? (
                                            <Badge variant="neutral">
                                                <Lock className="w-2.5 h-2.5"/>
                                                系统统一
                                            </Badge>
                                        ) : route.isPersonalOverride && route.activeModel ? (
                                            <Badge variant="ai">个人优选</Badge>
                                        ) : (
                                            <Badge variant="neutral">系统默认</Badge>
                                        )}
                                    </div>

                                    {/* 中部：当前激活模型名称 + 供应商 */}
                                    <div className="min-w-0 space-y-1">
                                        <p
                                            className="text-base font-bold tracking-tight text-(--text) truncate"
                                            title={primaryTitle}
                                        >
                                            {primaryTitle}
                                        </p>
                                        <p className="text-xs text-(--text-muted) truncate">
                                            {route.activeModel ? (
                                                <>
                                                    <span>{route.providerName}</span>
                                                    <span className="mx-1">·</span>
                                                    <span className="font-mono text-[11px]">
                                                        {route.activeModel.modelName}
                                                    </span>
                                                </>
                                            ) : !isAdmin ? (
                                                <span>
                                                    {cap.readOnly
                                                        ? cap.usage
                                                        : route.isPersonalOverride
                                                            ? '所选个人模型暂不可用，已自动回退平台默认'
                                                            : '当前跟随平台默认配置，点击可切换个人模型'}
                                                </span>
                                            ) : (
                                                <span>{cap.usage}</span>
                                            )}
                                        </p>
                                    </div>

                                    {/* 底行：可选数量与快捷切换/恢复 */}
                                    <div
                                        className="pt-2.5 border-t border-(--border) flex items-center justify-between gap-2 text-xs">
                                        {cap.readOnly ? (
                                            <span className="text-[11px] text-(--text-muted) truncate">
                                                由平台全局统一维护
                                            </span>
                                        ) : (
                                            <>
                                                <span
                                                    className="text-[11px] font-mono tabular-nums text-(--text-muted)">
                                                    {route.candidateCount} 个可选
                                                </span>
                                                <div className="flex items-center gap-2 shrink-0">
                                                    {route.isPersonalOverride && (
                                                        <button
                                                            type="button"
                                                            disabled={isResetting}
                                                            onClick={(e) => {
                                                                e.stopPropagation();
                                                                void handleResetModel(cap.type);
                                                            }}
                                                            title="恢复跟随系统默认"
                                                            className="inline-flex items-center gap-1 text-[11px] text-(--text-muted) hover:text-(--text) transition-colors cursor-pointer"
                                                        >
                                                            <RotateCcw className="w-3 h-3"/>
                                                            恢复
                                                        </button>
                                                    )}
                                                    <span
                                                        className="inline-flex items-center gap-0.5 font-medium text-(--text-subtle) group-hover:text-(--text) transition-colors">
                                                        切换
                                                        <ArrowUpRight className="w-3.5 h-3.5"/>
                                                    </span>
                                                </div>
                                            </>
                                        )}
                                    </div>
                                </div>
                            );
                        })}
                    </div>
                )}
            </section>

            {/* ==================== 3. 供应商与模型目录（4:8 主从分屏工作台） ==================== */}
            <section aria-label="供应商与模型目录" className="space-y-3">
                <div className="flex flex-wrap items-center justify-between gap-2">
                    <div>
                        <h2 className="text-sm font-semibold text-(--text)">供应商与模型目录</h2>
                        <p className="text-xs text-(--text-muted) mt-0.5">
                            支持 OpenAI、Anthropic、DeepSeek、阿里云百炼、Ollama 及兼容端点；选中供应商即可同屏管理其模型并一键设为生效
                        </p>
                    </div>
                </div>

                <ProviderWorkspacePanel
                    providers={providers}
                    protocols={protocols}
                    loading={initialLoading}
                    isAdmin={isAdmin}
                    selectedProviderId={selectedProviderId}
                    activeModelIdsByType={activeModelIdsByType}
                    switchingKey={busyKey}
                    onSelectProvider={setSelectedProviderId}
                    onAddProvider={openCreateProviderModal}
                    onEditProvider={(p) => {
                        setEditingProvider(p);
                        setProviderModalOpen(true);
                    }}
                    onActivateModel={(type, modelId) => void handleSwitchModel(type, modelId)}
                    onChanged={() => void loadAllData(false)}
                    autoOpenDiscoveryForId={autoOpenDiscoveryForId}
                    onAutoOpenDiscoveryHandled={() => setAutoOpenDiscoveryForId(null)}
                />
            </section>

            {/* 切换生效模型弹窗 */}
            <CapabilityPickerModal
                open={pickerCapability !== null}
                capability={pickerCapability}
                groups={pickerCapability ? availableByType[pickerCapability.type] ?? [] : []}
                isAdmin={isAdmin}
                isPersonalOverride={pickerRoute?.isPersonalOverride ?? false}
                busyKey={busyKey}
                onClose={() => setPickerCapability(null)}
                onSelectModel={(modelId) => {
                    if (pickerCapability) {
                        void handleSwitchModel(pickerCapability.type, modelId);
                    }
                }}
                onResetDefault={() => {
                    if (pickerCapability) {
                        void handleResetModel(pickerCapability.type);
                    }
                }}
                onAddProvider={openCreateProviderModal}
            />

            {/* 新增/编辑供应商弹窗 */}
            <ProviderFormModal
                open={providerModalOpen}
                provider={editingProvider}
                presets={presets}
                protocols={protocols}
                isAdmin={isAdmin}
                onClose={() => setProviderModalOpen(false)}
                onSaved={(saved, options) => {
                    if (saved) {
                        setSelectedProviderId(saved.id);
                        if (options?.openModelDiscovery) {
                            setAutoOpenDiscoveryForId(saved.id);
                        }
                    }
                    void loadAllData(false);
                }}
            />
        </div>
    );
}
