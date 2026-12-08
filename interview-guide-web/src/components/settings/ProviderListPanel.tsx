import {useMemo, useState} from 'react';
import {Activity, Edit3, Layers, Lock, Plus, RefreshCw, Trash2,} from 'lucide-react';
import {aiConfigApi} from '../../api/aiConfig';
import {getErrorMessage} from '../../api/request';
import type {AiScope, ProviderConfigDTO, ProviderTestStatus} from '../../types/aiConfig';
import {Badge, Button, Card, Modal, SegmentedControl, Switch, useToast} from '../ui';

type ScopeFilter = 'ALL' | AiScope;

interface ProviderListPanelProps {
    providers: ProviderConfigDTO[];
    loading: boolean;
    isAdmin: boolean;
    onAdd: () => void;
    onEdit: (provider: ProviderConfigDTO) => void;
    onOpenModels: (provider: ProviderConfigDTO) => void;
    onChanged: () => void;
}

const SCOPE_OPTIONS: { value: ScopeFilter; label: string }[] = [
    {value: 'ALL', label: '全部可见'},
    {value: 'USER', label: '我的配置 (USER)'},
    {value: 'SYSTEM', label: '系统全局 (SYSTEM)'},
];

const TEST_STATUS_META: Record<
    ProviderTestStatus,
    { label: string; variant: 'neutral' | 'success' | 'danger' }
> = {
    UNTESTED: {label: '未测试', variant: 'neutral'},
    SUCCESS: {label: '连通正常', variant: 'success'},
    FAILED: {label: '测试失败', variant: 'danger'},
};

export function ProviderListPanel({
                                      providers,
                                      loading,
                                      isAdmin,
                                      onAdd,
                                      onEdit,
                                      onOpenModels,
                                      onChanged,
                                  }: ProviderListPanelProps) {
    const toast = useToast();
    const [scopeFilter, setScopeFilter] = useState<ScopeFilter>('ALL');
    const [testingId, setTestingId] = useState<number | null>(null);
    const [togglingId, setTogglingId] = useState<number | null>(null);
    const [reloading, setReloading] = useState(false);
    const [deletingTarget, setDeletingTarget] = useState<ProviderConfigDTO | null>(null);
    const [deleting, setDeleting] = useState(false);

    const filtered = useMemo(() => {
        if (scopeFilter === 'ALL') return providers;
        return providers.filter((p) => p.scope === scopeFilter);
    }, [providers, scopeFilter]);

    const canManage = (provider: ProviderConfigDTO) => provider.scope === 'USER' || isAdmin;

    const handleToggleEnabled = async (provider: ProviderConfigDTO, next: boolean) => {
        setTogglingId(provider.id);
        try {
            await aiConfigApi.setProviderEnabled(provider.id, next);
            toast.success(next ? '已启用供应商' : '已禁用供应商');
            onChanged();
        } catch (error) {
            toast.error(getErrorMessage(error));
        } finally {
            setTogglingId(null);
        }
    };

    const handleTest = async (provider: ProviderConfigDTO) => {
        setTestingId(provider.id);
        try {
            const result = await aiConfigApi.testProvider(provider.id);
            if (result.success) {
                toast.success(`探活成功${result.model ? `（${result.model}）` : ''}：${result.message}`);
            } else {
                toast.error(`探活失败：${result.message}`);
            }
            onChanged();
        } catch (error) {
            toast.error(getErrorMessage(error));
        } finally {
            setTestingId(null);
        }
    };

    const handleReload = async () => {
        setReloading(true);
        try {
            await aiConfigApi.reloadProviders();
            toast.success('已重新加载系统 AI 配置缓存');
            onChanged();
        } catch (error) {
            toast.error(getErrorMessage(error));
        } finally {
            setReloading(false);
        }
    };

    const confirmDelete = async () => {
        if (!deletingTarget) return;
        setDeleting(true);
        try {
            await aiConfigApi.deleteProvider(deletingTarget.id);
            toast.success(`已删除供应商「${deletingTarget.displayName}」`);
            setDeletingTarget(null);
            onChanged();
        } catch (error) {
            toast.error(getErrorMessage(error));
        } finally {
            setDeleting(false);
        }
    };

    return (
        <div className="space-y-4">
            <div className="flex flex-wrap items-center justify-between gap-3">
                <SegmentedControl
                    size="sm"
                    value={scopeFilter}
                    options={SCOPE_OPTIONS}
                    onChange={setScopeFilter}
                />

                <div className="flex items-center gap-2">
                    {isAdmin && (
                        <Button variant="secondary" size="sm" loading={reloading} onClick={handleReload}>
                            <RefreshCw className="w-3.5 h-3.5"/>
                            重载配置
                        </Button>
                    )}
                    <Button size="sm" onClick={onAdd}>
                        <Plus className="w-3.5 h-3.5"/>
                        新增供应商
                    </Button>
                </div>
            </div>

            {loading ? (
                <div className="grid grid-cols-1 md:grid-cols-2 gap-4">
                    {[1, 2].map((i) => (
                        <Card key={i} className="h-44 animate-pulse bg-(--surface-sunken)"/>
                    ))}
                </div>
            ) : filtered.length === 0 ? (
                <Card className="py-12 text-center">
                    <p className="text-sm text-(--text-muted)">当前筛选条件下暂无 AI 供应商</p>
                    <Button className="mt-4" size="sm" onClick={onAdd}>
                        <Plus className="w-3.5 h-3.5"/>
                        添加第一个供应商
                    </Button>
                </Card>
            ) : (
                <div className="grid grid-cols-1 md:grid-cols-2 gap-4">
                    {filtered.map((provider) => {
                        const writable = canManage(provider);
                        const testMeta = TEST_STATUS_META[provider.lastTestStatus ?? 'UNTESTED'];

                        return (
                            <Card key={provider.id} className="flex flex-col gap-3.5">
                                <div className="flex items-start justify-between gap-3">
                                    <div className="min-w-0">
                                        <div className="flex items-center gap-2 flex-wrap">
                                            <h3 className="text-sm font-semibold text-(--text) truncate">
                                                {provider.displayName}
                                            </h3>
                                            <Badge variant={provider.scope === 'USER' ? 'ai' : 'neutral'}>
                                                {provider.scope === 'USER' ? 'USER (BYOK)' : 'SYSTEM'}
                                            </Badge>
                                            {!writable && (
                                                <Badge variant="neutral">
                                                    <Lock className="w-3 h-3"/>
                                                    系统只读
                                                </Badge>
                                            )}
                                        </div>
                                        <p className="text-xs font-mono text-(--text-muted) mt-1 truncate">
                                            {provider.providerCode} · {provider.vendorType}
                                        </p>
                                    </div>

                                    {writable && (
                                        <Switch
                                            checked={provider.enabled}
                                            disabled={togglingId === provider.id}
                                            onChange={(checked) => handleToggleEnabled(provider, checked)}
                                            label={`启停 ${provider.displayName}`}
                                        />
                                    )}
                                </div>

                                <div className="space-y-1.5 text-xs text-(--text-subtle)">
                                    <p className="font-mono truncate text-(--text-muted)" title={provider.baseUrl}>
                                        {provider.baseUrl}
                                    </p>
                                    <div className="flex items-center flex-wrap gap-1.5">
                                        {provider.supportedProtocols.map((protocol) => (
                                            <Badge key={protocol} variant="neutral">
                                                {protocol}
                                            </Badge>
                                        ))}
                                    </div>
                                </div>

                                <div
                                    className="flex items-center justify-between gap-2 pt-2 border-t border-(--border) mt-auto flex-wrap">
                                    <div className="flex items-center gap-2 text-xs text-(--text-muted)">
                                        <Badge variant={testMeta.variant}>{testMeta.label}</Badge>
                                        {provider.lastTestedAt && (
                                            <span>{new Date(provider.lastTestedAt).toLocaleString('zh-CN')}</span>
                                        )}
                                    </div>

                                    <div className="flex items-center gap-1.5">
                                        <Button
                                            size="sm"
                                            variant="secondary"
                                            onClick={() => onOpenModels(provider)}
                                        >
                                            <Layers className="w-3.5 h-3.5"/>
                                            模型目录
                                        </Button>
                                        <Button
                                            size="sm"
                                            variant="ghost"
                                            loading={testingId === provider.id}
                                            onClick={() => handleTest(provider)}
                                            title="连通性测试"
                                        >
                                            <Activity className="w-3.5 h-3.5"/>
                                            测试
                                        </Button>
                                        {writable && (
                                            <>
                                                <Button
                                                    size="sm"
                                                    variant="ghost"
                                                    onClick={() => onEdit(provider)}
                                                    aria-label="编辑供应商"
                                                >
                                                    <Edit3 className="w-3.5 h-3.5"/>
                                                </Button>
                                                <Button
                                                    size="sm"
                                                    variant="ghost"
                                                    onClick={() => setDeletingTarget(provider)}
                                                    aria-label="删除供应商"
                                                >
                                                    <Trash2 className="w-3.5 h-3.5 text-(--danger)"/>
                                                </Button>
                                            </>
                                        )}
                                    </div>
                                </div>
                            </Card>
                        );
                    })}
                </div>
            )}

            <Modal
                open={deletingTarget !== null}
                onClose={() => setDeletingTarget(null)}
                title="确认删除供应商"
                description="若该供应商下仍有关联模型，后端将拒绝删除，请先清理其模型目录。"
                maxWidthClassName="max-w-md"
                footer={
                    <>
                        <Button variant="secondary" onClick={() => setDeletingTarget(null)} disabled={deleting}>
                            取消
                        </Button>
                        <Button variant="danger" loading={deleting} onClick={confirmDelete}>
                            确认删除
                        </Button>
                    </>
                }
            >
                <p className="text-sm text-(--text-subtle)">
                    确定删除供应商 <strong className="text-(--text)">{deletingTarget?.displayName}</strong>
                    （<span className="font-mono">{deletingTarget?.providerCode}</span>）吗？
                </p>
            </Modal>
        </div>
    );
}
