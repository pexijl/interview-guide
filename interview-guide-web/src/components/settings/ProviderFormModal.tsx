import {type SubmitEvent, useEffect, useMemo, useState} from 'react';
import {ChevronDown, ChevronRight} from 'lucide-react';
import {aiConfigApi} from '../../api/aiConfig';
import {getErrorMessage} from '../../api/request';
import type {
    AiScope,
    AiVendorType,
    ProtocolDescriptor,
    ProtocolEndpointConfig,
    ProviderConfigDTO,
} from '../../types/aiConfig';
import {parseOptionalJsonObject, validateProviderBaseUrl, VENDOR_META,} from '../../utils/aiConfigValidation';
import {Button, Input, Modal, Select, Switch, Textarea, useToast} from '../ui';

interface ProviderFormModalProps {
    open: boolean;
    provider: ProviderConfigDTO | null;
    protocols: ProtocolDescriptor[];
    isAdmin: boolean;
    onClose: () => void;
    onSaved: () => void;
}

const VENDOR_TYPES = Object.keys(VENDOR_META) as AiVendorType[];

export function ProviderFormModal({
                                      open,
                                      provider,
                                      protocols,
                                      isAdmin,
                                      onClose,
                                      onSaved,
                                  }: ProviderFormModalProps) {
    const toast = useToast();
    const isEdit = provider !== null;

    const [scope, setScope] = useState<AiScope>('USER');
    const [providerCode, setProviderCode] = useState('');
    const [displayName, setDisplayName] = useState('');
    const [vendorType, setVendorType] = useState<AiVendorType>('OPENAI');
    const [baseUrl, setBaseUrl] = useState('');
    const [apiKey, setApiKey] = useState('');
    const [clearApiKey, setClearApiKey] = useState(false);
    const [supportedProtocols, setSupportedProtocols] = useState<string[]>(['OPENAI_CHAT_COMPLETIONS']);
    const [defaultProtocol, setDefaultProtocol] = useState('OPENAI_CHAT_COMPLETIONS');
    const [enabled, setEnabled] = useState(true);

    // 高级配置
    const [showAdvanced, setShowAdvanced] = useState(false);
    const [timeoutMs, setTimeoutMs] = useState('60000');
    const [maxRetries, setMaxRetries] = useState('2');
    const [priority, setPriority] = useState('100');
    const [extraHeadersText, setExtraHeadersText] = useState('');
    const [protocolConfigsText, setProtocolConfigsText] = useState('');

    const [submitting, setSubmitting] = useState(false);
    const [formError, setFormError] = useState('');

    useEffect(() => {
        if (!open) return;
        setFormError('');
        setShowAdvanced(false);

        if (provider) {
            setScope(provider.scope);
            setProviderCode(provider.providerCode);
            setDisplayName(provider.displayName);
            setVendorType(provider.vendorType);
            setBaseUrl(provider.baseUrl);
            setApiKey('');
            setClearApiKey(false);
            setSupportedProtocols(provider.supportedProtocols);
            setDefaultProtocol(provider.defaultProtocol);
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
            const meta = VENDOR_META.OPENAI;
            setScope('USER');
            setProviderCode('');
            setDisplayName('');
            setVendorType('OPENAI');
            setBaseUrl(meta.defaultBaseUrl);
            setApiKey('');
            setClearApiKey(false);
            setSupportedProtocols(meta.defaultProtocols);
            setDefaultProtocol(meta.defaultProtocols[0]);
            setEnabled(true);
            setTimeoutMs('60000');
            setMaxRetries('2');
            setPriority('100');
            setExtraHeadersText('');
            setProtocolConfigsText('');
        }
    }, [open, provider]);

    const apiKeyRequired = useMemo(() => {
        return protocols
            .filter((p) => supportedProtocols.includes(p.protocol))
            .some((p) => p.apiKeyRequired);
    }, [protocols, supportedProtocols]);

    const baseUrlError = useMemo(() => {
        if (!baseUrl.trim()) return null;
        return validateProviderBaseUrl(baseUrl, supportedProtocols, protocols);
    }, [baseUrl, supportedProtocols, protocols]);

    const handleVendorChange = (nextVendor: AiVendorType) => {
        setVendorType(nextVendor);
        if (!isEdit) {
            const meta = VENDOR_META[nextVendor];
            const availableSet = new Set(protocols.map((p) => p.protocol));
            const matched = meta.defaultProtocols.filter((p) => availableSet.size === 0 || availableSet.has(p));
            const nextProtocols = matched.length > 0 ? matched : supportedProtocols;
            setSupportedProtocols(nextProtocols);
            setDefaultProtocol(nextProtocols[0] ?? defaultProtocol);
            if (meta.defaultBaseUrl) {
                setBaseUrl(meta.defaultBaseUrl);
            }
        }
    };

    const toggleProtocol = (protocolKey: string) => {
        const exists = supportedProtocols.includes(protocolKey);
        const next = exists
            ? supportedProtocols.filter((p) => p !== protocolKey)
            : [...supportedProtocols, protocolKey];
        if (next.length === 0) return;

        setSupportedProtocols(next);
        if (!next.includes(defaultProtocol)) {
            setDefaultProtocol(next[0]);
        }
        if (!isEdit && !exists) {
            const desc = protocols.find((p) => p.protocol === protocolKey);
            if (desc?.defaultBaseUrl && (!baseUrl.trim() || desc.allowedSchemes.includes('wss'))) {
                setBaseUrl(desc.defaultBaseUrl);
            }
        }
    };

    const handleSubmit = async (event: SubmitEvent) => {
        event.preventDefault();
        setFormError('');

        if (!isEdit && !providerCode.trim()) {
            setFormError('请输入供应商编码（providerCode）');
            return;
        }
        if (!displayName.trim()) {
            setFormError('请输入显示名称');
            return;
        }
        const urlValidation = validateProviderBaseUrl(baseUrl, supportedProtocols, protocols);
        if (urlValidation) {
            setFormError(urlValidation);
            return;
        }

        const willHaveKey = isEdit
            ? (Boolean(apiKey.trim()) || (provider.hasApiKey && !clearApiKey))
            : Boolean(apiKey.trim());
        if (apiKeyRequired && !willHaveKey) {
            setFormError('当前所选协议要求配置 API Key');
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

        const extraHeaders = parseOptionalJsonObject<Record<string, string>>(
            extraHeadersText,
            '额外请求头'
        );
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
                await aiConfigApi.updateProvider(provider.id, {
                    displayName: displayName.trim(),
                    vendorType,
                    baseUrl: baseUrl.trim(),
                    ...(apiKey.trim() ? {apiKey: apiKey.trim()} : null),
                    ...(clearApiKey ? {clearApiKey: true} : null),
                    defaultProtocol,
                    supportedProtocols,
                    extraHeaders: extraHeaders.value,
                    protocolConfigs: protocolConfigs.value,
                    timeoutMs: parsedTimeout,
                    maxRetries: parsedRetries,
                    priority: Number.isInteger(parsedPriority) ? parsedPriority : 100,
                    enabled,
                });
                toast.success('供应商配置已更新');
            } else {
                await aiConfigApi.createProvider({
                    scope: isAdmin ? scope : 'USER',
                    providerCode: providerCode.trim(),
                    displayName: displayName.trim(),
                    vendorType,
                    baseUrl: baseUrl.trim(),
                    apiKey: apiKey.trim() || undefined,
                    defaultProtocol,
                    supportedProtocols,
                    extraHeaders: extraHeaders.value,
                    protocolConfigs: protocolConfigs.value,
                    timeoutMs: parsedTimeout,
                    maxRetries: parsedRetries,
                    priority: Number.isInteger(parsedPriority) ? parsedPriority : 100,
                    enabled,
                });
                toast.success('供应商已创建');
            }
            onSaved();
            onClose();
        } catch (error) {
            setFormError(getErrorMessage(error));
        } finally {
            setSubmitting(false);
        }
    };

    return (
        <Modal
            open={open}
            onClose={onClose}
            title={isEdit ? `编辑供应商 · ${provider.displayName}` : '新增 AI 供应商'}
            description="按协议插件元数据动态校验地址与鉴权要求"
            maxWidthClassName="max-w-2xl"
            footer={
                <>
                    <Button variant="secondary" onClick={onClose} disabled={submitting}>
                        取消
                    </Button>
                    <Button type="submit" form="provider-form" loading={submitting}>
                        {isEdit ? '保存更改' : '创建供应商'}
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

                <div className="grid grid-cols-1 sm:grid-cols-2 gap-4">
                    {!isEdit && isAdmin && (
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

                    <div>
                        <label className="block text-xs font-medium text-(--text-subtle) mb-1.5">
                            厂商类型
                        </label>
                        <Select
                            value={vendorType}
                            onChange={(e) => handleVendorChange(e.target.value as AiVendorType)}
                        >
                            {VENDOR_TYPES.map((vt) => (
                                <option key={vt} value={vt}>
                                    {VENDOR_META[vt].label}
                                </option>
                            ))}
                        </Select>
                    </div>

                    <div>
                        <label className="block text-xs font-medium text-(--text-subtle) mb-1.5">
                            供应商编码（providerCode）
                        </label>
                        <Input
                            value={providerCode}
                            onChange={(e) => setProviderCode(e.target.value)}
                            disabled={isEdit}
                            placeholder="如 my-deepseek / bailian-voice"
                        />
                    </div>

                    <div>
                        <label className="block text-xs font-medium text-(--text-subtle) mb-1.5">
                            显示名称
                        </label>
                        <Input
                            value={displayName}
                            onChange={(e) => setDisplayName(e.target.value)}
                            placeholder="如 DeepSeek 个人密钥"
                        />
                    </div>
                </div>

                {/* 支持协议多选 */}
                <div>
                    <label className="block text-xs font-medium text-(--text-subtle) mb-1.5">
                        支持的协议（至少选择 1 项；HTTP 与 WebSocket 协议需分供应商配置）
                    </label>
                    <div className="flex flex-wrap gap-2">
                        {protocols.map((desc) => {
                            const selected = supportedProtocols.includes(desc.protocol);
                            return (
                                <button
                                    key={desc.protocol}
                                    type="button"
                                    onClick={() => toggleProtocol(desc.protocol)}
                                    className={[
                                        'px-3 py-1.5 rounded-full text-xs font-medium border transition-colors cursor-pointer',
                                        selected
                                            ? 'bg-(--primary) text-(--on-primary) border-(--primary)'
                                            : 'bg-(--surface-sunken) text-(--text-subtle) border-(--border) hover:text-(--text)',
                                    ].join(' ')}
                                >
                                    {desc.displayName || desc.protocol}
                                </button>
                            );
                        })}
                    </div>
                </div>

                <div className="grid grid-cols-1 sm:grid-cols-2 gap-4">
                    <div>
                        <label className="block text-xs font-medium text-(--text-subtle) mb-1.5">
                            默认协议
                        </label>
                        <Select value={defaultProtocol} onChange={(e) => setDefaultProtocol(e.target.value)}>
                            {supportedProtocols.map((p) => (
                                <option key={p} value={p}>
                                    {p}
                                </option>
                            ))}
                        </Select>
                    </div>

                    <div
                        className="flex items-center justify-between pt-5 px-3 rounded-md bg-(--surface-sunken) border border-(--border)">
                        <span className="text-xs font-medium text-(--text-subtle)">启用该供应商</span>
                        <Switch checked={enabled} onChange={setEnabled} label="启用该供应商"/>
                    </div>
                </div>

                <div>
                    <label className="block text-xs font-medium text-(--text-subtle) mb-1.5">
                        Base URL
                    </label>
                    <Input
                        value={baseUrl}
                        onChange={(e) => setBaseUrl(e.target.value)}
                        hasError={Boolean(baseUrlError)}
                        placeholder="https://api.openai.com/v1 或 wss://dashscope.aliyuncs.com/api-ws/v1"
                    />
                    {baseUrlError && (
                        <p className="text-xs text-(--danger) mt-1">{baseUrlError}</p>
                    )}
                </div>

                <div className="space-y-2">
                    <div className="flex items-center justify-between">
                        <label className="text-xs font-medium text-(--text-subtle)">
                            API Key {apiKeyRequired ? '（当前协议必填）' : '（可选）'}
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
                        placeholder={isEdit ? '留空表示保持原 API Key 不变' : '输入 API Key'}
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

                {/* 高级折叠区 */}
                <div className="border-t border-(--border) pt-3">
                    <button
                        type="button"
                        onClick={() => setShowAdvanced((v) => !v)}
                        className="inline-flex items-center gap-1.5 text-xs font-medium text-(--text-subtle) hover:text-(--text) cursor-pointer"
                    >
                        {showAdvanced ? <ChevronDown className="w-3.5 h-3.5"/> :
                            <ChevronRight className="w-3.5 h-3.5"/>}
                        <span>高级配置（超时 / 重试 / 端点覆盖 / 请求头）</span>
                    </button>

                    {showAdvanced && (
                        <div className="mt-3 space-y-3">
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
                                    protocolConfigs（JSON 对象，endpoint_path 为蛇形字段）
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
