package interview.modules.llmprovider.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public record SaveUserProviderRequest(
    @NotBlank
    @Size(max = 128)
    @Pattern(regexp = "[A-Za-z0-9._:/-]+", message = "模型名称只能包含字母、数字、点、下划线、冒号、斜线和短横线")
    String model,
    @Size(max = 512)
    String apiKey
) {
}
