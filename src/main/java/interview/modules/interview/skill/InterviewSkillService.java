package interview.modules.interview.skill;

import interview.common.ai.StructuredOutputInvoker;
import interview.common.exception.BusinessException;
import interview.common.exception.ErrorCode;
import interview.common.security.CurrentUserProvider;
import interview.modules.llmprovider.service.UserLlmChatClientRegistry;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.prompt.PromptTemplate;
import org.springframework.ai.converter.BeanOutputConverter;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.beans.factory.config.YamlMapFactoryBean;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.stereotype.Service;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;
import tools.jackson.databind.ObjectMapper;

@Service
public class InterviewSkillService {

    public static final String CUSTOM_SKILL_ID = "custom";
    private static final int MIN_JD_LENGTH = 50;
    private static final Pattern NON_WORD = Pattern.compile("[^A-Z0-9]+");
    private static final String SHARED_PREFIX = "shared/";
    private static final String SHARED_PATH = "classpath:skills/shared/*.md";
    private static final String PRESET_META_PATH = "classpath:skills/presets/*/skill.meta.yml";

    private final UserLlmChatClientRegistry llmChatClientRegistry;
    private final CurrentUserProvider currentUserProvider;
    private final StructuredOutputInvoker structuredOutputInvoker;
    private final PromptTemplate jdParsePromptTemplate;
    private final BeanOutputConverter<CategoryListDTO> outputConverter;
    private final Map<String, SkillDTO> presetSkills;
    private final Map<String, String> sharedReferences;
    private final String referenceFileList;

    public InterviewSkillService(
            UserLlmChatClientRegistry llmChatClientRegistry,
            StructuredOutputInvoker structuredOutputInvoker,
            CurrentUserProvider currentUserProvider,
            ObjectMapper objectMapper,
            @Value("classpath:prompts/jd-parse-system.st") Resource jdParsePrompt
    ) throws IOException {
        this.llmChatClientRegistry = llmChatClientRegistry;
        this.structuredOutputInvoker = structuredOutputInvoker;
        this.currentUserProvider = currentUserProvider;
        this.jdParsePromptTemplate = new PromptTemplate(jdParsePrompt.getContentAsString(StandardCharsets.UTF_8));
        this.outputConverter = new BeanOutputConverter<>(CategoryListDTO.class);
        this.presetSkills = loadPresetSkills(objectMapper);
        this.sharedReferences = readSharedReferences();
        this.referenceFileList = buildReferenceFileList();
    }

    public List<SkillDTO> getAllSkills() {
        return new ArrayList<>(presetSkills.values());
    }

    public SkillDTO getSkill(String id) {
        SkillDTO skill = presetSkills.get(id);
        if (skill == null) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "未找到面试方向: " + id);
        }
        return skill;
    }

    public List<CategoryDTO> parseJd(String jdText) {
        if (jdText == null || jdText.trim().length() < MIN_JD_LENGTH) {
            throw new BusinessException(
                    ErrorCode.BAD_REQUEST,
                    "JD 内容太少（至少 " + MIN_JD_LENGTH + " 字），请补充后重试"
            );
        }

        String systemPrompt = jdParsePromptTemplate.render(Map.of(
                "referenceFileList", referenceFileList
        )) + "\n\n" + outputConverter.getFormat();
        String userPrompt = "职位描述：\n" + jdText;
        ChatClient chatClient = llmChatClientRegistry.getDefaultChatClient(currentUserProvider.getRequiredUserId());

        try {
            CategoryListDTO dto = structuredOutputInvoker.invoke(
                    chatClient,
                    systemPrompt,
                    userPrompt,
                    outputConverter,
                    ErrorCode.AI_SERVICE_ERROR,
                    "JD 解析失败：",
                    "JD 解析",
                    org.slf4j.LoggerFactory.getLogger(InterviewSkillService.class)
            );
            List<CategoryDTO> categories = normalizeCategories(dto != null ? dto.categories() : List.of());
            if (!categories.isEmpty()) {
                return categories;
            }
        } catch (Exception ignore) {
            // 降级走关键词解析，避免前端流程中断
        }

        return keywordFallback(jdText);
    }

    private List<CategoryDTO> normalizeCategories(List<CategoryDTO> source) {
        if (source == null || source.isEmpty()) {
            return List.of();
        }
        LinkedHashMap<String, CategoryDTO> dedup = new LinkedHashMap<>();
        for (CategoryDTO c : source) {
            if (c == null) {
                continue;
            }
            String key = normalizeKey(c.key(), c.label());
            if (key.isBlank()) {
                continue;
            }
            String label = (c.label() == null || c.label().isBlank()) ? key : c.label().trim();
            String priority = normalizePriority(c.priority());
            String ref = findReference(key, c.ref());
            dedup.putIfAbsent(key, new CategoryDTO(key, label, priority, ref, ref != null));
            if (dedup.size() >= 7) {
                break;
            }
        }
        if (dedup.size() < 3) {
            return List.of();
        }
        return new ArrayList<>(dedup.values());
    }

    private List<CategoryDTO> keywordFallback(String jdText) {
        String text = jdText.toLowerCase(Locale.ROOT);
        List<CategoryDTO> categories = new ArrayList<>();
        categories.add(new CategoryDTO("PROJECT", "项目经验", "CORE", "distributed.md", true));
        if (text.contains("java") || text.contains("spring")) {
            categories.add(new CategoryDTO("JAVA_BACKEND", "Java后端", "CORE", "java.md", true));
            categories.add(new CategoryDTO("SPRING", "Spring体系", "NORMAL", "spring.md", true));
        }
        if (text.contains("mysql") || text.contains("sql")) {
            categories.add(new CategoryDTO("MYSQL", "MySQL", "NORMAL", "mysql.md", true));
        }
        if (text.contains("redis") || text.contains("缓存")) {
            categories.add(new CategoryDTO("REDIS", "Redis", "NORMAL", "redis.md", true));
        }
        if (text.contains("react") || text.contains("vue") || text.contains("前端")) {
            categories.add(new CategoryDTO("FRONTEND", "前端工程", "NORMAL", "react-vue.md", true));
        }
        if (categories.size() < 3) {
            categories.add(new CategoryDTO("SYSTEM_DESIGN", "系统设计", "NORMAL", "system-design-scenarios.md", true));
        }
        if (categories.size() < 3) {
            categories.add(new CategoryDTO("NETWORK", "网络与操作系统", "NORMAL", "network-os.md", true));
        }
        return categories;
    }

    public String findReference(String categoryKey, String proposedRef) {
        String normalizedKey = normalizeKey(categoryKey, null);
        for (SkillDTO skill : presetSkills.values()) {
            for (CategoryDTO category : skill.categories()) {
                if (normalizedKey.equals(category.key()) && category.ref() != null
                        && sharedReferences.containsKey(category.ref())) {
                    return category.ref();
                }
            }
        }
        String ref = normalizeRef(proposedRef);
        return sharedReferences.containsKey(ref) ? ref : null;
    }

    public String referenceContent(String ref) {
        return sharedReferences.getOrDefault(ref, "");
    }

    private String normalizePriority(String priority) {
        if (priority == null) {
            return "NORMAL";
        }
        String p = priority.trim().toUpperCase(Locale.ROOT);
        return "CORE".equals(p) ? "CORE" : "NORMAL";
    }

    private String normalizeKey(String key, String label) {
        String raw = (key != null && !key.isBlank()) ? key : (label == null ? "" : label);
        String upper = raw.trim().toUpperCase(Locale.ROOT);
        upper = NON_WORD.matcher(upper).replaceAll("_");
        upper = upper.replaceAll("_{2,}", "_").replaceAll("^_|_$", "");
        return upper;
    }

    private Map<String, SkillDTO> loadPresetSkills(ObjectMapper objectMapper) {
        LinkedHashMap<String, SkillDTO> map = new LinkedHashMap<>();
        PathMatchingResourcePatternResolver resolver = new PathMatchingResourcePatternResolver();
        try {
            Resource[] metas = resolver.getResources(PRESET_META_PATH);
            for (Resource meta : metas) {
                YamlMapFactoryBean yaml = new YamlMapFactoryBean();
                yaml.setResources(meta);
                PresetMeta presetMeta = objectMapper.convertValue(yaml.getObject(), PresetMeta.class);
                if (presetMeta == null || presetMeta.id() == null || presetMeta.id().isBlank()) {
                    continue;
                }
                String description = readSkillDescription(presetMeta.id());
                List<CategoryDTO> categories = buildCategoriesFromMeta(presetMeta);
                map.put(presetMeta.id(), new SkillDTO(
                        presetMeta.id(),
                        presetMeta.name() == null || presetMeta.name().isBlank() ? presetMeta.id() : presetMeta.name(),
                        description,
                        categories,
                        true,
                        null
                ));
            }
        } catch (IOException e) {
            // ignore and fallback
        }
        if (!map.isEmpty()) {
            return map;
        }
        return buildFallbackPresetSkills();
    }

    private Map<String, SkillDTO> buildFallbackPresetSkills() {
        LinkedHashMap<String, SkillDTO> map = new LinkedHashMap<>();
        map.put("java-backend", new SkillDTO("java-backend", "Java 后端", "面向 Java 后端岗位的综合面试方向",
                List.of(
                        new CategoryDTO("JAVA_BASIC", "Java基础", "CORE", "java.md", true),
                        new CategoryDTO("SPRING", "Spring体系", "CORE", "spring.md", true),
                        new CategoryDTO("MYSQL", "MySQL", "NORMAL", "mysql.md", true),
                        new CategoryDTO("REDIS", "Redis", "NORMAL", "redis.md", true),
                        new CategoryDTO("SYSTEM_DESIGN", "系统设计", "NORMAL", "system-design-scenarios.md", true)
                ), true, null));
        map.put("frontend", new SkillDTO("frontend", "前端工程", "面向前端工程岗位的综合面试方向",
                List.of(
                        new CategoryDTO("JAVASCRIPT", "JavaScript/TypeScript", "CORE", "javascript.md", true),
                        new CategoryDTO("REACT_VUE", "React/Vue", "CORE", "react-vue.md", true),
                        new CategoryDTO("BROWSER", "浏览器原理", "NORMAL", "browser.md", true),
                        new CategoryDTO("NETWORK", "网络基础", "NORMAL", "network-os.md", true),
                        new CategoryDTO("SYSTEM_DESIGN", "系统设计", "NORMAL", "system-design-scenarios.md", true)
                ), true, null));
        map.put("python-backend", new SkillDTO("python-backend", "Python 后端", "面向 Python 后端岗位的综合面试方向",
                List.of(
                        new CategoryDTO("PYTHON_BASIC", "Python基础", "CORE", "python-basic.md", true),
                        new CategoryDTO("DJANGO_FLASK", "Django/Flask", "CORE", "django-flask.md", true),
                        new CategoryDTO("DATABASE", "数据库", "NORMAL", "database.md", true),
                        new CategoryDTO("REDIS", "Redis", "NORMAL", "redis.md", true),
                        new CategoryDTO("DISTRIBUTED", "分布式", "NORMAL", "distributed.md", true)
                ), true, null));
        return map;
    }

    private String buildReferenceFileList() {
        StringBuilder table = new StringBuilder("| 文件名 | 范围 | 覆盖内容 |\n|--------|------|----------|\n");
        sharedReferences.forEach((name, content) -> {
            String title = content.lines().findFirst().orElse(name).replaceFirst("^#+\\s*", "");
            table.append("| ").append(name).append(" | shared | ").append(title).append(" |\n");
        });
        return table.toString();
    }

    private Map<String, String> readSharedReferences() {
        Map<String, String> references = new java.util.TreeMap<>();
        PathMatchingResourcePatternResolver resolver = new PathMatchingResourcePatternResolver();
        try {
            for (Resource file : resolver.getResources(SHARED_PATH)) {
                if (file.getFilename() != null) {
                    references.put(file.getFilename(), file.getContentAsString(StandardCharsets.UTF_8).strip());
                }
            }
        } catch (IOException e) {
            org.slf4j.LoggerFactory.getLogger(InterviewSkillService.class).warn("加载面试参考资料失败", e);
        }
        return references;
    }

    private String readSkillDescription(String skillId) {
        String path = "classpath:skills/presets/" + skillId + "/SKILL.md";
        Resource resource = new PathMatchingResourcePatternResolver().getResource(path);
        try (BufferedReader br = new BufferedReader(new InputStreamReader(resource.getInputStream(), StandardCharsets.UTF_8))) {
            String line;
            while ((line = br.readLine()) != null) {
                String trimmed = line.trim();
                if (trimmed.isBlank() || trimmed.startsWith("#")) {
                    continue;
                }
                return trimmed;
            }
        } catch (IOException ignored) {
        }
        return "面向 " + skillId + " 岗位的综合面试方向";
    }

    private List<CategoryDTO> buildCategoriesFromRefs(List<String> refs) {
        if (refs == null || refs.isEmpty()) {
            return List.of(new CategoryDTO("PROJECT", "项目经验", "CORE", "distributed.md", true));
        }
        List<CategoryDTO> categories = new ArrayList<>();
        for (int i = 0; i < refs.size(); i++) {
            String raw = refs.get(i);
            if (raw == null || raw.isBlank()) {
                continue;
            }
            String file = normalizeRef(raw);
            String base = file.endsWith(".md") ? file.substring(0, file.length() - 3) : file;
            String key = normalizeKey(base, base);
            String label = humanizeLabel(base);
            categories.add(new CategoryDTO(key, label, i < 2 ? "CORE" : "NORMAL", file, true));
        }
        if (categories.isEmpty()) {
            categories.add(new CategoryDTO("PROJECT", "项目经验", "CORE", "distributed.md", true));
        }
        return categories;
    }

    private List<CategoryDTO> buildCategoriesFromMeta(PresetMeta presetMeta) {
        if (presetMeta.categories() != null && !presetMeta.categories().isEmpty()) {
            List<CategoryDTO> normalized = new ArrayList<>();
            for (CategoryDTO item : presetMeta.categories()) {
                if (item == null) {
                    continue;
                }
                String key = normalizeKey(item.key(), item.label());
                if (key.isBlank()) {
                    continue;
                }
                String label = (item.label() == null || item.label().isBlank()) ? key : item.label().trim();
                String priority = normalizePriority(item.priority());
                String ref = item.ref() == null || item.ref().isBlank() ? null : normalizeRef(item.ref());
                Boolean shared = item.shared() == null ? Boolean.TRUE : item.shared();
                normalized.add(new CategoryDTO(key, label, priority, ref, shared));
            }
            if (!normalized.isEmpty()) {
                return normalized;
            }
        }
        return buildCategoriesFromRefs(presetMeta.refs());
    }

    private String humanizeLabel(String slug) {
        Map<String, String> known = new HashMap<>();
        known.put("java", "Java基础");
        known.put("spring", "Spring体系");
        known.put("mysql", "MySQL");
        known.put("redis", "Redis");
        known.put("javascript", "JavaScript");
        known.put("react-vue", "React/Vue");
        known.put("browser", "浏览器原理");
        known.put("network-os", "网络与操作系统");
        known.put("python-basic", "Python基础");
        known.put("django-flask", "Django/Flask");
        known.put("database", "数据库");
        known.put("distributed", "分布式");
        known.put("system-design-scenarios", "系统设计");
        if (known.containsKey(slug)) {
            return known.get(slug);
        }
        return slug.replace("-", " ");
    }

    private String normalizeRef(String rawRef) {
        if (rawRef == null || rawRef.isBlank()) {
            return rawRef;
        }
        String ref = rawRef.trim();
        return ref.startsWith(SHARED_PREFIX) ? ref.substring(SHARED_PREFIX.length()) : ref;
    }

    private record PresetMeta(String id, String name, List<String> refs, List<CategoryDTO> categories) {
    }

    private record CategoryListDTO(List<CategoryDTO> categories) {
    }

    public record SkillDTO(
            String id,
            String name,
            String description,
            List<CategoryDTO> categories,
            boolean isPreset,
            String sourceJd
    ) {
    }

    public record CategoryDTO(
            String key,
            String label,
            String priority,
            String ref,
            Boolean shared
    ) {
    }
}

