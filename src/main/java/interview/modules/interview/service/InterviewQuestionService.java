package interview.modules.interview.service;

import interview.common.ai.StructuredOutputInvoker;
import interview.common.exception.BusinessException;
import interview.common.exception.ErrorCode;
import interview.common.security.CurrentUserProvider;
import interview.modules.llmprovider.service.UserLlmChatClientRegistry;
import interview.modules.interview.model.InterviewQuestionDTO;
import interview.modules.interview.skill.InterviewSkillService.CategoryDTO;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.prompt.PromptTemplate;
import org.springframework.ai.converter.BeanOutputConverter;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.Resource;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * 面试问题生成服务
 */
@Service
public class InterviewQuestionService {
    private static final Logger log = LoggerFactory.getLogger(InterviewQuestionService.class);

    private final UserLlmChatClientRegistry llmChatClientRegistry;
    private final CurrentUserProvider currentUserProvider;
    private final PromptTemplate skillSystemPromptTemplate;
    private final PromptTemplate skillUserPromptTemplate;
    private final PromptTemplate resumeSystemPromptTemplate;
    private final PromptTemplate resumeUserPromptTemplate;
    private final BeanOutputConverter<QuestionListDTO> outputConverter;
    private final StructuredOutputInvoker structuredOutputInvoker;
    private final int followUpCount;//可配置的追问数量

    // 问题类型权重分配（按优先级）
    private static final double PROJECT_RATIO = 0.20;      // 20% 项目经历
    private static final double MYSQL_RATIO = 0.20;        // 20% MySQL
    private static final double REDIS_RATIO = 0.20;        // 20% Redis
    private static final double JAVA_BASIC_RATIO = 0.10;   // 10% Java基础
    private static final double JAVA_COLLECTION_RATIO = 0.10; // 10% 集合
    private static final double JAVA_CONCURRENT_RATIO = 0.10; // 10% 并发
    private static final int MAX_FOLLOW_UP_COUNT = 2;
    //spring/springboot的出题量取决与剩余出题余额

    private record QuestionDistribution(
            int project, int mysql, int redis,
            int javaBasic, int javaCollection, int javaConcurrent, int spring
    ) {}

    /**
     * 计算各类型问题分布
     */
    private QuestionDistribution calculateDistribution(int total) {
        int project = Math.max(1, (int) Math.round(total * PROJECT_RATIO));
        int mysql = Math.max(1, (int) Math.round(total * MYSQL_RATIO));
        int redis = Math.max(1, (int) Math.round(total * REDIS_RATIO));
        int javaBasic = (int) Math.round(total * JAVA_BASIC_RATIO);
        int javaCollection = (int) Math.round(total * JAVA_COLLECTION_RATIO);
        int javaConcurrent = (int) Math.round(total * JAVA_CONCURRENT_RATIO);
        int spring = total - project - mysql - redis - javaBasic - javaCollection - javaConcurrent;

        // 确保至少有1个
        spring = Math.max(0, spring);

        return new QuestionDistribution(project, mysql, redis, javaBasic, javaCollection, javaConcurrent, spring);
    }



    // 中间DTO用于接收AI响应
    private record QuestionListDTO(
            List<QuestionDTO> questions
    ) {}

    private record QuestionDTO(
            String question,
            String type,
            String category,
            List<String> followUps
    ) {}

    public InterviewQuestionService(
            UserLlmChatClientRegistry llmChatClientRegistry,
            CurrentUserProvider currentUserProvider,
            StructuredOutputInvoker structuredOutputInvoker,
            @Value("classpath:prompts/interview-question-skill-system.st") Resource skillSystemPromptResource,
            @Value("classpath:prompts/interview-question-skill-user.st") Resource skillUserPromptResource,
            @Value("classpath:prompts/interview-question-resume-system.st") Resource resumeSystemPromptResource,
            @Value("classpath:prompts/interview-question-resume-user.st") Resource resumeUserPromptResource,
            @Value("${app.interview.follow-up-count:1}") int followUpCount) throws IOException {
        this.llmChatClientRegistry = llmChatClientRegistry;
        this.currentUserProvider = currentUserProvider;
        this.structuredOutputInvoker = structuredOutputInvoker;
        this.skillSystemPromptTemplate = new PromptTemplate(skillSystemPromptResource.getContentAsString(StandardCharsets.UTF_8));
        this.skillUserPromptTemplate = new PromptTemplate(skillUserPromptResource.getContentAsString(StandardCharsets.UTF_8));
        this.resumeSystemPromptTemplate = new PromptTemplate(resumeSystemPromptResource.getContentAsString(StandardCharsets.UTF_8));
        this.resumeUserPromptTemplate = new PromptTemplate(resumeUserPromptResource.getContentAsString(StandardCharsets.UTF_8));
        this.outputConverter = new BeanOutputConverter<>(QuestionListDTO.class);
        this.followUpCount = Math.max(0, Math.min(followUpCount, MAX_FOLLOW_UP_COUNT));
    }

    /**
     * 生成面试问题
     *
     * @param resumeText 简历文本
     * @param questionCount 问题数量
     * @param historicalQuestions 历史问题列表（可选）
     * @return 面试问题列表
     */
    public List<InterviewQuestionDTO> generateQuestions(
            String resumeText,
            int questionCount,
            List<String> historicalQuestions,
            String skillContext,
            List<CategoryDTO> categories,
            String difficulty
    ) {
        log.info("开始生成面试问题，简历长度: {}, 问题数量: {}, 历史问题数: {}",
                resumeText.length(), questionCount, historicalQuestions != null ? historicalQuestions.size() : 0);

        // 计算各类型问题数量
        QuestionDistribution distribution = calculateDistribution(questionCount);
        ChatClient chatClient = llmChatClientRegistry.getDefaultChatClient(currentUserProvider.getRequiredUserId());

        try {
            PromptTemplate selectedSystemTemplate = !categories.isEmpty()
                    ? skillSystemPromptTemplate
                    : resumeSystemPromptTemplate;
            PromptTemplate selectedUserTemplate = !categories.isEmpty()
                    ? skillUserPromptTemplate
                    : resumeUserPromptTemplate;

            // 加载系统提示词
            String systemPrompt = selectedSystemTemplate.render();

            // 加载用户提示词并填充变量
            Map<String, Object> variables = new HashMap<>();
            variables.put("questionCount", questionCount);
            variables.put("projectCount", distribution.project);
            variables.put("mysqlCount", distribution.mysql);
            variables.put("redisCount", distribution.redis);
            variables.put("javaBasicCount", distribution.javaBasic);
            variables.put("javaCollectionCount", distribution.javaCollection);
            variables.put("javaConcurrentCount", distribution.javaConcurrent);
            variables.put("springCount", distribution.spring);
            variables.put("followUpCount", followUpCount);
            variables.put("resumeText", resumeText);
            variables.put("skillContext", skillContext == null || skillContext.isBlank() ? "默认Java后端综合面试" : skillContext);
            variables.put("skillDistribution", buildSkillDistribution(questionCount, categories));
            variables.put("difficultyDescription", mapDifficultyDescription(difficulty));

            // 添加历史问题
            if (historicalQuestions != null && !historicalQuestions.isEmpty()) {
                String historicalText = String.join("\n", historicalQuestions);
                variables.put("historicalQuestions", historicalText);
            } else {
                variables.put("historicalQuestions", "暂无历史提问");
            }

            String userPrompt = selectedUserTemplate.render(variables);

            // 添加格式指令到系统提示词
            String systemPromptWithFormat = systemPrompt + "\n\n" + outputConverter.getFormat();

            // 调用AI
            QuestionListDTO dto;
            try {
                dto = structuredOutputInvoker.invoke(
                        chatClient,
                        systemPromptWithFormat,
                        userPrompt,
                        outputConverter,
                        ErrorCode.INTERVIEW_QUESTION_GENERATION_FAILED,
                        "面试问题生成失败：",
                        "结构化问题生成",
                        log
                );
                log.debug("AI响应解析成功: questions count={}", dto.questions().size());
            } catch (Exception e) {
                log.error("面试问题生成AI调用失败: {}", e.getMessage(), e);
                throw new BusinessException(ErrorCode.INTERVIEW_QUESTION_GENERATION_FAILED,
                        "面试问题生成失败：" + e.getMessage());
            }

            // 转换为业务对象
            List<InterviewQuestionDTO> questions = convertToQuestions(dto, questionCount);
            if (questions.size() != questionCount * (followUpCount + 1)) {
                return generateDefaultQuestions(questionCount, categories);
            }
            log.info("成功生成 {} 个面试问题", questions.size());

            return questions;

        } catch (Exception e) {
            log.error("生成面试问题失败: {}", e.getMessage(), e);
            // 返回默认问题集
            return generateDefaultQuestions(questionCount, categories);
        }
    }

    private String mapDifficultyDescription(String difficulty) {
        if (difficulty == null || difficulty.isBlank()) {
            return "中级（1-3年）：关注基础原理与工程实践";
        }
        return switch (difficulty.trim().toLowerCase()) {
            case "junior" -> "校招/初级（0-1年）：关注基础概念、常见场景与规范编码";
            case "senior" -> "高级（3年以上）：关注架构设计、性能优化与复杂故障排查";
            default -> "中级（1-3年）：关注基础原理与工程实践";
        };
    }

    private String buildSkillDistribution(int count, List<CategoryDTO> categories) {
        if (categories.isEmpty()) {
            return "";
        }
        List<CategoryDTO> ordered = new ArrayList<>(categories);
        ordered.sort(java.util.Comparator.comparing(category -> !"CORE".equals(category.priority())));
        int[] quantities = new int[ordered.size()];
        int assigned = 0;
        for (int round = 0; assigned < count; round++) {
            for (int index = 0; index < ordered.size() && assigned < count; index++) {
                int weight = "CORE".equals(ordered.get(index).priority()) ? 2 : 1;
                if (round % 2 < weight) {
                    quantities[index]++;
                    assigned++;
                }
            }
        }
        List<String> rows = new ArrayList<>();
        for (int index = 0; index < ordered.size(); index++) {
            CategoryDTO category = ordered.get(index);
            if (quantities[index] > 0) {
                rows.add("- " + category.label() + " (" + category.key() + "): " + quantities[index] + " 题");
            }
        }
        return String.join("\n", rows);
    }

    /**
     * 转换DTO为业务对象
     */
    private List<InterviewQuestionDTO> convertToQuestions(QuestionListDTO dto, int questionCount) {
        List<InterviewQuestionDTO> questions = new ArrayList<>();
        int index = 0;

        if (dto == null || dto.questions() == null) {
            return questions;
        }

        int mainCount = 0;
        for (QuestionDTO q : dto.questions()) {
            if (q == null || q.question() == null || q.question().isBlank()) {
                continue;
            }
            InterviewQuestionDTO.QuestionType type = parseQuestionType(q.type());
            String category = q.category() == null || q.category().isBlank() ? "综合能力" : q.category();
            int mainQuestionIndex = index;
            questions.add(InterviewQuestionDTO.create(index++, q.question(), type, category, false, null));

            List<String> followUps = sanitizeFollowUps(q.followUps());
            for (int i = 0; i < followUpCount; i++) {
                questions.add(InterviewQuestionDTO.create(
                        index++,
                        i < followUps.size() ? followUps.get(i) : buildDefaultFollowUp(q.question(), i + 1),
                        type,
                        buildFollowUpCategory(category, i + 1),
                        true,
                        mainQuestionIndex
                ));
            }
            if (++mainCount == questionCount) {
                break;
            }
        }

        return questions;
    }

    private InterviewQuestionDTO.QuestionType parseQuestionType(String typeStr) {
        try {
            return typeStr == null ? InterviewQuestionDTO.QuestionType.GENERAL
                : InterviewQuestionDTO.QuestionType.valueOf(typeStr.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            return InterviewQuestionDTO.QuestionType.GENERAL;
        }
    }

    /**
     * 生成默认问题（备用）
     */
    private List<InterviewQuestionDTO> generateDefaultQuestions(int count, List<CategoryDTO> categories) {
        List<InterviewQuestionDTO> questions = new ArrayList<>();

        String[][] defaultQuestions = {
                {"请介绍一下你在简历中提到的最重要的项目，你在其中承担了什么角色？", "PROJECT", "项目经历"},
                {"MySQL的索引有哪些类型？B+树索引的原理是什么？", "MYSQL", "MySQL"},
                {"Redis支持哪些数据结构？各自的使用场景是什么？", "REDIS", "Redis"},
                {"Java中HashMap的底层实现原理是什么？JDK8做了哪些优化？", "JAVA_COLLECTION", "Java集合"},
                {"synchronized和ReentrantLock有什么区别？", "JAVA_CONCURRENT", "Java并发"},
                {"Spring的IoC和AOP原理是什么？", "SPRING", "Spring"},
                {"MySQL事务的ACID特性是什么？隔离级别有哪些？", "MYSQL", "MySQL"},
                {"Redis的持久化机制有哪些？RDB和AOF的区别？", "REDIS", "Redis"},
                {"Java的垃圾回收机制是怎样的？常见的GC算法有哪些？", "JAVA_BASIC", "Java基础"},
                {"线程池的核心参数有哪些？如何合理配置？", "JAVA_CONCURRENT", "Java并发"},
        };

        String[] prompts = {
            "请结合一个实际项目说明你如何运用%s，并说明当时解决的问题。",
            "请说明%s中你常用的方案，以及你选择它的条件和限制。",
            "请描述如何测试和验证%s相关功能，哪些边界场景需要覆盖？",
            "请举例说明%s相关的故障应如何定位，并给出验证修复效果的方法。",
            "请比较%s场景下的两种常见方案，并解释它们各自的取舍。",
            "请说明在需求变化时，你会如何调整%s的实现，并控制迁移风险。",
            "请结合一次团队协作说明你如何评审和维护%s相关的实现。"
        };
        List<CategoryDTO> fallbackCategories = categories.isEmpty()
            ? List.of(new CategoryDTO("PROJECT", "项目经验", "CORE", null, false),
                new CategoryDTO("JAVA_BASIC", "Java基础", "NORMAL", null, false),
                new CategoryDTO("SPRING", "Spring体系", "NORMAL", null, false))
            : categories;
        int index = 0;
        for (int i = 0; i < count; i++) {
            String mainQuestion;
            InterviewQuestionDTO.QuestionType type;
            String category;
            if (categories.isEmpty() && i < defaultQuestions.length) {
                mainQuestion = defaultQuestions[i][0];
                type = parseQuestionType(defaultQuestions[i][1]);
                category = defaultQuestions[i][2];
            } else {
                CategoryDTO fallback = fallbackCategories.get(i % fallbackCategories.size());
                category = fallback.label();
                type = parseQuestionType(fallback.key());
                mainQuestion = prompts[i / fallbackCategories.size() % prompts.length].formatted(category);
            }
            questions.add(InterviewQuestionDTO.create(
                    index++,
                    mainQuestion,
                    type,
                    category,
                    false,
                    null
            ));

            int mainQuestionIndex = index - 1;
            for (int j = 0; j < followUpCount; j++) {
                questions.add(InterviewQuestionDTO.create(
                        index++,
                        buildDefaultFollowUp(mainQuestion, j + 1),
                        type,
                        buildFollowUpCategory(category, j + 1),
                        true,
                        mainQuestionIndex
                ));
            }
        }

        return questions;
    }



    private List<String> sanitizeFollowUps(List<String> followUps) {
        if (followUpCount == 0 || followUps == null || followUps.isEmpty()) {
            return List.of();
        }
        return followUps.stream()
                .filter(item -> item != null && !item.isBlank())
                .map(String::trim)
                .limit(followUpCount)
                .collect(Collectors.toList());
    }

    private String buildFollowUpCategory(String category, int order) {
        String baseCategory = (category == null || category.isBlank()) ? "追问" : category;
        return baseCategory + "（追问" + order + "）";
    }

    //确保至少有一个追问的问题
    private String buildDefaultFollowUp(String mainQuestion, int order) {
        if (order == 1) {
            return "基于“" + mainQuestion + "”，请结合你亲自做过的一个真实场景展开说明。";
        }
        return "基于“" + mainQuestion + "”，如果线上出现异常，你会如何定位并给出修复方案？";
    }

}
