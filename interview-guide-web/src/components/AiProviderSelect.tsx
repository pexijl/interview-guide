import {useEffect, useState} from 'react';
import {aiConfigApi} from '../api/aiConfig';
import type {AvailableProviderModelsDTO} from '../types/aiConfig';
import {Select} from './ui';

interface AiProviderSelectProps {
    value: string;
    onChange: (providerCode: string) => void;
    label?: string;
    disabled?: boolean;
    className?: string;
}

export function AiProviderSelect({
                                     value,
                                     onChange,
                                     label = 'AI 供应商覆盖（可选）',
                                     disabled = false,
                                     className = '',
                                 }: AiProviderSelectProps) {
    const [providers, setProviders] = useState<AvailableProviderModelsDTO[]>([]);

    useEffect(() => {
        let active = true;
        aiConfigApi
            .listAvailableModels('CHAT', 'DEFAULT')
            .then((list) => {
                if (active) setProviders(list);
            })
            .catch(() => {
                // 静默回退为默认偏好，不阻塞业务表单
            });
        return () => {
            active = false;
        };
    }, []);

    return (
        <div className={className}>
            <label className="block text-xs font-medium text-(--text-subtle) mb-1.5">
                {label}
            </label>
            <Select
                value={value}
                disabled={disabled}
                onChange={(e) => onChange(e.target.value)}
            >
                <option value="">跟随我的默认模型偏好（推荐）</option>
                {providers.map((p) => (
                    <option key={p.providerId} value={p.providerCode}>
                        {p.displayName} ({p.providerCode})
                        {p.scope === 'USER' ? ' · 个人' : ''}
                    </option>
                ))}
            </Select>
        </div>
    );
}

export default AiProviderSelect;
