package interview.modules.llmprovider.service;

import interview.modules.llmprovider.dto.ProviderConnectionTestDTO;
import interview.modules.llmprovider.model.LlmProviderPreset;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class ProviderConnectionTestService {

    private final UserLlmProviderService providerService;
    private final UserLlmChatClientRegistry chatClientRegistry;

    public ProviderConnectionTestDTO test(Long userId, String providerId) {
        var provider = providerService.requireProvider(userId, providerId);
        LlmProviderPreset preset = LlmProviderPreset.fromId(providerId);
        try {
            String response = chatClientRegistry.getChatClient(userId, providerId)
                .prompt()
                .user("请仅回复 OK。")
                .call()
                .content();
            if (response == null || response.isBlank()) {
                return new ProviderConnectionTestDTO(false, preset.displayName(), provider.getModel(),
                    "模型服务没有返回内容");
            }
            return new ProviderConnectionTestDTO(true, preset.displayName(), provider.getModel(), "连接成功");
        } catch (Exception e) {
            return new ProviderConnectionTestDTO(false, preset.displayName(), provider.getModel(),
                "连接失败，请检查 API Key、模型名称和服务额度");
        }
    }
}
