package interview.modules.llmprovider.model;

import interview.common.exception.BusinessException;
import interview.common.exception.ErrorCode;

import java.util.List;
import java.util.Map;

public enum LlmProviderPreset {
    DASHSCOPE("dashscope", "阿里云百炼", "https://dashscope.aliyuncs.com/compatible-mode",
        "qwen3.5-plus", List.of("qwen3.5-plus", "qwen-plus", "qwen-max")),
    DEEPSEEK("deepseek", "DeepSeek", "https://api.deepseek.com",
        "deepseek-chat", List.of("deepseek-chat", "deepseek-reasoner")),
    OPENAI("openai", "OpenAI", "https://api.openai.com",
        "gpt-4o-mini", List.of("gpt-4o-mini", "gpt-4.1-mini", "gpt-4.1"));

    private static final Map<String, LlmProviderPreset> BY_ID = java.util.Arrays.stream(values())
        .collect(java.util.stream.Collectors.toUnmodifiableMap(LlmProviderPreset::id, preset -> preset));

    private final String id;
    private final String displayName;
    private final String baseUrl;
    private final String defaultModel;
    private final List<String> suggestedModels;

    LlmProviderPreset(String id, String displayName, String baseUrl, String defaultModel, List<String> suggestedModels) {
        this.id = id;
        this.displayName = displayName;
        this.baseUrl = baseUrl;
        this.defaultModel = defaultModel;
        this.suggestedModels = suggestedModels;
    }

    public static LlmProviderPreset fromId(String id) {
        LlmProviderPreset preset = BY_ID.get(id);
        if (preset == null) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "不支持的模型服务类型");
        }
        return preset;
    }

    public static List<LlmProviderPreset> all() {
        return List.of(values());
    }

    public String id() { return id; }
    public String displayName() { return displayName; }
    public String baseUrl() { return baseUrl; }
    public String defaultModel() { return defaultModel; }
    public List<String> suggestedModels() { return suggestedModels; }
}
