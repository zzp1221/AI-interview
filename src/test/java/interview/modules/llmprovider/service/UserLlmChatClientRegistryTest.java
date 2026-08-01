package interview.modules.llmprovider.service;

import interview.modules.llmprovider.model.UserLlmProviderEntity;
import interview.modules.llmprovider.model.UserLlmSettingsEntity;
import interview.modules.llmprovider.repository.UserLlmProviderRepository;
import interview.modules.llmprovider.repository.UserLlmSettingsRepository;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.client.ChatClient;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class UserLlmChatClientRegistryTest {

    @Test
    void usesTheSiteChatClientWhenTheUserKeepsTheEnvironmentDefault() {
        ChatClient.Builder environmentBuilder = mock(ChatClient.Builder.class);
        ChatClient environmentClient = mock(ChatClient.class);
        when(environmentBuilder.build()).thenReturn(environmentClient);
        UserLlmSettingsRepository settings = mock(UserLlmSettingsRepository.class);
        when(settings.findById(24L)).thenReturn(Optional.of(
            new UserLlmSettingsEntity(24L, UserLlmSettingsEntity.ENVIRONMENT_PROVIDER)));
        UserLlmChatClientRegistry registry = new UserLlmChatClientRegistry(environmentBuilder,
            mock(UserLlmProviderRepository.class), settings, new ProviderApiKeyEncryptionService("test-key"));

        assertThat(registry.getDefaultChatClient(24L)).isSameAs(environmentClient);
        assertThat(registry.getDefaultChatClient(24L)).isSameAs(environmentClient);
        verify(environmentBuilder).build();
    }

    @Test
    void createsAClientOnlyFromTheUsersOwnAllowlistedProvider() {
        UserLlmProviderRepository providers = mock(UserLlmProviderRepository.class);
        ProviderApiKeyEncryptionService encryption = new ProviderApiKeyEncryptionService("test-key");
        var encrypted = encryption.encrypt("provider-secret");
        when(providers.findByUserIdAndProviderId(24L, "deepseek")).thenReturn(Optional.of(
            new UserLlmProviderEntity(24L, "deepseek", "deepseek-chat",
                encrypted.nonce(), encrypted.ciphertext())));
        UserLlmChatClientRegistry registry = new UserLlmChatClientRegistry(mock(ChatClient.Builder.class),
            providers, mock(UserLlmSettingsRepository.class), encryption);

        ChatClient first = registry.getChatClient(24L, "deepseek");
        ChatClient second = registry.getChatClient(24L, "deepseek");

        assertThat(first).isSameAs(second);
        verify(providers, org.mockito.Mockito.times(2)).findByUserIdAndProviderId(24L, "deepseek");
    }

    @Test
    void capturesTheConfiguredModelAtSessionCreation() {
        UserLlmSettingsRepository settings = mock(UserLlmSettingsRepository.class);
        UserLlmProviderRepository providers = mock(UserLlmProviderRepository.class);
        when(settings.findById(24L)).thenReturn(Optional.of(new UserLlmSettingsEntity(24L, "deepseek")));
        when(providers.findByUserIdAndProviderId(24L, "deepseek")).thenReturn(Optional.of(
            new UserLlmProviderEntity(24L, "deepseek", "deepseek-chat", "nonce", "encrypted")));
        UserLlmChatClientRegistry registry = new UserLlmChatClientRegistry(mock(ChatClient.Builder.class),
            providers, settings, new ProviderApiKeyEncryptionService("test-key"));

        assertThat(registry.resolveProviderSelection(24L, null))
            .isEqualTo(new UserLlmChatClientRegistry.ProviderSelection("deepseek", "deepseek-chat"));
        assertThatThrownBy(() -> registry.resolveProviderSelection(25L, "deepseek"))
            .hasMessageContaining("请先配置");
    }
}
