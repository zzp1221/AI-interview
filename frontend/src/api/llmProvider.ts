import {request} from './request';
import type {ProviderConnectionTest, UserLlmSettings} from '../types/llmProvider';

export const llmProviderApi = {
  getSettings(): Promise<UserLlmSettings> {
    return request.get<UserLlmSettings>('/api/llm-provider/settings');
  },

  saveProvider(providerId: string, model: string, apiKey?: string): Promise<void> {
    return request.put<void>(`/api/llm-provider/${providerId}`, {model, apiKey});
  },

  setDefault(providerId: string): Promise<void> {
    return request.put<void>('/api/llm-provider/default', {providerId});
  },

  deleteProvider(providerId: string): Promise<void> {
    return request.delete<void>(`/api/llm-provider/${providerId}`);
  },

  testProvider(providerId: string): Promise<ProviderConnectionTest> {
    return request.post<ProviderConnectionTest>(`/api/llm-provider/${providerId}/test`, undefined, {timeout: 60000});
  },
};
