package interview.modules.llmprovider.service;

import interview.common.exception.BusinessException;
import interview.modules.llmprovider.dto.SaveUserProviderRequest;
import interview.modules.llmprovider.model.UserLlmProviderEntity;
import interview.modules.llmprovider.model.UserLlmSettingsEntity;
import interview.modules.llmprovider.repository.UserLlmProviderRepository;
import interview.modules.llmprovider.repository.UserLlmSettingsRepository;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class UserLlmProviderServiceTest {

    private final UserLlmProviderRepository providers = mock(UserLlmProviderRepository.class);
    private final UserLlmSettingsRepository settings = mock(UserLlmSettingsRepository.class);
    private final UserLlmProviderService service = new UserLlmProviderService(providers, settings,
        new ProviderApiKeyEncryptionService("test-encryption-key"));

    @Test
    void savesApiKeyEncryptedAndKeepsUserOwnership() {
        when(providers.findByUserIdAndProviderId(12L, "deepseek")).thenReturn(Optional.empty());

        service.saveProvider(12L, "deepseek", new SaveUserProviderRequest("deepseek-chat", "private-key"));

        var captor = org.mockito.ArgumentCaptor.forClass(UserLlmProviderEntity.class);
        verify(providers).save(captor.capture());
        assertThat(captor.getValue().getUserId()).isEqualTo(12L);
        assertThat(captor.getValue().getProviderId()).isEqualTo("deepseek");
        assertThat(captor.getValue().getModel()).isEqualTo("deepseek-chat");
        assertThat(captor.getValue().getApiKeyCiphertext()).doesNotContain("private-key");
    }

    @Test
    void requiresAnAllowlistedProviderAndEncryptableKey() {
        when(providers.findByUserIdAndProviderId(12L, "deepseek")).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.saveProvider(12L, "unknown",
            new SaveUserProviderRequest("model-x", "private-key"))).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> service.saveProvider(12L, "deepseek",
            new SaveUserProviderRequest("model-x", null))).isInstanceOf(BusinessException.class);
        verify(providers, never()).save(any());
    }

    @Test
    void keepsDefaultProviderScopedToUserAndRequiresConfiguration() {
        when(providers.findByUserIdAndProviderId(12L, "deepseek")).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.setDefaultProvider(12L, "deepseek"))
            .isInstanceOf(BusinessException.class);

        service.setDefaultProvider(12L, UserLlmSettingsEntity.ENVIRONMENT_PROVIDER);

        var captor = org.mockito.ArgumentCaptor.forClass(UserLlmSettingsEntity.class);
        verify(settings).save(captor.capture());
        assertThat(captor.getValue().getDefaultProviderId()).isEqualTo("environment");
    }

    @Test
    void listsOnlyTheProvidersOwnedByRequestedUserWithoutReturningSecrets() {
        UserLlmProviderEntity configuredProvider = mock(UserLlmProviderEntity.class);
        when(configuredProvider.getProviderId()).thenReturn("deepseek");
        when(configuredProvider.getModel()).thenReturn("deepseek-chat");
        when(providers.findAllByUserId(12L)).thenReturn(List.of(configuredProvider));

        var result = service.getSettings(12L);

        assertThat(result.providers()).filteredOn(provider -> provider.id().equals("deepseek"))
            .singleElement()
            .satisfies(provider -> {
                assertThat(provider.configured()).isTrue();
                assertThat(provider.maskedApiKey()).isEqualTo("••••••••");
            });
        verify(settings).findById(12L);
        verify(providers).findAllByUserId(12L);
    }
}
