import {type SubmitEvent, useEffect, useMemo, useState} from 'react';
import {aiConfigApi} from '../../api/aiConfig';
import {getErrorMessage} from '../../api/request';
import type {AiModelDTO, AiModelType, ProtocolDescriptor, ProviderConfigDTO,} from '../../types/aiConfig';
import {
    parseOptionalJsonObject,
    validateEmbeddingDimensions,
    validateModelNameForProtocol,
} from '../../utils/aiConfigValidation';
import {Button, Input, Modal, Select, Switch, Textarea, useToast} from '../ui';

interface ModelFormModalProps {
    open: boolean;
    provider: ProviderConfigDTO;
    model: AiModelDTO | null;
    protocols: ProtocolDescriptor[];
    onClose: () => void;
    onSaved: () => void;
}

const ALL_MODEL_TYPES: { value: AiModelType; label: string }[] = [
    {value: 'CHAT', label: 'CHAT（对话/生成）'},
    {value: 'EMBEDDING', label: 'EMBEDDING（语义向量）'},
    {value: 'ASR', label: 'ASR（实时语音识别）'},
    {value: 'TTS', label: 'TTS（实时语音合成）'},
    {value: 'RERANK', label: 'RERANK（重排序）'},
    {value: 'IMAGE', label: 'IMAGE（图像生成）'},
];

function strVal(obj: Record<string, unknown> | null | undefined, key: string, fallback = ''): string {
    const v = obj?.[key];
    return v === undefined || v === null ? fallback : String(v);
}

export function ModelFormModal({
                                   open,
                                   provider,
                                   model,
                                   protocols,
                                   onClose,
                                   onSaved,
                               }: ModelFormModalProps) {
    const toast = useToast();
    const isEdit = model !== null;

    const [modelName, setModelName] = useState('');
    const [displayName, setDisplayName] = useState('');
    const [modelType, setModelType] = useState<AiModelType>('CHAT');
    const [apiProtocol, setApiProtocol] = useState('');
    const [contextWindow, setContextWindow] = useState('');
    const [maxOutputTokens, setMaxOutputTokens] = useState('');
    const [priority, setPriority] = useState('100');
    const [enabled, setEnabled] = useState(true);

    // 结构化 defaultParams 字段
    const [jsonMode, setJsonMode] = useState(false);
    const [rawParamsJson, setRawParamsJson] = useState('');
    const [temperature, setTemperature] = useState('');
    const [maxTokens, setMaxTokens] = useState('');
    const [reasoningEffort, setReasoningEffort] = useState('');
    const [dimensions, setDimensions] = useState('1024');
    // ASR
    const [asrLanguage, setAsrLanguage] = useState('zh');
    const [asrFormat, setAsrFormat] = useState('pcm');
    const [asrSampleRate, setAsrSampleRate] = useState('16000');
    const [enableTurnDetection, setEnableTurnDetection] = useState(true);
    const [turnDetectionType, setTurnDetectionType] = useState('server_vad');
    const [turnDetectionThreshold, setTurnDetectionThreshold] = useState('0.2');
    const [turnDetectionSilenceMs, setTurnDetectionSilenceMs] = useState('800');
    // TTS
    const [ttsVoice, setTtsVoice] = useState('Cherry');
    const [ttsMode, setTtsMode] = useState('server_commit');
    const [ttsLanguageType, setTtsLanguageType] = useState('Chinese');
    const [ttsSpeechRate, setTtsSpeechRate] = useState('1.0');
    const [ttsVolume, setTtsVolume] = useState('50');

    const [submitting, setSubmitting] = useState(false);
    const [formError, setFormError] = useState('');

    // 非 SYSTEM 供应商按后端规则不可维护 EMBEDDING
    const allowedModelTypes = useMemo(() => {
        const supportedTypes = new Set<AiModelType>();
        for (const desc of protocols) {
            if (provider.supportedProtocols.includes(desc.protocol)) {
                desc.supportedModelTypes.forEach((t) => supportedTypes.add(t));
            }
        }
        return ALL_MODEL_TYPES.filter((item) => {
            if (item.value === 'EMBEDDING' && provider.scope !== 'SYSTEM') return false;
            return supportedTypes.size === 0 || supportedTypes.has(item.value);
        });
    }, [protocols, provider]);

    const compatibleProtocols = useMemo(() => {
        return provider.supportedProtocols.filter((p) => {
            const desc = protocols.find((d) => d.protocol === p);
            return !desc || desc.supportedModelTypes.includes(modelType);
        });
    }, [provider.supportedProtocols, protocols, modelType]);

    const effectiveProtocol = apiProtocol || provider.defaultProtocol;

    useEffect(() => {
        if (!open) return;
        setFormError('');
        setJsonMode(false);

        if (model) {
            const dp = model.defaultParams ?? {};
            setModelName(model.modelName);
            setDisplayName(model.displayName);
            setModelType(model.modelType);
            setApiProtocol(model.apiProtocol ?? '');
            setContextWindow(model.contextWindow ? String(model.contextWindow) : '');
            setMaxOutputTokens(model.maxOutputTokens ? String(model.maxOutputTokens) : '');
            setPriority(String(model.priority ?? 100));
            setEnabled(model.enabled);
            setRawParamsJson(Object.keys(dp).length > 0 ? JSON.stringify(dp, null, 2) : '');

            setTemperature(strVal(dp, 'temperature'));
            setMaxTokens(strVal(dp, 'max_tokens'));
            setReasoningEffort(strVal(dp, 'reasoning_effort'));
            setDimensions(strVal(dp, 'dimensions', '1024'));

            setAsrLanguage(strVal(dp, 'language', 'zh'));
            setAsrFormat(strVal(dp, 'format', 'pcm'));
            setAsrSampleRate(strVal(dp, 'sample_rate', '16000'));
            setEnableTurnDetection(dp.enable_turn_detection !== false);
            setTurnDetectionType(strVal(dp, 'turn_detection_type', 'server_vad'));
            setTurnDetectionThreshold(strVal(dp, 'turn_detection_threshold', '0.2'));
            setTurnDetectionSilenceMs(strVal(dp, 'turn_detection_silence_duration_ms', '800'));

            setTtsVoice(strVal(dp, 'voice', 'Cherry'));
            setTtsMode(strVal(dp, 'mode', 'server_commit'));
            setTtsLanguageType(strVal(dp, 'language_type', 'Chinese'));
            setTtsSpeechRate(strVal(dp, 'speech_rate', '1.0'));
            setTtsVolume(strVal(dp, 'volume', '50'));
        } else {
            const firstType = allowedModelTypes[0]?.value ?? 'CHAT';
            setModelName('');
            setDisplayName('');
            setModelType(firstType);
            setApiProtocol('');
            setContextWindow('');
            setMaxOutputTokens('');
            setPriority('100');
            setEnabled(true);
            setRawParamsJson('');
            setTemperature('');
            setMaxTokens('');
            setReasoningEffort('');
            setDimensions('1024');
        }
    }, [open, model, allowedModelTypes]);

    const modelNameError = useMemo(() => {
        if (!modelName.trim()) return null;
        return validateModelNameForProtocol(modelName, effectiveProtocol);
    }, [modelName, effectiveProtocol]);

    const buildStructuredParams = (): { value?: Record<string, unknown>; error?: string } => {
        const params: Record<string, unknown> = {};
        if (modelType === 'CHAT') {
            if (temperature.trim()) params.temperature = Number(temperature);
            if (maxTokens.trim()) params.max_tokens = Number(maxTokens);
            if (effectiveProtocol === 'OPENAI_RESPONSES' && reasoningEffort.trim()) {
                params.reasoning_effort = reasoningEffort.trim();
            }
        } else if (modelType === 'EMBEDDING') {
            const dimErr = validateEmbeddingDimensions(dimensions);
            if (dimErr) return {error: dimErr};
            if (dimensions.trim()) params.dimensions = Number(dimensions);
        } else if (modelType === 'ASR') {
            if (asrLanguage.trim()) params.language = asrLanguage.trim();
            if (asrFormat.trim()) params.format = asrFormat.trim();
            if (asrSampleRate.trim()) params.sample_rate = Number(asrSampleRate);
            params.enable_turn_detection = enableTurnDetection;
            if (enableTurnDetection) {
                if (turnDetectionType.trim()) params.turn_detection_type = turnDetectionType.trim();
                if (turnDetectionThreshold.trim()) {
                    params.turn_detection_threshold = Number(turnDetectionThreshold);
                }
                if (turnDetectionSilenceMs.trim()) {
                    params.turn_detection_silence_duration_ms = Number(turnDetectionSilenceMs);
                }
            }
        } else if (modelType === 'TTS') {
            if (ttsVoice.trim()) params.voice = ttsVoice.trim();
            if (ttsMode.trim()) params.mode = ttsMode.trim();
            if (ttsLanguageType.trim()) params.language_type = ttsLanguageType.trim();
            if (ttsSpeechRate.trim()) params.speech_rate = Number(ttsSpeechRate);
            if (ttsVolume.trim()) params.volume = Number(ttsVolume);
        }
        return {value: Object.keys(params).length > 0 ? params : undefined};
    };

    const handleToggleJsonMode = (nextJsonMode: boolean) => {
        if (nextJsonMode) {
            const built = buildStructuredParams();
            setRawParamsJson(built.value ? JSON.stringify(built.value, null, 2) : '{}');
        }
        setJsonMode(nextJsonMode);
    };

    const handleSubmit = async (event: SubmitEvent) => {
        event.preventDefault();
        setFormError('');

        const nameErr = validateModelNameForProtocol(modelName, effectiveProtocol);
        if (nameErr) {
            setFormError(nameErr);
            return;
        }
        if (!displayName.trim()) {
            setFormError('请输入模型显示名称');
            return;
        }

        const paramsResult = jsonMode
            ? parseOptionalJsonObject<Record<string, unknown>>(rawParamsJson, 'defaultParams')
            : buildStructuredParams();
        if (paramsResult.error) {
            setFormError(paramsResult.error);
            return;
        }

        const cw = contextWindow.trim() ? Number(contextWindow) : null;
        const mot = maxOutputTokens.trim() ? Number(maxOutputTokens) : null;
        const prio = Number(priority);

        setSubmitting(true);
        try {
            if (isEdit) {
                await aiConfigApi.updateModel(model.id, {
                    modelName: modelName.trim(),
                    displayName: displayName.trim(),
                    apiProtocol,
                    contextWindow: cw,
                    maxOutputTokens: mot,
                    defaultParams: paramsResult.value,
                    enabled,
                    priority: Number.isInteger(prio) ? prio : 100,
                });
                toast.success('模型配置已更新');
            } else {
                await aiConfigApi.createModel({
                    providerId: provider.id,
                    modelName: modelName.trim(),
                    displayName: displayName.trim(),
                    modelType,
                    apiProtocol: apiProtocol || null,
                    contextWindow: cw,
                    maxOutputTokens: mot,
                    defaultParams: paramsResult.value,
                    enabled,
                    priority: Number.isInteger(prio) ? prio : 100,
                });
                toast.success('模型已添加');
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
            title={isEdit ? `编辑模型 · ${model.displayName}` : `新增模型 · ${provider.displayName}`}
            maxWidthClassName="max-w-xl"
            footer={
                <>
                    <Button variant="secondary" onClick={onClose} disabled={submitting}>
                        取消
                    </Button>
                    <Button type="submit" form="model-form" loading={submitting}>
                        {isEdit ? '保存更改' : '创建模型'}
                    </Button>
                </>
            }
        >
            <form id="model-form" onSubmit={handleSubmit} className="space-y-4">
                {formError && (
                    <div
                        className="px-3.5 py-2.5 rounded-md text-sm bg-(--danger-soft) text-(--danger) border border-(--danger)/25">
                        {formError}
                    </div>
                )}

                <div className="grid grid-cols-1 sm:grid-cols-2 gap-4">
                    <div>
                        <label className="block text-xs font-medium text-(--text-subtle) mb-1.5">
                            能力类型（modelType）
                        </label>
                        <Select
                            value={modelType}
                            disabled={isEdit}
                            onChange={(e) => {
                                setModelType(e.target.value as AiModelType);
                                setApiProtocol('');
                            }}
                        >
                            {allowedModelTypes.map((opt) => (
                                <option key={opt.value} value={opt.value}>
                                    {opt.label}
                                </option>
                            ))}
                        </Select>
                    </div>

                    <div>
                        <label className="block text-xs font-medium text-(--text-subtle) mb-1.5">
                            协议覆盖（可选）
                        </label>
                        <Select value={apiProtocol} onChange={(e) => setApiProtocol(e.target.value)}>
                            <option value="">跟随供应商默认（{provider.defaultProtocol}）</option>
                            {compatibleProtocols.map((p) => (
                                <option key={p} value={p}>
                                    {p}
                                </option>
                            ))}
                        </Select>
                    </div>

                    <div>
                        <label className="block text-xs font-medium text-(--text-subtle) mb-1.5">
                            模型标识（modelName）
                        </label>
                        <Input
                            value={modelName}
                            onChange={(e) => setModelName(e.target.value)}
                            hasError={Boolean(modelNameError)}
                            placeholder="如 gpt-4o / qwen3-tts-flash-realtime"
                        />
                        {modelNameError && (
                            <p className="text-xs text-(--danger) mt-1">{modelNameError}</p>
                        )}
                    </div>

                    <div>
                        <label className="block text-xs font-medium text-(--text-subtle) mb-1.5">
                            显示名称
                        </label>
                        <Input
                            value={displayName}
                            onChange={(e) => setDisplayName(e.target.value)}
                            placeholder="如 GPT-4o"
                        />
                    </div>
                </div>

                <div className="grid grid-cols-3 gap-3">
                    <div>
                        <label className="block text-xs text-(--text-muted) mb-1">上下文窗口</label>
                        <Input
                            value={contextWindow}
                            onChange={(e) => setContextWindow(e.target.value)}
                            placeholder="128000"
                        />
                    </div>
                    <div>
                        <label className="block text-xs text-(--text-muted) mb-1">最大输出 Token</label>
                        <Input
                            value={maxOutputTokens}
                            onChange={(e) => setMaxOutputTokens(e.target.value)}
                            placeholder="4096"
                        />
                    </div>
                    <div>
                        <label className="block text-xs text-(--text-muted) mb-1">优先级</label>
                        <Input value={priority} onChange={(e) => setPriority(e.target.value)}/>
                    </div>
                </div>

                {/* defaultParams 配置区 */}
                <div
                    className="p-4 rounded-md bg-(--surface-sunken) border border-(--border) space-y-3">
                    <div className="flex items-center justify-between">
                        <span className="text-xs font-semibold text-(--text)">默认参数（defaultParams）</span>
                        <label className="inline-flex items-center gap-2 text-xs text-(--text-muted)">
                            <span>JSON 编辑</span>
                            <Switch checked={jsonMode} onChange={handleToggleJsonMode} label="切换 JSON 编辑模式"/>
                        </label>
                    </div>

                    {jsonMode ? (
                        <Textarea
                            value={rawParamsJson}
                            onChange={(e) => setRawParamsJson(e.target.value)}
                            className="font-mono text-xs"
                            placeholder='{"temperature": 0.7}'
                        />
                    ) : modelType === 'CHAT' ? (
                        <div className="grid grid-cols-1 sm:grid-cols-3 gap-3">
                            <div>
                                <label className="block text-xs text-(--text-muted) mb-1">temperature</label>
                                <Input value={temperature} onChange={(e) => setTemperature(e.target.value)}
                                       placeholder="0.7"/>
                            </div>
                            <div>
                                <label className="block text-xs text-(--text-muted) mb-1">max_tokens</label>
                                <Input value={maxTokens} onChange={(e) => setMaxTokens(e.target.value)}
                                       placeholder="2048"/>
                            </div>
                            {effectiveProtocol === 'OPENAI_RESPONSES' && (
                                <div>
                                    <label
                                        className="block text-xs text-(--text-muted) mb-1">reasoning_effort</label>
                                    <Select value={reasoningEffort}
                                            onChange={(e) => setReasoningEffort(e.target.value)}>
                                        <option value="">默认</option>
                                        <option value="low">low</option>
                                        <option value="medium">medium</option>
                                        <option value="high">high</option>
                                    </Select>
                                </div>
                            )}
                        </div>
                    ) : modelType === 'EMBEDDING' ? (
                        <div>
                            <label className="block text-xs text-(--text-muted) mb-1">
                                dimensions（向量维度，正整数）
                            </label>
                            <Input value={dimensions} onChange={(e) => setDimensions(e.target.value)}
                                   placeholder="1024"/>
                        </div>
                    ) : modelType === 'ASR' ? (
                        <div className="space-y-3">
                            <div className="grid grid-cols-3 gap-3">
                                <div>
                                    <label className="block text-xs text-(--text-muted) mb-1">language</label>
                                    <Input value={asrLanguage} onChange={(e) => setAsrLanguage(e.target.value)}/>
                                </div>
                                <div>
                                    <label className="block text-xs text-(--text-muted) mb-1">format</label>
                                    <Input value={asrFormat} onChange={(e) => setAsrFormat(e.target.value)}/>
                                </div>
                                <div>
                                    <label className="block text-xs text-(--text-muted) mb-1">sample_rate</label>
                                    <Input value={asrSampleRate} onChange={(e) => setAsrSampleRate(e.target.value)}/>
                                </div>
                            </div>
                            <div className="flex items-center justify-between">
                                <span className="text-xs text-(--text-subtle)">开启服务端 VAD 断句</span>
                                <Switch checked={enableTurnDetection} onChange={setEnableTurnDetection}/>
                            </div>
                            {enableTurnDetection && (
                                <div className="grid grid-cols-3 gap-3">
                                    <div>
                                        <label
                                            className="block text-xs text-(--text-muted) mb-1">turn_detection_type</label>
                                        <Input value={turnDetectionType}
                                               onChange={(e) => setTurnDetectionType(e.target.value)}/>
                                    </div>
                                    <div>
                                        <label className="block text-xs text-(--text-muted) mb-1">threshold</label>
                                        <Input
                                            value={turnDetectionThreshold}
                                            onChange={(e) => setTurnDetectionThreshold(e.target.value)}
                                        />
                                    </div>
                                    <div>
                                        <label
                                            className="block text-xs text-(--text-muted) mb-1">silence_ms</label>
                                        <Input
                                            value={turnDetectionSilenceMs}
                                            onChange={(e) => setTurnDetectionSilenceMs(e.target.value)}
                                        />
                                    </div>
                                </div>
                            )}
                        </div>
                    ) : modelType === 'TTS' ? (
                        <div className="grid grid-cols-2 sm:grid-cols-3 gap-3">
                            <div>
                                <label className="block text-xs text-(--text-muted) mb-1">voice（音色）</label>
                                <Input value={ttsVoice} onChange={(e) => setTtsVoice(e.target.value)}/>
                            </div>
                            <div>
                                <label className="block text-xs text-(--text-muted) mb-1">mode</label>
                                <Input value={ttsMode} onChange={(e) => setTtsMode(e.target.value)}/>
                            </div>
                            <div>
                                <label className="block text-xs text-(--text-muted) mb-1">language_type</label>
                                <Input value={ttsLanguageType} onChange={(e) => setTtsLanguageType(e.target.value)}/>
                            </div>
                            <div>
                                <label className="block text-xs text-(--text-muted) mb-1">speech_rate</label>
                                <Input value={ttsSpeechRate} onChange={(e) => setTtsSpeechRate(e.target.value)}/>
                            </div>
                            <div>
                                <label className="block text-xs text-(--text-muted) mb-1">volume</label>
                                <Input value={ttsVolume} onChange={(e) => setTtsVolume(e.target.value)}/>
                            </div>
                        </div>
                    ) : (
                        <p className="text-xs text-(--text-muted)">如需自定义参数，请开启右上角 JSON 编辑模式。</p>
                    )}
                </div>

                <div
                    className="flex items-center justify-between px-3 py-2.5 rounded-md bg-(--surface-sunken) border border-(--border)">
                    <span className="text-xs font-medium text-(--text-subtle)">启用该模型</span>
                    <Switch checked={enabled} onChange={setEnabled} label="启用该模型"/>
                </div>
            </form>
        </Modal>
    );
}
