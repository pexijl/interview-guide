import {useCallback, useEffect, useState} from 'react';
import {Check, Cpu, Layers, Mic, RotateCcw, Volume2} from 'lucide-react';
import {aiConfigApi} from '../../api/aiConfig';
import {getErrorMessage} from '../../api/request';
import type {AiModelType, AvailableProviderModelsDTO, UserAiPreferenceDTO,} from '../../types/aiConfig';
import {Badge, Button, Card, useToast} from '../ui';

interface CapabilityMeta {
    type: AiModelType;
    title: string;
    description: string;
    icon: typeof Cpu;
    readOnly?: boolean;
}

const CAPABILITIES: CapabilityMeta[] = [
    {
        type: 'CHAT',
        title: '对话与评审（CHAT）',
        description: '用于简历分析、模拟面试、出题与 RAG 问答',
        icon: Cpu,
    },
    {
        type: 'EMBEDDING',
        title: '语义向量（EMBEDDING）',
        description: '用于知识库向量化与检索，由系统全局统一维护',
        icon: Layers,
        readOnly: true,
    },
    {
        type: 'ASR',
        title: '实时语音识别（ASR）',
        description: '用于语音面试实时转写与 VAD 断句',
        icon: Mic,
    },
    {
        type: 'TTS',
        title: '实时语音合成（TTS）',
        description: '用于语音面试官实时语音播报',
        icon: Volume2,
    },
];

interface ActivePreferencesPanelProps {
    refreshKey: number;
}

export function ActivePreferencesPanel({refreshKey}: ActivePreferencesPanelProps) {
    const toast = useToast();
    const [loading, setLoading] = useState(true);
    const [busyKey, setBusyKey] = useState<string | null>(null);
    const [availableByType, setAvailableByType] = useState<
        Record<AiModelType, AvailableProviderModelsDTO[]>
    >({
        CHAT: [],
        EMBEDDING: [],
        RERANK: [],
        IMAGE: [],
        ASR: [],
        TTS: [],
    });
    const [preferences, setPreferences] = useState<UserAiPreferenceDTO[]>([]);

    const loadData = useCallback(async () => {
        setLoading(true);
        try {
            const [chat, embedding, asr, tts, prefs] = await Promise.all([
                aiConfigApi.listAvailableModels('CHAT', 'DEFAULT'),
                aiConfigApi.listAvailableModels('EMBEDDING', 'DEFAULT'),
                aiConfigApi.listAvailableModels('ASR', 'DEFAULT'),
                aiConfigApi.listAvailableModels('TTS', 'DEFAULT'),
                aiConfigApi.listMyPreferences(),
            ]);
            setAvailableByType((prev) => ({
                ...prev,
                CHAT: chat,
                EMBEDDING: embedding,
                ASR: asr,
                TTS: tts,
            }));
            setPreferences(prefs);
        } catch (error) {
            toast.error(getErrorMessage(error));
        } finally {
            setLoading(false);
        }
    }, [toast]);

    useEffect(() => {
        void loadData();
    }, [loadData, refreshKey]);

    const hasPersonalOverride = (type: AiModelType) =>
        preferences.some((p) => p.modelType === type && p.scene === 'DEFAULT');

    const handleSwitch = async (type: AiModelType, modelId: number) => {
        const key = `switch-${type}-${modelId}`;
        setBusyKey(key);
        try {
            await aiConfigApi.switchActiveModel({modelType: type, scene: 'DEFAULT', modelId});
            toast.success('已切换生效模型');
            await loadData();
        } catch (error) {
            toast.error(getErrorMessage(error));
        } finally {
            setBusyKey(null);
        }
    };

    const handleReset = async (type: AiModelType) => {
        const key = `reset-${type}`;
        setBusyKey(key);
        try {
            await aiConfigApi.resetActiveModel(type, 'DEFAULT');
            toast.success('已恢复跟随系统默认模型');
            await loadData();
        } catch (error) {
            toast.error(getErrorMessage(error));
        } finally {
            setBusyKey(null);
        }
    };

    if (loading) {
        return (
            <div className="grid grid-cols-1 lg:grid-cols-2 gap-4">
                {CAPABILITIES.map((cap) => (
                    <Card key={cap.type} className="h-52 animate-pulse bg-(--surface-sunken)"/>
                ))}
            </div>
        );
    }

    return (
        <div className="grid grid-cols-1 lg:grid-cols-2 gap-4">
            {CAPABILITIES.map((cap) => {
                const Icon = cap.icon;
                const providers = availableByType[cap.type] ?? [];
                const overridden = hasPersonalOverride(cap.type);

                return (
                    <Card key={cap.type} className="flex flex-col gap-4">
                        <div className="flex items-start justify-between gap-3">
                            <div className="flex items-start gap-2.5 min-w-0">
                                <div
                                    className="w-8 h-8 rounded-sm bg-(--surface-sunken) border border-(--border) flex items-center justify-center shrink-0 mt-0.5">
                                    <Icon className="w-4 h-4 text-(--text)"/>
                                </div>
                                <div className="min-w-0">
                                    <h3 className="text-sm font-semibold text-(--text)">{cap.title}</h3>
                                    <p className="text-xs text-(--text-muted) mt-0.5">{cap.description}</p>
                                </div>
                            </div>

                            {cap.readOnly ? (
                                <Badge variant="neutral">系统统一管理</Badge>
                            ) : overridden ? (
                                <Button
                                    size="sm"
                                    variant="ghost"
                                    loading={busyKey === `reset-${cap.type}`}
                                    onClick={() => handleReset(cap.type)}
                                >
                                    <RotateCcw className="w-3.5 h-3.5"/>
                                    恢复默认
                                </Button>
                            ) : (
                                <Badge variant="neutral">跟随系统默认</Badge>
                            )}
                        </div>

                        {providers.length === 0 ? (
                            <div
                                className="py-6 text-center text-xs text-(--text-muted) rounded-md bg-(--surface-sunken) border border-dashed border-(--border)">
                                暂无可用的 {cap.type} 模型，请前往「供应商与模型」添加并启用
                            </div>
                        ) : (
                            <div className="space-y-3 max-h-72 overflow-y-auto scrollbar-thin pr-1">
                                {providers.map((group) => (
                                    <div key={group.providerId} className="space-y-1.5">
                                        <div className="flex items-center justify-between gap-2 px-1">
                      <span className="text-xs font-medium text-(--text-subtle) truncate">
                        {group.displayName}
                          <span className="ml-1.5 font-mono text-[11px] text-(--text-muted)">
                          ({group.providerCode})
                        </span>
                      </span>
                                            <Badge variant={group.scope === 'USER' ? 'ai' : 'neutral'}>
                                                {group.scope === 'USER' ? '个人 BYOK' : 'SYSTEM'}
                                            </Badge>
                                        </div>

                                        <div className="space-y-1">
                                            {group.models.map((item) => {
                                                const isBusy = busyKey === `switch-${cap.type}-${item.modelId}`;
                                                const interactive = !cap.readOnly && !item.active;

                                                return (
                                                    <button
                                                        key={item.modelId}
                                                        type="button"
                                                        disabled={!interactive || isBusy}
                                                        onClick={() => interactive && handleSwitch(cap.type, item.modelId)}
                                                        className={[
                                                            'w-full text-left px-3 py-2 rounded-md border transition-colors flex items-center justify-between gap-3',
                                                            item.active
                                                                ? 'border-(--text) bg-(--surface-sunken)'
                                                                : 'border-(--border) bg-(--surface)',
                                                            interactive ? 'hover:border-(--text-muted) cursor-pointer' : 'cursor-default',
                                                        ].join(' ')}
                                                    >
                                                        <div className="min-w-0">
                                                            <div className="flex items-center gap-1.5 flex-wrap">
                                <span className="text-sm font-medium text-(--text) truncate">
                                  {item.displayName}
                                </span>
                                                                {item.active && (
                                                                    <Badge variant="success">
                                                                        <Check className="w-3 h-3"/>
                                                                        当前激活
                                                                    </Badge>
                                                                )}
                                                                {item.defaultModel &&
                                                                    <Badge variant="info">系统默认</Badge>}
                                                            </div>
                                                            <div
                                                                className="flex items-center gap-2 mt-0.5 text-[11px] text-(--text-muted) font-mono truncate">
                                                                <span>{item.modelName}</span>
                                                                <span>·</span>
                                                                <span>{item.effectiveProtocol}</span>
                                                            </div>
                                                        </div>

                                                        {interactive && (
                                                            <span
                                                                className="text-xs font-medium text-(--text-subtle) shrink-0">
                                {isBusy ? '切换中...' : '启用'}
                              </span>
                                                        )}
                                                    </button>
                                                );
                                            })}
                                        </div>
                                    </div>
                                ))}
                            </div>
                        )}
                    </Card>
                );
            })}
        </div>
    );
}
