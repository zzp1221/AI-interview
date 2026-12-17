package interview.modules.llmprovider.dto;

import java.util.List;

public record UserLlmSettingsDTO(
    String defaultProviderId,
    boolean encryptionConfigured,
    List<ProviderCatalogItemDTO> providers
) {
}
