package interview.modules.llmprovider.service;

import interview.common.exception.BusinessException;
import interview.common.exception.ErrorCode;
import interview.modules.llmprovider.model.LlmProviderPreset;
import interview.modules.llmprovider.model.UserLlmProviderEntity;
import interview.modules.llmprovider.model.UserLlmSettingsEntity;
import interview.modules.llmprovider.repository.UserLlmProviderRepository;
import interview.modules.llmprovider.repository.UserLlmSettingsRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.openai.OpenAiChatModel;
import org.springframework.ai.openai.OpenAiChatOptions;
import org.springframework.ai.openai.api.OpenAiApi;
import org.springframework.stereotype.Service;

import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

@Service
@RequiredArgsConstructor
public class UserLlmChatClientRegistry {

    private final ChatClient.Builder environmentChatClientBuilder;
    private final UserLlmProviderRepository providerRepository;
    private final UserLlmSettingsRepository settingsRepository;
    private final ProviderApiKeyEncryptionService encryptionService;
    private final ConcurrentMap<UserProviderKey, CachedClient> clients = new ConcurrentHashMap<>();
    private volatile ChatClient environmentChatClient;

    public ChatClient getDefaultChatClient(Long userId) {
        String providerId = resolveDefaultProviderId(userId);
        if (UserLlmSettingsEntity.ENVIRONMENT_PROVIDER.equals(providerId)) {
            return getEnvironmentChatClient();
        }
        return getChatClient(userId, providerId);
    }

    public ProviderSelection resolveProviderSelection(Long userId, String requestedProviderId) {
        String providerId = requestedProviderId == null || requestedProviderId.isBlank()
            ? resolveDefaultProviderId(userId) : requestedProviderId.strip();
        if (UserLlmSettingsEntity.ENVIRONMENT_PROVIDER.equals(providerId)) {
            return new ProviderSelection(providerId, null);
        }
        LlmProviderPreset preset = LlmProviderPreset.fromId(providerId);
        UserLlmProviderEntity provider = requireProvider(userId, preset);
        return new ProviderSelection(providerId, provider.getModel());
    }

    public ChatClient getChatClient(Long userId, String providerId) {
        return getChatClient(userId, providerId, null);
    }

    public ChatClient getChatClient(Long userId, String providerId, String modelSnapshot) {
        LlmProviderPreset preset = LlmProviderPreset.fromId(providerId);
        UserLlmProviderEntity provider = requireProvider(userId, preset);
        UserProviderKey key = new UserProviderKey(userId, providerId);
        String model = modelSnapshot == null || modelSnapshot.isBlank() ? provider.getModel() : modelSnapshot;
        ProviderSnapshot snapshot = new ProviderSnapshot(model,
            provider.getApiKeyNonce(), provider.getApiKeyCiphertext());
        CachedClient cached = clients.compute(key, (ignored, existing) -> {
            if (existing != null && existing.snapshot().equals(snapshot)) {
                return existing;
            }
            return new CachedClient(snapshot, buildClient(preset, snapshot));
        });
        return cached.client();
    }

    private UserLlmProviderEntity requireProvider(Long userId, LlmProviderPreset preset) {
        return providerRepository.findByUserIdAndProviderId(userId, preset.id())
            .orElseThrow(() -> new BusinessException(ErrorCode.BAD_REQUEST,
                "请先配置 " + preset.displayName() + " 模型服务"));
    }

    private String resolveDefaultProviderId(Long userId) {
        if (userId == null) {
            return UserLlmSettingsEntity.ENVIRONMENT_PROVIDER;
        }
        return settingsRepository.findById(userId)
            .map(UserLlmSettingsEntity::getDefaultProviderId)
            .orElse(UserLlmSettingsEntity.ENVIRONMENT_PROVIDER);
    }

    public ChatClient getEnvironmentChatClient() {
        ChatClient current = environmentChatClient;
        if (current == null) {
            synchronized (this) {
                current = environmentChatClient;
                if (current == null) {
                    current = environmentChatClientBuilder.build();
                    environmentChatClient = current;
                }
            }
        }
        return current;
    }

    public void evict(Long userId, String providerId) {
        clients.remove(new UserProviderKey(userId, providerId));
    }

    private ChatClient buildClient(LlmProviderPreset preset, ProviderSnapshot snapshot) {
        try {
            String apiKey = encryptionService.decrypt(snapshot.nonce(), snapshot.ciphertext());
            OpenAiApi api = OpenAiApi.builder()
                .baseUrl(preset.baseUrl())
                .apiKey(apiKey)
                .build();
            OpenAiChatOptions options = OpenAiChatOptions.builder()
                .model(snapshot.model())
                .temperature(0.2)
                .build();
            OpenAiChatModel model = OpenAiChatModel.builder()
                .openAiApi(api)
                .defaultOptions(options)
                .build();
            return ChatClient.builder(model).build();
        } catch (BusinessException e) {
            throw e;
        } catch (Exception e) {
            throw new BusinessException(ErrorCode.AI_SERVICE_ERROR, "创建模型服务客户端失败");
        }
    }

    private record UserProviderKey(Long userId, String providerId) {
    }

    public record ProviderSelection(String providerId, String model) {
    }

    private record ProviderSnapshot(String model, String nonce, String ciphertext) {
    }

    private record CachedClient(ProviderSnapshot snapshot, ChatClient client) {
    }
}
