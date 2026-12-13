import {useMemo, useState} from 'react';
import {Check, Plus, RotateCcw, Search, Sparkles, X} from 'lucide-react';
import type {AvailableProviderModelsDTO} from '../../types/aiConfig';
import {
    type CapabilityDescriptor,
    filterAvailableGroups,
    formatProtocolShortLabel,
    formatTokenCount,
    getVendorShortBadge,
} from '../../pages/modelSettings';
import {Badge, Button, Modal} from '../ui';

interface CapabilityPickerModalProps {
    open: boolean;
    capability: CapabilityDescriptor | null;
    groups: AvailableProviderModelsDTO[];
    isAdmin: boolean;
    isPersonalOverride: boolean;
    busyKey: string | null;
    onClose: () => void;
    onSelectModel: (modelId: number) => void;
    onResetDefault: () => void;
    onAddProvider: () => void;
}

export function CapabilityPickerModal({
                                          open,
                                          capability,
                                          groups,
                                          isAdmin,
                                          isPersonalOverride,
                                          busyKey,
                                          onClose,
                                          onSelectModel,
                                          onResetDefault,
                                          onAddProvider,
                                      }: CapabilityPickerModalProps) {
    const [keyword, setKeyword] = useState('');

    const filteredGroups = useMemo(
        () => filterAvailableGroups(groups, keyword),
        [groups, keyword],
    );

    const totalCandidates = useMemo(
        () => groups.reduce((sum, g) => sum + g.models.length, 0),
        [groups],
    );

    const handleClose = () => {
        setKeyword('');
        onClose();
    };

    if (!capability) return null;

    const isResetting = busyKey === `reset-${capability.type}`;

    return (
        <Modal
            open={open}
            onClose={handleClose}
            title={`切换${capability.shortTitle}（${capability.type}）`}
            description={capability.usage}
            maxWidthClassName="max-w-xl"
            footer={
                <div className="flex flex-wrap items-center justify-between gap-2 w-full">
                    <div>
                        {!capability.readOnly && isPersonalOverride && (
                            <Button
                                variant="ghost"
                                size="sm"
                                loading={isResetting}
                                onClick={onResetDefault}
                            >
                                <RotateCcw className="w-3.5 h-3.5"/>
                                恢复跟随系统默认
                            </Button>
                        )}
                    </div>
                    <div className="flex items-center gap-2">
                        <Button
                            variant="secondary"
                            size="sm"
                            onClick={() => {
                                handleClose();
                                onAddProvider();
                            }}
                        >
                            <Plus className="w-3.5 h-3.5"/>
                            新增供应商
                        </Button>
                        <Button variant="primary" size="sm" onClick={handleClose}>
                            完成
                        </Button>
                    </div>
                </div>
            }
        >
            <div className="space-y-4">
                {totalCandidates > 0 && (
                    <div className="relative">
                        <Search
                            className="w-3.5 h-3.5 text-(--text-muted) absolute left-3 top-1/2 -translate-y-1/2 pointer-events-none"/>
                        <input
                            type="text"
                            value={keyword}
                            onChange={(e) => setKeyword(e.target.value)}
                            placeholder="按模型名称、标识或供应商筛选..."
                            aria-label="筛选候选模型"
                            className="w-full h-9 pl-8 pr-7 rounded-xl text-xs bg-(--surface-sunken) border border-(--border) text-(--text) placeholder:text-(--text-muted) focus:outline-none focus:border-(--text) transition-colors"
                        />
                        {keyword && (
                            <button
                                type="button"
                                onClick={() => setKeyword('')}
                                aria-label="清空搜索"
                                className="absolute right-2.5 top-1/2 -translate-y-1/2 text-(--text-muted) hover:text-(--text) cursor-pointer"
                            >
                                <X className="w-3.5 h-3.5"/>
                            </button>
                        )}
                    </div>
                )}

                {totalCandidates === 0 ? (
                    <div
                        className="py-10 px-4 text-center rounded-xl bg-(--surface-sunken) border border-dashed border-(--border) space-y-3">
                        <Sparkles className="w-6 h-6 mx-auto text-(--text-muted)"/>
                        <div className="space-y-1">
                            <p className="text-sm font-medium text-(--text)">
                                {isAdmin
                                    ? `暂无可用的 ${capability.shortTitle}`
                                    : `当前使用平台默认${capability.shortTitle}`}
                            </p>
                            <p className="text-xs text-(--text-muted)">
                                {isAdmin
                                    ? `请先在下方新增或启用支持 ${capability.type} 协议的供应商并添加模型`
                                    : `暂未配置个人 ${capability.shortTitle}，如需自定义请先新增个人供应商并添加对应模型`}
                            </p>
                        </div>
                        <Button
                            size="sm"
                            onClick={() => {
                                handleClose();
                                onAddProvider();
                            }}
                        >
                            <Plus className="w-3.5 h-3.5"/>
                            接入供应商
                        </Button>
                    </div>
                ) : filteredGroups.length === 0 ? (
                    <div className="py-10 text-center space-y-2">
                        <p className="text-xs text-(--text-muted)">未找到匹配的模型</p>
                        <Button variant="ghost" size="sm" onClick={() => setKeyword('')}>
                            清空筛选
                        </Button>
                    </div>
                ) : (
                    <div className="space-y-4">
                        {filteredGroups.map((group) => (
                            <div key={group.providerId} className="space-y-2">
                                <div className="flex items-center justify-between gap-2 px-1">
                                    <div className="flex items-center gap-2 min-w-0">
                                        <span
                                            className="min-w-6 h-5 px-1.5 rounded bg-(--surface-sunken) border border-(--border) text-[10px] font-mono font-semibold text-(--text-subtle) inline-flex items-center justify-center shrink-0 whitespace-nowrap">
                                            {getVendorShortBadge(group.vendorType)}
                                        </span>
                                        <span className="text-xs font-semibold text-(--text) truncate">
                                            {group.displayName}
                                        </span>
                                        <span className="text-[11px] font-mono text-(--text-muted) truncate">
                                            {group.providerCode}
                                        </span>
                                    </div>
                                    {isAdmin && (
                                        <Badge variant={group.scope === 'USER' ? 'ai' : 'neutral'}>
                                            {group.scope === 'USER' ? '个人 BYOK' : '系统全局'}
                                        </Badge>
                                    )}
                                </div>

                                <div className="space-y-1.5">
                                    {group.models.map((item) => {
                                        const isSwitching = busyKey === `switch-${capability.type}-${item.modelId}`;
                                        const interactive = !capability.readOnly && !item.active;
                                        const ctxLabel = formatTokenCount(item.contextWindow);
                                        const outLabel = formatTokenCount(item.maxOutputTokens);

                                        return (
                                            <button
                                                key={item.modelId}
                                                type="button"
                                                disabled={!interactive || isSwitching}
                                                onClick={() => interactive && onSelectModel(item.modelId)}
                                                className={[
                                                    'w-full text-left px-3.5 py-2.5 rounded-xl border transition-all flex items-center justify-between gap-3',
                                                    item.active
                                                        ? 'border-(--text) bg-(--surface-sunken)'
                                                        : 'border-(--border) bg-(--surface)',
                                                    interactive
                                                        ? 'hover:border-(--border-color-strong) hover:bg-(--surface-sunken) cursor-pointer'
                                                        : 'cursor-default',
                                                ].join(' ')}
                                            >
                                                <div className="min-w-0">
                                                    <div className="flex items-center gap-1.5 flex-wrap">
                                                        <span className="text-sm font-semibold text-(--text) truncate">
                                                            {item.displayName}
                                                        </span>
                                                        {item.active && (
                                                            <Badge variant="success">
                                                                <Check className="w-3 h-3"/>
                                                                当前生效
                                                            </Badge>
                                                        )}
                                                        {item.defaultModel && (
                                                            <Badge variant="info">系统默认</Badge>
                                                        )}
                                                    </div>
                                                    <div
                                                        className="flex items-center flex-wrap gap-x-2 gap-y-0.5 mt-1 text-[11px] font-mono text-(--text-muted)">
                                                        <span className="truncate max-w-[240px]">{item.modelName}</span>
                                                        <span>·</span>
                                                        <span>{formatProtocolShortLabel(item.effectiveProtocol)}</span>
                                                        {ctxLabel && (
                                                            <>
                                                                <span>·</span>
                                                                <span>{ctxLabel} 上下文</span>
                                                            </>
                                                        )}
                                                        {outLabel && (
                                                            <>
                                                                <span>·</span>
                                                                <span>{outLabel} 输出</span>
                                                            </>
                                                        )}
                                                    </div>
                                                </div>

                                                {interactive && (
                                                    <span
                                                        className="text-xs font-medium px-2.5 py-1 rounded-full border border-(--border) bg-(--surface) text-(--text) shrink-0">
                                                        {isSwitching ? '切换中...' : '使用此模型'}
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
            </div>
        </Modal>
    );
}
