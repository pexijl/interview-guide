import {useCallback, useEffect, useState} from 'react';
import {aiConfigApi} from '../api/aiConfig';
import {getErrorMessage} from '../api/request';
import {useAuth} from '../context/AuthContext';
import type {ProtocolDescriptor, ProviderConfigDTO} from '../types/aiConfig';
import {Badge, SegmentedControl, useToast} from '../components/ui';
import {ActivePreferencesPanel} from '../components/settings/ActivePreferencesPanel';
import {ProviderListPanel} from '../components/settings/ProviderListPanel';
import {ProviderFormModal} from '../components/settings/ProviderFormModal';
import {ModelListDrawer} from '../components/settings/ModelListDrawer';

type SettingsTab = 'preferences' | 'providers';

const TAB_OPTIONS: { value: SettingsTab; label: string }[] = [
    {value: 'preferences', label: '生效模型偏好'},
    {value: 'providers', label: '供应商与模型目录'},
];

export default function SettingsPage() {
    const {isAdmin} = useAuth();
    const toast = useToast();

    const [activeTab, setActiveTab] = useState<SettingsTab>('preferences');
    const [protocols, setProtocols] = useState<ProtocolDescriptor[]>([]);
    const [providers, setProviders] = useState<ProviderConfigDTO[]>([]);
    const [loading, setLoading] = useState(true);
    const [refreshKey, setRefreshKey] = useState(0);

    const [providerModalOpen, setProviderModalOpen] = useState(false);
    const [editingProvider, setEditingProvider] = useState<ProviderConfigDTO | null>(null);
    const [drawerProvider, setDrawerProvider] = useState<ProviderConfigDTO | null>(null);

    const loadBaseData = useCallback(async () => {
        setLoading(true);
        try {
            const [protocolList, providerList] = await Promise.all([
                aiConfigApi.listProtocols(),
                aiConfigApi.listProviders(),
            ]);
            setProtocols(protocolList);
            setProviders(providerList);
            setDrawerProvider((curr) =>
                curr ? providerList.find((p) => p.id === curr.id) ?? null : null
            );
        } catch (error) {
            toast.error(getErrorMessage(error));
        } finally {
            setLoading(false);
        }
    }, [toast]);

    useEffect(() => {
        void loadBaseData();
    }, [loadBaseData]);

    const handleDataChanged = () => {
        void loadBaseData();
        setRefreshKey((k) => k + 1);
    };

    return (
        <div className="space-y-6">
            <header className="flex flex-wrap items-end justify-between gap-4">
                <div>
                    <div className="flex items-center gap-2.5">
                        <h1 className="text-2xl font-bold text-(--text)">AI 配置中心</h1>
                        <Badge variant={isAdmin ? 'ai' : 'neutral'}>
                            {isAdmin ? '管理员权限' : '个人空间 (BYOK)'}
                        </Badge>
                    </div>
                    <p className="text-sm text-(--text-muted) mt-1">
                        管理对话、向量、实时语音识别与语音合成供应商、模型目录及个人生效偏好
                    </p>
                </div>

                <SegmentedControl value={activeTab} options={TAB_OPTIONS} onChange={setActiveTab}/>
            </header>

            {activeTab === 'preferences' ? (
                <ActivePreferencesPanel refreshKey={refreshKey}/>
            ) : (
                <ProviderListPanel
                    providers={providers}
                    loading={loading}
                    isAdmin={isAdmin}
                    onAdd={() => {
                        setEditingProvider(null);
                        setProviderModalOpen(true);
                    }}
                    onEdit={(p) => {
                        setEditingProvider(p);
                        setProviderModalOpen(true);
                    }}
                    onOpenModels={setDrawerProvider}
                    onChanged={handleDataChanged}
                />
            )}

            <ProviderFormModal
                open={providerModalOpen}
                provider={editingProvider}
                protocols={protocols}
                isAdmin={isAdmin}
                onClose={() => setProviderModalOpen(false)}
                onSaved={handleDataChanged}
            />

            <ModelListDrawer
                provider={drawerProvider}
                protocols={protocols}
                isAdmin={isAdmin}
                onClose={() => setDrawerProvider(null)}
                onChanged={handleDataChanged}
            />
        </div>
    );
}
