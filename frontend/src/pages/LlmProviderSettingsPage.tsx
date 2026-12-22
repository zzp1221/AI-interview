import {useEffect, useState} from 'react';
import {Check, Circle, LoaderCircle, PlugZap, Save, Trash2} from 'lucide-react';
import {llmProviderApi} from '../api/llmProvider';
import type {ProviderCatalogItem, UserLlmSettings} from '../types/llmProvider';

export default function LlmProviderSettingsPage() {
  const [settings, setSettings] = useState<UserLlmSettings | null>(null);
  const [models, setModels] = useState<Record<string, string>>({});
  const [apiKeys, setApiKeys] = useState<Record<string, string>>({});
  const [busy, setBusy] = useState<string | null>(null);
  const [notice, setNotice] = useState('');
  const [error, setError] = useState('');

  const load = async () => {
    try {
      const next = await llmProviderApi.getSettings();
      setSettings(next);
      setModels(Object.fromEntries(next.providers.map(provider => [provider.id, provider.model])));
    } catch (reason) {
      setError(reason instanceof Error ? reason.message : '读取模型设置失败');
    }
  };

  useEffect(() => {
    void load();
  }, []);

  const updateDefault = async (providerId: string) => {
    setBusy(`default:${providerId}`);
    setError('');
    setNotice('');
    try {
      await llmProviderApi.setDefault(providerId);
      await load();
      setNotice('默认模型服务已更新');
    } catch (reason) {
      setError(reason instanceof Error ? reason.message : '更新默认模型服务失败');
    } finally {
      setBusy(null);
    }
  };

  const saveProvider = async (provider: ProviderCatalogItem) => {
    setBusy(provider.id);
    setError('');
    setNotice('');
    try {
      await llmProviderApi.saveProvider(provider.id, models[provider.id] ?? provider.defaultModel, apiKeys[provider.id]);
      setApiKeys(current => ({...current, [provider.id]: ''}));
      await load();
      setNotice(`${provider.name} 配置已保存`);
    } catch (reason) {
      setError(reason instanceof Error ? reason.message : '保存模型服务失败');
    } finally {
      setBusy(null);
    }
  };

  const testProvider = async (provider: ProviderCatalogItem) => {
    setBusy(`test:${provider.id}`);
    setError('');
    setNotice('');
    try {
      const result = await llmProviderApi.testProvider(provider.id);
      if (result.success) {
        setNotice(`${result.providerName} · ${result.model} 连接成功`);
      } else {
        setError(result.message);
      }
    } catch (reason) {
      setError(reason instanceof Error ? reason.message : '连接模型服务失败');
    } finally {
      setBusy(null);
    }
  };

  const removeProvider = async (provider: ProviderCatalogItem) => {
    setBusy(`delete:${provider.id}`);
    setError('');
    setNotice('');
    try {
      await llmProviderApi.deleteProvider(provider.id);
      await load();
      setNotice(`${provider.name} 配置已删除`);
    } catch (reason) {
      setError(reason instanceof Error ? reason.message : '删除模型服务失败');
    } finally {
      setBusy(null);
    }
  };

  return (
    <main className="mx-auto max-w-5xl space-y-8 px-4 py-8 text-slate-100 sm:px-6">
      <header className="max-w-2xl">
        <p className="text-sm font-medium uppercase tracking-[0.2em] text-cyan-300">模型服务</p>
        <h1 className="mt-2 text-3xl font-semibold tracking-tight">AI 模型设置</h1>
        <p className="mt-3 leading-7 text-slate-400">
          默认模型用于文字面试出题、JD 解析、简历分析、邀约解析和新建语音面试。API Key 在服务端加密保存。
        </p>
      </header>

      {error && <p role="alert" className="rounded-xl border border-red-400/30 bg-red-950/50 p-4 text-sm text-red-200">{error}</p>}
      {notice && <p role="status" className="rounded-xl border border-emerald-400/30 bg-emerald-950/40 p-4 text-sm text-emerald-200">{notice}</p>}

      {!settings ? (
        <div className="flex items-center gap-3 text-slate-400"><LoaderCircle className="h-5 w-5 animate-spin"/>正在加载模型设置</div>
      ) : (
        <section className="space-y-4">
          {!settings.encryptionConfigured && (
            <p role="status" className="rounded-xl border border-amber-300/25 bg-amber-950/35 p-4 text-sm leading-6 text-amber-100">
              保存个人 API Key 前，部署环境需要设置 APP_AI_PROVIDER_ENCRYPTION_KEY。
            </p>
          )}
          <button
            type="button"
            onClick={() => void updateDefault('environment')}
            disabled={busy !== null}
            className="flex w-full items-center justify-between rounded-2xl border border-cyan-300/20 bg-slate-900/80 p-5 text-left transition hover:border-cyan-300/50"
          >
            <span>
              <span className="block font-semibold text-slate-100">使用站点默认模型</span>
              <span className="mt-1 block text-sm text-slate-400">使用部署环境中配置的模型服务</span>
            </span>
            {settings.defaultProviderId === 'environment'
              ? <Check className="h-5 w-5 text-cyan-300"/>
              : <Circle className="h-5 w-5 text-slate-600"/>}
          </button>

          {settings.providers.map(provider => (
            <ProviderCard
              key={provider.id}
              provider={provider}
              model={models[provider.id] ?? provider.model}
              apiKey={apiKeys[provider.id] ?? ''}
              busy={busy}
              isDefault={settings.defaultProviderId === provider.id}
              onModelChange={model => setModels(current => ({...current, [provider.id]: model}))}
              onApiKeyChange={apiKey => setApiKeys(current => ({...current, [provider.id]: apiKey}))}
              onSave={() => void saveProvider(provider)}
              onSelectDefault={() => void updateDefault(provider.id)}
              onTest={() => void testProvider(provider)}
              onDelete={() => void removeProvider(provider)}
            />
          ))}
        </section>
      )}
    </main>
  );
}

interface ProviderCardProps {
  provider: ProviderCatalogItem;
  model: string;
  apiKey: string;
  busy: string | null;
  isDefault: boolean;
  onModelChange: (model: string) => void;
  onApiKeyChange: (apiKey: string) => void;
  onSave: () => void;
  onSelectDefault: () => void;
  onTest: () => void;
  onDelete: () => void;
}

function ProviderCard({
  provider, model, apiKey, busy, isDefault, onModelChange, onApiKeyChange,
  onSave, onSelectDefault, onTest, onDelete
}: ProviderCardProps) {
  const id = `provider-${provider.id}`;
  return (
    <article className="overflow-hidden rounded-2xl border border-cyan-300/15 bg-slate-900/75 shadow-[0_20px_80px_rgba(2,8,23,0.25)]">
      <div className="flex flex-wrap items-start justify-between gap-4 border-b border-slate-700/70 p-5 sm:p-6">
        <div>
          <div className="flex items-center gap-3">
            <h2 className="text-lg font-semibold">{provider.name}</h2>
            {provider.configured && <span className="rounded-full bg-emerald-400/10 px-2.5 py-1 text-xs text-emerald-200">已配置</span>}
          </div>
          <p className="mt-2 break-all font-mono text-xs text-slate-500">{provider.baseUrl}</p>
        </div>
        <button
          type="button"
          onClick={onSelectDefault}
          disabled={!provider.configured || busy !== null || isDefault}
          className="inline-flex items-center gap-2 rounded-full border border-cyan-300/20 px-3 py-2 text-sm text-cyan-100 transition hover:bg-cyan-300/10 disabled:cursor-default disabled:opacity-70"
        >
          {isDefault ? <Check className="h-4 w-4 text-cyan-300"/> : <Circle className="h-4 w-4"/>}
          {isDefault ? '当前默认' : '设为默认'}
        </button>
      </div>

      <div className="grid gap-5 p-5 sm:grid-cols-2 sm:p-6">
        <label className="space-y-2 text-sm text-slate-300">
          <span>模型名称</span>
          <input
            list={id}
            value={model}
            onChange={event => onModelChange(event.target.value)}
            maxLength={128}
            className="w-full rounded-xl border border-slate-700 bg-slate-950/70 px-3 py-2.5 text-slate-100 outline-none transition focus:border-cyan-300/60"
            placeholder={provider.defaultModel}
          />
          <datalist id={id}>
            {provider.suggestedModels.map(suggested => <option key={suggested} value={suggested}/>)}
          </datalist>
        </label>
        <label className="space-y-2 text-sm text-slate-300">
          <span>API Key {provider.configured && <span className="text-slate-500">留空则保留现有密钥</span>}</span>
          <input
            type="password"
            autoComplete="new-password"
            value={apiKey}
            onChange={event => onApiKeyChange(event.target.value)}
            maxLength={512}
            className="w-full rounded-xl border border-slate-700 bg-slate-950/70 px-3 py-2.5 text-slate-100 outline-none transition focus:border-cyan-300/60"
            placeholder={provider.configured ? provider.maskedApiKey ?? '已配置' : '粘贴服务商 API Key'}
          />
        </label>
      </div>

      <div className="flex flex-wrap items-center gap-2 border-t border-slate-700/70 bg-slate-950/30 px-5 py-4 sm:px-6">
        <button
          type="button"
          onClick={onSave}
          disabled={busy !== null || model.trim().length === 0 || (!provider.configured && apiKey.trim().length === 0)}
          className="inline-flex items-center gap-2 rounded-xl bg-cyan-300 px-4 py-2.5 text-sm font-semibold text-slate-950 transition hover:bg-cyan-200 disabled:cursor-not-allowed disabled:opacity-50"
        >
          {busy === provider.id ? <LoaderCircle className="h-4 w-4 animate-spin"/> : <Save className="h-4 w-4"/>}
          保存
        </button>
        <button
          type="button"
          onClick={onTest}
          disabled={busy !== null || !provider.configured}
          className="inline-flex items-center gap-2 rounded-xl border border-slate-700 px-4 py-2.5 text-sm text-slate-200 transition hover:border-cyan-300/40 hover:text-cyan-100 disabled:cursor-not-allowed disabled:opacity-50"
        >
          {busy === `test:${provider.id}` ? <LoaderCircle className="h-4 w-4 animate-spin"/> : <PlugZap className="h-4 w-4"/>}
          测试连接
        </button>
        {provider.configured && (
          <button
            type="button"
            onClick={onDelete}
            disabled={busy !== null}
            className="ml-auto inline-flex items-center gap-2 rounded-xl px-3 py-2.5 text-sm text-slate-400 transition hover:bg-red-400/10 hover:text-red-200 disabled:opacity-50"
          >
            {busy === `delete:${provider.id}` ? <LoaderCircle className="h-4 w-4 animate-spin"/> : <Trash2 className="h-4 w-4"/>}
            删除
          </button>
        )}
      </div>
    </article>
  );
}
