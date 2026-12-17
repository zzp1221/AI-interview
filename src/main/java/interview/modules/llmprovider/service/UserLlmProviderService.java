package interview.modules.llmprovider.service;

import interview.common.exception.BusinessException;
import interview.common.exception.ErrorCode;
import interview.modules.llmprovider.dto.ProviderCatalogItemDTO;
import interview.modules.llmprovider.dto.SaveUserProviderRequest;
import interview.modules.llmprovider.dto.UserLlmSettingsDTO;
import interview.modules.llmprovider.model.LlmProviderPreset;
import interview.modules.llmprovider.model.UserLlmProviderEntity;
import interview.modules.llmprovider.model.UserLlmSettingsEntity;
import interview.modules.llmprovider.repository.UserLlmProviderRepository;
import interview.modules.llmprovider.repository.UserLlmSettingsRepository;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class UserLlmProviderService {

    private static final Pattern MODEL_NAME = Pattern.compile("[A-Za-z0-9._:/-]{1,128}");
    private final UserLlmProviderRepository providerRepository;
    private final UserLlmSettingsRepository settingsRepository;
    private final ProviderApiKeyEncryptionService encryptionService;

    @Transactional(readOnly = true)
    public UserLlmSettingsDTO getSettings(Long userId) {
        String defaultProviderId = settingsRepository.findById(userId)
            .map(UserLlmSettingsEntity::getDefaultProviderId)
            .orElse(UserLlmSettingsEntity.ENVIRONMENT_PROVIDER);
        Map<String, UserLlmProviderEntity> configured = providerRepository.findAllByUserId(userId).stream()
            .collect(Collectors.toMap(UserLlmProviderEntity::getProviderId, provider -> provider));
        List<ProviderCatalogItemDTO> providers = LlmProviderPreset.all().stream()
            .map(preset -> {
                UserLlmProviderEntity saved = configured.get(preset.id());
                return new ProviderCatalogItemDTO(preset.id(), preset.displayName(), preset.baseUrl(),
                    preset.defaultModel(), preset.suggestedModels(), saved != null,
                    saved == null ? preset.defaultModel() : saved.getModel(),
                    saved == null ? null : "••••••••",
                    preset.id().equals(defaultProviderId));
            })
            .toList();
        return new UserLlmSettingsDTO(defaultProviderId, encryptionService.isConfigured(), providers);
    }

    @Transactional
    public void saveProvider(Long userId, String providerId, @Valid SaveUserProviderRequest request) {
        LlmProviderPreset.fromId(providerId);
        String model = normalizeModel(request.model());
        UserLlmProviderEntity existing = providerRepository.findByUserIdAndProviderId(userId, providerId)
            .orElse(null);
        String apiKey = request.apiKey() == null ? null : request.apiKey().trim();
        if (apiKey != null && apiKey.isBlank()) {
            apiKey = null;
        }
        if (existing == null && apiKey == null) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "首次配置时必须填写 API Key");
        }
        ProviderApiKeyEncryptionService.EncryptedKey encrypted =
            apiKey == null ? null : encryptionService.encrypt(apiKey);
        if (existing == null) {
            providerRepository.save(new UserLlmProviderEntity(userId, providerId, model,
                encrypted.nonce(), encrypted.ciphertext()));
        } else {
            existing.update(model, encrypted == null ? null : encrypted.nonce(),
                encrypted == null ? null : encrypted.ciphertext());
        }
    }

    @Transactional
    public void setDefaultProvider(Long userId, String providerId) {
        if (!UserLlmSettingsEntity.ENVIRONMENT_PROVIDER.equals(providerId)) {
            LlmProviderPreset.fromId(providerId);
            if (providerRepository.findByUserIdAndProviderId(userId, providerId).isEmpty()) {
                throw new BusinessException(ErrorCode.BAD_REQUEST, "请先配置所选模型服务");
            }
        }
        UserLlmSettingsEntity settings = settingsRepository.findById(userId)
            .orElseGet(() -> new UserLlmSettingsEntity(userId, UserLlmSettingsEntity.ENVIRONMENT_PROVIDER));
        settings.setDefaultProviderId(providerId);
        settingsRepository.save(settings);
    }

    @Transactional
    public void deleteProvider(Long userId, String providerId) {
        LlmProviderPreset.fromId(providerId);
        String selectedDefault = settingsRepository.findById(userId)
            .map(UserLlmSettingsEntity::getDefaultProviderId)
            .orElse(UserLlmSettingsEntity.ENVIRONMENT_PROVIDER);
        if (providerId.equals(selectedDefault)) {
            setDefaultProvider(userId, UserLlmSettingsEntity.ENVIRONMENT_PROVIDER);
        }
        providerRepository.deleteByUserIdAndProviderId(userId, providerId);
    }

    public UserLlmProviderEntity requireProvider(Long userId, String providerId) {
        return providerRepository.findByUserIdAndProviderId(userId, providerId)
            .orElseThrow(() -> new BusinessException(ErrorCode.BAD_REQUEST,
                "请先在模型设置中配置 " + LlmProviderPreset.fromId(providerId).displayName()));
    }

    private String normalizeModel(String model) {
        String normalized = model == null ? "" : model.trim();
        if (!MODEL_NAME.matcher(normalized).matches()) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "模型名称格式无效");
        }
        return normalized;
    }
}
