export interface ProviderCatalogItem {
  id: string;
  name: string;
  baseUrl: string;
  defaultModel: string;
  suggestedModels: string[];
  configured: boolean;
  model: string;
  maskedApiKey: string | null;
  isDefault: boolean;
}

export interface UserLlmSettings {
  defaultProviderId: string;
  encryptionConfigured: boolean;
  providers: ProviderCatalogItem[];
}

export interface ProviderConnectionTest {
  success: boolean;
  providerName: string;
  model: string;
  message: string;
}
