package interview.modules.llmprovider.dto;

import java.util.List;

public record ProviderCatalogItemDTO(
    String id,
    String name,
    String baseUrl,
    String defaultModel,
    List<String> suggestedModels,
    boolean configured,
    String model,
    String maskedApiKey,
    boolean isDefault
) {
}
