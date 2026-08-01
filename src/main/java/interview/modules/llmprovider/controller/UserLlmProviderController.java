package interview.modules.llmprovider.controller;

import interview.common.result.Result;
import interview.common.annotation.RateLimit;
import interview.common.security.CurrentUserProvider;
import interview.modules.llmprovider.dto.ProviderConnectionTestDTO;
import interview.modules.llmprovider.dto.SaveUserProviderRequest;
import interview.modules.llmprovider.dto.SelectDefaultProviderRequest;
import interview.modules.llmprovider.dto.UserLlmSettingsDTO;
import interview.modules.llmprovider.service.ProviderConnectionTestService;
import interview.modules.llmprovider.service.UserLlmProviderService;
import interview.modules.llmprovider.service.UserLlmChatClientRegistry;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/llm-provider")
@RequiredArgsConstructor
public class UserLlmProviderController {

    private final UserLlmProviderService providerService;
    private final ProviderConnectionTestService connectionTestService;
    private final UserLlmChatClientRegistry chatClientRegistry;
    private final CurrentUserProvider currentUserProvider;

    @GetMapping("/settings")
    public Result<UserLlmSettingsDTO> getSettings() {
        return Result.success(providerService.getSettings(currentUserProvider.getRequiredUserId()));
    }

    @PutMapping("/{providerId}")
    @RateLimit(dimensions = {RateLimit.Dimension.USER}, count = 5)
    public Result<Void> saveProvider(
        @PathVariable String providerId,
        @Valid @RequestBody SaveUserProviderRequest request
    ) {
        Long userId = currentUserProvider.getRequiredUserId();
        providerService.saveProvider(userId, providerId, request);
        chatClientRegistry.evict(userId, providerId);
        return Result.success();
    }

    @DeleteMapping("/{providerId}")
    @RateLimit(dimensions = {RateLimit.Dimension.USER}, count = 5)
    public Result<Void> deleteProvider(@PathVariable String providerId) {
        Long userId = currentUserProvider.getRequiredUserId();
        providerService.deleteProvider(userId, providerId);
        chatClientRegistry.evict(userId, providerId);
        return Result.success();
    }

    @PutMapping("/default")
    @RateLimit(dimensions = {RateLimit.Dimension.USER}, count = 10)
    public Result<Void> setDefaultProvider(@Valid @RequestBody SelectDefaultProviderRequest request) {
        providerService.setDefaultProvider(currentUserProvider.getRequiredUserId(), request.providerId());
        return Result.success();
    }

    @PostMapping("/{providerId}/test")
    @RateLimit(dimensions = {RateLimit.Dimension.USER}, count = 5)
    public Result<ProviderConnectionTestDTO> testProvider(@PathVariable String providerId) {
        return Result.success(connectionTestService.test(currentUserProvider.getRequiredUserId(), providerId));
    }
}
