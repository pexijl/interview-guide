import {useCallback, useEffect, useState} from 'react';
import {createPortal} from 'react-dom';
import {Activity, Edit3, Plus, Star, Trash2, X} from 'lucide-react';
import {aiConfigApi} from '../../api/aiConfig';
import {getErrorMessage} from '../../api/request';
import type {AiModelDTO, ProtocolDescriptor, ProviderConfigDTO} from '../../types/aiConfig';
import {Badge, Button, Card, Switch, useToast} from '../ui';
import {ModelFormModal} from './ModelFormModal';

interface ModelListDrawerProps {
    provider: ProviderConfigDTO | null;
    protocols: ProtocolDescriptor[];
    isAdmin: boolean;
    onClose: () => void;
    onChanged: () => void;
}

export function ModelListDrawer({
                                    provider,
                                    protocols,
                                    isAdmin,
                                    onClose,
                                    onChanged,
                                }: ModelListDrawerProps) {
    const toast = useToast();
    const [models, setModels] = useState<AiModelDTO[]>([]);
    const [loading, setLoading] = useState(false);
    const [busyId, setBusyId] = useState<number | null>(null);
    const [formOpen, setFormOpen] = useState(false);
    const [editingModel, setEditingModel] = useState<AiModelDTO | null>(null);

    const loadModels = useCallback(async () => {
        if (!provider) return;
        setLoading(true);
        try {
            setModels(await aiConfigApi.listModelsByProvider(provider.id));
        } catch (error) {
            toast.error(getErrorMessage(error));
        } finally {
            setLoading(false);
        }
    }, [provider, toast]);

    useEffect(() => {
        if (!provider) return;
        void loadModels();

        const handleKeyDown = (event: KeyboardEvent) => {
            if (event.key === 'Escape' && !formOpen) onClose();
        };
        window.addEventListener('keydown', handleKeyDown);
        return () => window.removeEventListener('keydown', handleKeyDown);
    }, [provider, loadModels, onClose, formOpen]);

    if (!provider) return null;

    const writable = provider.scope === 'USER' || isAdmin;

    const handleToggleEnabled = async (model: AiModelDTO, enabled: boolean) => {
        setBusyId(model.id);
        try {
            await aiConfigApi.setModelEnabled(model.id, enabled);
            toast.success(enabled ? '已启用模型' : '已禁用模型');
            await loadModels();
            onChanged();
        } catch (error) {
            toast.error(getErrorMessage(error));
        } finally {
            setBusyId(null);
        }
    };

    const handleTestModel = async (model: AiModelDTO) => {
        setBusyId(model.id);
        try {
            const res = await aiConfigApi.testProvider(provider.id, model.id);
            if (res.success) {
                toast.success(`模型 ${model.displayName} 连通正常：${res.message}`);
            } else {
                toast.error(`模型 ${model.displayName} 探活失败：${res.message}`);
            }
            onChanged();
        } catch (error) {
            toast.error(getErrorMessage(error));
        } finally {
            setBusyId(null);
        }
    };

    const handleSetSystemDefault = async (model: AiModelDTO) => {
        setBusyId(model.id);
        try {
            await aiConfigApi.setSystemDefaultModel(model.id);
            toast.success(`已将 ${model.displayName} 设为 ${model.modelType} 系统默认模型`);
            await loadModels();
            onChanged();
        } catch (error) {
            toast.error(getErrorMessage(error));
        } finally {
            setBusyId(null);
        }
    };

    const handleDeleteModel = async (model: AiModelDTO) => {
        setBusyId(model.id);
        try {
            await aiConfigApi.deleteModel(model.id);
            toast.success(`已删除模型「${model.displayName}」`);
            await loadModels();
            onChanged();
        } catch (error) {
            toast.error(getErrorMessage(error));
        } finally {
            setBusyId(null);
        }
    };

    return createPortal(
        <>
            <div
                aria-hidden="true"
                className="fixed inset-0 z-(--z-overlay) bg-(--scrim-default)"
                onClick={onClose}
            />
            <aside
                role="dialog"
                aria-modal="true"
                aria-label={`${provider.displayName} 模型目录`}
                className="fixed right-0 top-0 bottom-0 z-(--z-drawer) w-full max-w-xl bg-(--surface) border-l border-(--border) shadow-(--shadow-lg) flex flex-col"
            >
                <div className="px-6 py-4 border-b border-(--border) flex items-center justify-between gap-3">
                    <div className="min-w-0">
                        <h2 className="text-base font-semibold text-(--text) truncate">
                            {provider.displayName} · 模型目录
                        </h2>
                        <p className="text-xs font-mono text-(--text-muted) truncate mt-0.5">
                            {provider.providerCode} · 默认协议 {provider.defaultProtocol}
                        </p>
                    </div>

                    <div className="flex items-center gap-2 shrink-0">
                        {writable && (
                            <Button
                                size="sm"
                                onClick={() => {
                                    setEditingModel(null);
                                    setFormOpen(true);
                                }}
                            >
                                <Plus className="w-3.5 h-3.5"/>
                                新增模型
                            </Button>
                        )}
                        <button
                            type="button"
                            onClick={onClose}
                            aria-label="关闭抽屉"
                            className="p-1.5 rounded-full text-(--text-muted) hover:text-(--text) hover:bg-(--surface-sunken) cursor-pointer"
                        >
                            <X className="w-4 h-4"/>
                        </button>
                    </div>
                </div>

                <div className="flex-1 p-5 overflow-y-auto scrollbar-thin space-y-3">
                    {loading ? (
                        <div className="space-y-3">
                            {[1, 2, 3].map((i) => (
                                <Card key={i} className="h-24 animate-pulse bg-(--surface-sunken)"/>
                            ))}
                        </div>
                    ) : models.length === 0 ? (
                        <div className="py-14 text-center text-sm text-(--text-muted)">
                            该供应商尚未配置模型
                        </div>
                    ) : (
                        models.map((model) => {
                            const canSetDefault =
                                isAdmin && model.scope === 'SYSTEM' && model.enabled && !model.defaultModel;

                            return (
                                <Card key={model.id} variant="sunken" className="space-y-2.5">
                                    <div className="flex items-start justify-between gap-3">
                                        <div className="min-w-0">
                                            <div className="flex items-center gap-1.5 flex-wrap">
                        <span className="text-sm font-semibold text-(--text) truncate">
                          {model.displayName}
                        </span>
                                                <Badge variant="info">{model.modelType}</Badge>
                                                {model.defaultModel && <Badge variant="success">系统默认</Badge>}
                                            </div>
                                            <p className="text-xs font-mono text-(--text-muted) mt-1 truncate">
                                                {model.modelName} · {model.effectiveProtocol}
                                            </p>
                                        </div>

                                        {writable && (
                                            <Switch
                                                checked={model.enabled}
                                                disabled={busyId === model.id}
                                                onChange={(checked) => handleToggleEnabled(model, checked)}
                                                label={`启停 ${model.displayName}`}
                                            />
                                        )}
                                    </div>

                                    <div
                                        className="flex items-center justify-end gap-1.5 pt-2 border-t border-(--border) flex-wrap">
                                        <Button
                                            size="sm"
                                            variant="ghost"
                                            loading={busyId === model.id}
                                            onClick={() => handleTestModel(model)}
                                        >
                                            <Activity className="w-3.5 h-3.5"/>
                                            探活
                                        </Button>

                                        {canSetDefault && (
                                            <Button
                                                size="sm"
                                                variant="secondary"
                                                disabled={busyId === model.id}
                                                onClick={() => handleSetSystemDefault(model)}
                                            >
                                                <Star className="w-3.5 h-3.5"/>
                                                设为系统默认
                                            </Button>
                                        )}

                                        {writable && (
                                            <>
                                                <Button
                                                    size="sm"
                                                    variant="ghost"
                                                    onClick={() => {
                                                        setEditingModel(model);
                                                        setFormOpen(true);
                                                    }}
                                                    aria-label="编辑模型"
                                                >
                                                    <Edit3 className="w-3.5 h-3.5"/>
                                                </Button>
                                                <Button
                                                    size="sm"
                                                    variant="ghost"
                                                    disabled={busyId === model.id}
                                                    onClick={() => handleDeleteModel(model)}
                                                    aria-label="删除模型"
                                                >
                                                    <Trash2 className="w-3.5 h-3.5 text-(--danger)"/>
                                                </Button>
                                            </>
                                        )}
                                    </div>
                                </Card>
                            );
                        })
                    )}
                </div>
            </aside>

            <ModelFormModal
                open={formOpen}
                provider={provider}
                model={editingModel}
                protocols={protocols}
                onClose={() => setFormOpen(false)}
                onSaved={() => {
                    void loadModels();
                    onChanged();
                }}
            />
        </>,
        document.body
    );
}
