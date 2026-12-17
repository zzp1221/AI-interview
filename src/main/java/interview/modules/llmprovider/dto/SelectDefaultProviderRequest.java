package interview.modules.llmprovider.dto;

import jakarta.validation.constraints.NotBlank;

public record SelectDefaultProviderRequest(@NotBlank String providerId) {
}
