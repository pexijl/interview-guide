import {type SubmitEvent, useEffect, useMemo, useRef, useState} from 'react';
import {ChevronDown, ChevronRight, Sparkles} from 'lucide-react';
import {aiConfigApi} from '../../api/aiConfig';
import {getErrorMessage} from '../../api/request';
import type {
    AiScope,
    ProtocolDescriptor,
    ProtocolEndpointConfig,
    ProviderApiStyle,
    ProviderConfigDTO,
    ProviderPresetDTO,
} from '../../types/aiConfig';
import {parseOptionalJsonObject, validateProviderBaseUrl} from '../../utils/aiConfigValidation';
import {formatProtocolShortLabel, getVendorShortBadge} from '../../pages/modelSettings';
import {Badge, Button, Input, Modal, Select, Switch, Textarea, useToast} from '../ui';

interface ProviderFormModalProps {
    open: boolean;
    provider: ProviderConfigDTO | null;
    presets: ProviderPresetDTO[];
    protocols: ProtocolDescriptor[];
    isAdmin: boolean;
    onClose: () => void;
    onSaved: (saved?: ProviderConfigDTO, options?: { openModelDiscovery?: boolean }) => void;
}

const API_STYLE_OPTIONS: { value: ProviderApiStyle; label: string; systemOnly?: boolean; hint: string }[] = [
    {
        value: 'OPENAI_COMPATIBLE',
        label: 'OpenAI 兼容（主流中转站 / 聚合网关）',
        hint: '系统自动配置 OpenAI Chat Completions 协议（管理员系统级同时开启 Embeddings）',
    },
    {
        value: 'ANTHROPIC_COMPATIBLE',
        label: 'Anthropic 兼容（Claude 原生协议）',
        hint: '系统自动配置 Anthropic Messages 原生协议',
    },
    {
        value: 'OLLAMA_NATIVE',
        label: 'Ollama 原生协议（仅管理员系统级）',
        systemOnly: true,
        hint: '系统自动配置 Ollama 原生 Chat / Embed 协议，Base URL 不带 /v1',
    },
];

export function ProviderFormModal({
                                      open,
                                      provider,
                                      presets,
                                      protocols,
                                      isAdmin,
                                      onClose,
                                      onSaved,
                                  }: ProviderFormModalProps) {
    const toast = useToast();
    const isEdit = provider !== null;
    const openDiscoveryAfterSaveRef = useRef(true);

    const [scope, setScope] = useState<AiScope>('USER');
    const [selectedPresetId, setSelectedPresetId] = useState<string>('deepseek');
    const [apiStyle, setApiStyle] = useState<ProviderApiStyle>('OPENAI_COMPATIBLE');
    const [displayName, setDisplayName] = useState('');
    const [baseUrl, setBaseUrl] = useState('');
    const [apiKey, setApiKey] = useState('');
    const [clearApiKey, setClearApiKey] = useState(false);
    const [enabled, setEnabled] = useState(true);

    // 折叠高级配置
    const [showAdvanced, setShowAdvanced] = useState(false);
    const [timeoutMs, setTimeoutMs] = useState('60000');
    const [maxRetries, setMaxRetries] = useState('2');
    const [priority, setPriority] = useState('100');
    const [extraHeadersText, setExtraHeadersText] = useState('');
    const [protocolConfigsText, setProtocolConfigsText] = useState('');

    const [submitting, setSubmitting] = useState(false);
    const [formError, setFormError] = useState('');

    // 按当前作用域过滤可用预设（Ollama 等 systemOnly 预设仅管理员可用）
    const visiblePresets = useMemo(
        () => presets.filter((p) => isAdmin || !p.systemOnly),
        [presets, isAdmin]
    );

    const activePreset = useMemo(
        () => visiblePresets.find((p) => p.presetId === selectedPresetId) ?? visiblePresets[0] ?? null,
        [visiblePresets, selectedPresetId]
    );

    const isOfficialCreate = !isEdit && Boolean(activePreset?.official);

    useEffect(() => {
        if (!open) return;
        setFormError('');
        setShowAdvanced(false);
        openDiscoveryAfterSaveRef.current = true;

        if (provider) {
            setScope(provider.scope);
            setDisplayName(provider.displayName);
            setBaseUrl(provider.baseUrl);
            setApiKey('');
            setClearApiKey(false);
            setEnabled(provider.enabled);
            setTimeoutMs(String(provider.timeoutMs ?? 60000));
            setMaxRetries(String(provider.maxRetries ?? 2));
            setPriority(String(provider.priority ?? 100));
            setExtraHeadersText(
                provider.extraHeaders && Object.keys(provider.extraHeaders).length > 0
                    ? JSON.stringify(provider.extraHeaders, null, 2)
                    : ''
            );
            setProtocolConfigsText(
                provider.protocolConfigs && Object.keys(provider.protocolConfigs).length > 0
                    ? JSON.stringify(provider.protocolConfigs, null, 2)
                    : ''
            );
        } else {
            const firstPreset = visiblePresets[0] ?? null;
            const defaultScope: AiScope = firstPreset?.systemOnly ? 'SYSTEM' : 'USER';
            setScope(defaultScope);
            setSelectedPresetId(firstPreset?.presetId ?? 'custom');
            setApiStyle('OPENAI_COMPATIBLE');
            setDisplayName('');
            setBaseUrl(firstPreset?.defaultBaseUrl ?? '');
            setApiKey('');
            setClearApiKey(false);
            setEnabled(true);
            setTimeoutMs('60000');
            setMaxRetries('2');
            setPriority('100');
            setExtraHeadersText('');
            setProtocolConfigsText('');
        }
    }, [open, provider, visiblePresets]);

    const handleSelectPreset = (preset: ProviderPresetDTO) => {
        setSelectedPresetId(preset.presetId);
        setFormError('');
        if (preset.systemOnly) {
            setScope('SYSTEM');
        }
        setBaseUrl(preset.defaultBaseUrl ?? '');
        if (preset.official) {
            setDisplayName('');
        }
    };

    const effectiveProtocolsForValidation = useMemo(() => {
        if (isEdit && provider) return provider.supportedProtocols;
        if (activePreset?.official) return activePreset.supportedProtocols;
        if (apiStyle === 'ANTHROPIC_COMPATIBLE') return ['ANTHROPIC_MESSAGES'];
        if (apiStyle === 'OLLAMA_NATIVE') return ['OLLAMA_CHAT'];
        return ['OPENAI_CHAT_COMPLETIONS'];
    }, [isEdit, provider, activePreset, apiStyle]);

    const apiKeyRequired = useMemo(() => {
        if (isEdit && provider) {
            return protocols
                .filter((p) => provider.supportedProtocols.includes(p.protocol))
                .some((p) => p.apiKeyRequired);
        }
        if (activePreset?.official) return activePreset.apiKeyRequired;
        return apiStyle === 'ANTHROPIC_COMPATIBLE';
    }, [isEdit, provider, protocols, activePreset, apiStyle]);

    const baseUrlError = useMemo(() => {
        const candidateUrl = baseUrl.trim() || (isOfficialCreate ? activePreset?.defaultBaseUrl ?? '' : '');
        if (!candidateUrl) return null;
        return validateProviderBaseUrl(candidateUrl, effectiveProtocolsForValidation, protocols);
    }, [baseUrl, isOfficialCreate, activePreset, effectiveProtocolsForValidation, protocols]);

    const handleSubmit = async (event: SubmitEvent) => {
        event.preventDefault();
        setFormError('');

        if ((isEdit || !isOfficialCreate) && !displayName.trim()) {
            setFormError('请输入供应商显示名称');
            return;
        }

        const effectiveBaseUrl = baseUrl.trim() || (isOfficialCreate ? activePreset?.defaultBaseUrl ?? '' : '');
        const urlValidation = validateProviderBaseUrl(
            effectiveBaseUrl,
            effectiveProtocolsForValidation,
            protocols
        );
        if (urlValidation) {
            setFormError(urlValidation);
            return;
        }

        const willHaveKey = isEdit
            ? Boolean(apiKey.trim()) || (provider.hasApiKey && !clearApiKey)
            : Boolean(apiKey.trim());
        if (apiKeyRequired && !willHaveKey) {
            setFormError('请输入 API Key');
            return;
        }

        const parsedTimeout = Number(timeoutMs);
        const parsedRetries = Number(maxRetries);
        const parsedPriority = Number(priority);
        if (!Number.isInteger(parsedTimeout) || parsedTimeout <= 0) {
            setFormError('超时时间（timeoutMs）必须为正整数');
            return;
        }
        if (!Number.isInteger(parsedRetries) || parsedRetries < 0) {
            setFormError('重试次数（maxRetries）不能为负数');
            return;
        }

        const extraHeaders = parseOptionalJsonObject<Record<string, string>>(extraHeadersText, '额外请求头');
        if (extraHeaders.error) {
            setFormError(extraHeaders.error);
            return;
        }
        const protocolConfigs = parseOptionalJsonObject<Record<string, ProtocolEndpointConfig>>(
            protocolConfigsText,
            '协议端点覆盖配置'
        );
        if (protocolConfigs.error) {
            setFormError(protocolConfigs.error);
            return;
        }

        setSubmitting(true);
        try {
            if (isEdit) {
                const updated = await aiConfigApi.updateProvider(provider.id, {
                    displayName: displayName.trim(),
                    baseUrl: effectiveBaseUrl,
                    ...(apiKey.trim() ? {apiKey: apiKey.trim()} : null),
                    ...(clearApiKey ? {clearApiKey: true} : null),
                    extraHeaders: extraHeaders.value,
                    protocolConfigs: protocolConfigs.value,
                    timeoutMs: parsedTimeout,
                    maxRetries: parsedRetries,
                    priority: Number.isInteger(parsedPriority) ? parsedPriority : 100,
                    enabled,
                });
                toast.success('供应商配置已更新');
                onSaved(updated);
                onClose();
            } else {
                const effectiveScope: AiScope = isAdmin
                    ? activePreset?.systemOnly
                        ? 'SYSTEM'
                        : scope
                    : 'USER';
                const created = await aiConfigApi.createProvider({
                    scope: effectiveScope,
                    presetId: activePreset?.presetId ?? 'custom',
                    apiStyle: isOfficialCreate ? undefined : apiStyle,
                    displayName: displayName.trim() || undefined,
                    baseUrl: baseUrl.trim() || undefined,
                    apiKey: apiKey.trim() || undefined,
                    extraHeaders: extraHeaders.value,
                    protocolConfigs: protocolConfigs.value,
                    timeoutMs: parsedTimeout,
                    maxRetries: parsedRetries,
                    priority: Number.isInteger(parsedPriority) ? parsedPriority : 100,
                    enabled,
                });
                toast.success(`已接入 ${created.displayName}`);
                onSaved(created, {openModelDiscovery: openDiscoveryAfterSaveRef.current});
                onClose();
            }
        } catch (error) {
            setFormError(getErrorMessage(error));
        } finally {
            setSubmitting(false);
        }
    };

    const availableApiStyles = API_STYLE_OPTIONS.filter(
        (opt) => !opt.systemOnly || (isAdmin && scope === 'SYSTEM')
    );

    return (
        <Modal
            open={open}
            onClose={onClose}
            title={isEdit ? `编辑供应商 · ${provider.displayName}` : '接入 AI 供应商'}
            description={
                isEdit
                    ? '可更新密钥、地址或状态；唯一编码创建后不可修改'
                    : '选择官方预设仅需填写 API Key，协议与编码均由系统自动配置'
            }
            maxWidthClassName="max-w-2xl"
            footer={
                <>
                    <Button variant="secondary" onClick={onClose} disabled={submitting}>
                        取消
                    </Button>
                    {!isEdit && (
                        <Button
                            type="submit"
                            form="provider-form"
                            variant="secondary"
                            loading={submitting && !openDiscoveryAfterSaveRef.current}
                            disabled={submitting}
                            onClick={() => {
                                openDiscoveryAfterSaveRef.current = false;
                            }}
                        >
                            仅保存
                        </Button>
                    )}
                    <Button
                        type="submit"
                        form="provider-form"
                        loading={submitting && (isEdit || openDiscoveryAfterSaveRef.current)}
                        onClick={() => {
                            openDiscoveryAfterSaveRef.current = true;
                        }}
                    >
                        {isEdit ? '保存更改' : '保存并获取模型'}
                    </Button>
                </>
            }
        >
            <form id="provider-form" onSubmit={handleSubmit} className="space-y-4">
                {formError && (
                    <div
                        className="px-3.5 py-2.5 rounded-md text-sm bg-(--danger-soft) text-(--danger) border border-(--danger)/25">
                        {formError}
                    </div>
                )}

                {/* 新增模式：官方预设 & 自定义卡片选择 */}
                {!isEdit && visiblePresets.length > 0 && (
                    <div className="space-y-2">
                        <label className="block text-xs font-medium text-(--text-subtle)">
                            选择供应商
                        </label>
                        <div className="grid grid-cols-2 sm:grid-cols-3 gap-2">
                            {visiblePresets.map((preset) => {
                                const selected = preset.presetId === activePreset?.presetId;
                                return (
                                    <button
                                        key={preset.presetId}
                                        type="button"
                                        onClick={() => handleSelectPreset(preset)}
                                        className={[
                                            'p-2.5 rounded-xl border text-left transition-colors cursor-pointer flex items-start gap-2.5',
                                            selected
                                                ? 'border-(--primary) bg-(--surface-sunken)'
                                                : 'border-(--border) bg-(--surface) hover:border-(--border-color-strong)',
                                        ].join(' ')}
                                    >
                                        <span
                                            className="w-7 h-7 rounded-lg bg-(--surface) border border-(--border) text-[10px] font-mono font-bold text-(--text) flex items-center justify-center shrink-0">
                                            {getVendorShortBadge(preset.vendorType)}
                                        </span>
                                        <div className="min-w-0 flex-1">
                                            <div className="text-xs font-semibold text-(--text) truncate">
                                                {preset.displayName}
                                            </div>
                                            <div className="text-[10px] text-(--text-muted) truncate mt-0.5">
                                                {preset.official ? '官方自动配置' : '手动兼容端点'}
                                            </div>
                                        </div>
                                    </button>
                                );
                            })}
                        </div>
                    </div>
                )}

                {/* 官方预设摘要条：告知已自动配置的协议 */}
                {isOfficialCreate && activePreset && (
                    <div
                        className="px-3.5 py-2.5 rounded-xl bg-(--surface-sunken) border border-(--border) flex flex-wrap items-center justify-between gap-2">
                        <div className="flex items-center gap-2 text-xs text-(--text-subtle)">
                            <Sparkles className="w-3.5 h-3.5 text-(--primary) shrink-0"/>
                            <span>{activePreset.description}</span>
                        </div>
                        <div className="flex items-center gap-1 flex-wrap">
                            {activePreset.supportedProtocols.map((p) => (
                                <Badge key={p} variant="neutral" className="text-[10px] font-mono">
                                    {formatProtocolShortLabel(p)}
                                </Badge>
                            ))}
                        </div>
                    </div>
                )}

                {/* 管理员作用域选择 */}
                {!isEdit && isAdmin && !activePreset?.systemOnly && (
                    <div>
                        <label className="block text-xs font-medium text-(--text-subtle) mb-1.5">
                            作用域
                        </label>
                        <Select value={scope} onChange={(e) => setScope(e.target.value as AiScope)}>
                            <option value="USER">个人私有（USER / BYOK）</option>
                            <option value="SYSTEM">系统全局（SYSTEM）</option>
                        </Select>
                    </div>
                )}

                {/* 编辑模式：只读编码 + 名称；自定义新增：名称 + 接口风格 */}
                {isEdit ? (
                    <div className="grid grid-cols-1 sm:grid-cols-2 gap-4">
                        <div>
                            <label className="block text-xs font-medium text-(--text-subtle) mb-1.5">
                                供应商编码（不可修改）
                            </label>
                            <Input value={provider.providerCode} disabled className="font-mono"/>
                        </div>
                        <div>
                            <label className="block text-xs font-medium text-(--text-subtle) mb-1.5">
                                显示名称
                            </label>
                            <Input
                                value={displayName}
                                onChange={(e) => setDisplayName(e.target.value)}
                                placeholder="供应商名称"
                            />
                        </div>
                    </div>
                ) : !isOfficialCreate ? (
                    <div className="grid grid-cols-1 sm:grid-cols-2 gap-4">
                        <div>
                            <label className="block text-xs font-medium text-(--text-subtle) mb-1.5">
                                显示名称
                            </label>
                            <Input
                                value={displayName}
                                onChange={(e) => setDisplayName(e.target.value)}
                                placeholder="如 我的 OpenAI 中转站"
                            />
                        </div>
                        <div>
                            <label className="block text-xs font-medium text-(--text-subtle) mb-1.5">
                                接口兼容风格
                            </label>
                            <Select
                                value={apiStyle}
                                onChange={(e) => setApiStyle(e.target.value as ProviderApiStyle)}
                            >
                                {availableApiStyles.map((opt) => (
                                    <option key={opt.value} value={opt.value}>
                                        {opt.label}
                                    </option>
                                ))}
                            </Select>
                        </div>
                    </div>
                ) : null}

                {/* Base URL：自定义模式 / 编辑模式 / Ollama 官方 直接展示；其他官方预设收纳到高级区 */}
                {(isEdit || !isOfficialCreate || activePreset?.presetId === 'ollama') && (
                    <div>
                        <label className="block text-xs font-medium text-(--text-subtle) mb-1.5">
                            Base URL
                        </label>
                        <Input
                            value={baseUrl}
                            onChange={(e) => setBaseUrl(e.target.value)}
                            hasError={Boolean(baseUrlError)}
                            placeholder={
                                activePreset?.defaultBaseUrl ||
                                'https://api.openai.com/v1'
                            }
                        />
                        {baseUrlError && (
                            <p className="text-xs text-(--danger) mt-1">{baseUrlError}</p>
                        )}
                    </div>
                )}

                {/* API Key（Ollama 无需强制填写） */}
                {(!isOfficialCreate || activePreset?.apiKeyRequired) && (
                    <div className="space-y-2">
                        <div className="flex items-center justify-between">
                            <label className="text-xs font-medium text-(--text-subtle)">
                                API Key {apiKeyRequired ? '（必填）' : '（可选）'}
                            </label>
                            {isEdit && provider.hasApiKey && (
                                <span className="text-[11px] font-mono text-(--text-muted)">
                                    已存：{provider.apiKeyMask ?? '******'}
                                </span>
                            )}
                        </div>
                        <Input
                            type="password"
                            value={apiKey}
                            onChange={(e) => {
                                setApiKey(e.target.value);
                                if (e.target.value.trim()) setClearApiKey(false);
                            }}
                            disabled={clearApiKey}
                            placeholder={isEdit ? '留空表示保持原 API Key 不变' : '粘贴你的 API Key'}
                        />
                        {isEdit && provider.hasApiKey && (
                            <label
                                className="inline-flex items-center gap-2 text-xs text-(--text-muted) cursor-pointer">
                                <input
                                    type="checkbox"
                                    checked={clearApiKey}
                                    onChange={(e) => {
                                        setClearApiKey(e.target.checked);
                                        if (e.target.checked) setApiKey('');
                                    }}
                                />
                                <span>清空已保存的 API Key（适用于无鉴权本地服务）</span>
                            </label>
                        )}
                    </div>
                )}

                {isEdit && (
                    <div
                        className="flex items-center justify-between py-2.5 px-3 rounded-md bg-(--surface-sunken) border border-(--border)">
                        <span className="text-xs font-medium text-(--text-subtle)">启用该供应商</span>
                        <Switch checked={enabled} onChange={setEnabled} label="启用该供应商"/>
                    </div>
                )}

                {/* 高级配置折叠区 */}
                <div className="border-t border-(--border) pt-3">
                    <button
                        type="button"
                        onClick={() => setShowAdvanced((v) => !v)}
                        className="inline-flex items-center gap-1.5 text-xs font-medium text-(--text-subtle) hover:text-(--text) cursor-pointer"
                    >
                        {showAdvanced ? <ChevronDown className="w-3.5 h-3.5"/> :
                            <ChevronRight className="w-3.5 h-3.5"/>}
                        <span>
                            {isOfficialCreate
                                ? '高级配置（代理地址 / 自定义名称 / 超时 / 请求头）'
                                : '高级配置（超时 / 重试 / 端点覆盖 / 请求头）'}
                        </span>
                    </button>

                    {showAdvanced && (
                        <div className="mt-3 space-y-3">
                            {isOfficialCreate && activePreset?.presetId !== 'ollama' && (
                                <div className="grid grid-cols-1 sm:grid-cols-2 gap-3">
                                    <div>
                                        <label className="block text-xs text-(--text-muted) mb-1">
                                            自定义代理 Base URL（留空使用官方地址）
                                        </label>
                                        <Input
                                            value={baseUrl}
                                            onChange={(e) => setBaseUrl(e.target.value)}
                                            hasError={Boolean(baseUrlError)}
                                            placeholder={activePreset?.defaultBaseUrl}
                                        />
                                        {baseUrlError && (
                                            <p className="text-xs text-(--danger) mt-1">{baseUrlError}</p>
                                        )}
                                    </div>
                                    <div>
                                        <label className="block text-xs text-(--text-muted) mb-1">
                                            自定义显示名称（可选，留空自动使用 {activePreset?.displayName}）
                                        </label>
                                        <Input
                                            value={displayName}
                                            onChange={(e) => setDisplayName(e.target.value)}
                                            placeholder={activePreset?.displayName}
                                        />
                                    </div>
                                </div>
                            )}
                            <div className="grid grid-cols-3 gap-3">
                                <div>
                                    <label className="block text-xs text-(--text-muted) mb-1">超时 (ms)</label>
                                    <Input value={timeoutMs} onChange={(e) => setTimeoutMs(e.target.value)}/>
                                </div>
                                <div>
                                    <label className="block text-xs text-(--text-muted) mb-1">最大重试</label>
                                    <Input value={maxRetries} onChange={(e) => setMaxRetries(e.target.value)}/>
                                </div>
                                <div>
                                    <label className="block text-xs text-(--text-muted) mb-1">优先级</label>
                                    <Input value={priority} onChange={(e) => setPriority(e.target.value)}/>
                                </div>
                            </div>
                            <div>
                                <label className="block text-xs text-(--text-muted) mb-1">
                                    extraHeaders（JSON 对象，可选）
                                </label>
                                <Textarea
                                    value={extraHeadersText}
                                    onChange={(e) => setExtraHeadersText(e.target.value)}
                                    className="font-mono text-xs"
                                    placeholder='{"X-Custom-Header": "value"}'
                                />
                            </div>
                            <div>
                                <label className="block text-xs text-(--text-muted) mb-1">
                                    protocolConfigs（JSON 对象，可选）
                                </label>
                                <Textarea
                                    value={protocolConfigsText}
                                    onChange={(e) => setProtocolConfigsText(e.target.value)}
                                    className="font-mono text-xs"
                                    placeholder='{"OPENAI_CHAT_COMPLETIONS": {"endpoint_path": "/chat/completions"}}'
                                />
                            </div>
                        </div>
                    )}
                </div>
            </form>
        </Modal>
    );
}