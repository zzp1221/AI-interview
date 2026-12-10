package interview.modules.knowledgebase.service;

import interview.common.config.KnowledgeBaseQueryProperties;
import interview.common.exception.BusinessException;
import interview.common.exception.ErrorCode;
import interview.modules.knowledgebase.model.QueryRequest;
import interview.modules.knowledgebase.model.QueryResponse;
import interview.modules.llmprovider.service.UserLlmChatClientRegistry;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.prompt.PromptTemplate;
import org.springframework.ai.document.Document;
import org.springframework.core.io.ResourceLoader;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 知识库查询服务
 * 基于向量搜索的RAG问答
 */
@Slf4j
@Service
public class KnowledgeBaseQueryService {
    private static final String NO_RESULT_RESPONSE = "抱歉，在选定的知识库中未检索到相关信息。请换一个更具体的关键词或补充上下文后再试。";
    private static final String NO_RESULT_MARKER = "KNOWLEDGE_BASE_NO_RESULT";
    private static final String QUERY_ERROR_RESPONSE = "知识库查询失败，AI 服务暂时不可用，请稍后重试。";
    private static final Pattern SHORT_TOKEN_PATTERN = Pattern.compile("^[\\p{L}\\p{N}_-]+$");
    private static final Comparator<Document> BY_SCORE = Comparator.comparing(
            Document::getScore, Comparator.nullsLast(Comparator.reverseOrder()));
    private static final int STREAM_PROBE_CHARS = 120;

    private final UserLlmChatClientRegistry chatClientRegistry;
    private final KnowledgeBaseVectorService vectorService;
    private final KnowledgeBaseListService listService;
    private final KnowledgeBaseCountService countService;
    private final PromptTemplate systemPromptTemplate;
    private final PromptTemplate userPromptTemplate;
    private final PromptTemplate rewritePromptTemplate;
    private final boolean rewriteEnabled;
    private final boolean mergeOriginalQuery;
    private final int shortQueryLength;
    private final int topkShort;
    private final int topkMedium;
    private final int topkLong;
    private final double minScoreShort;
    private final double minScoreDefault;

    public KnowledgeBaseQueryService(
            UserLlmChatClientRegistry chatClientRegistry,
            KnowledgeBaseVectorService vectorService,
            KnowledgeBaseListService listService,
            KnowledgeBaseCountService countService,
            KnowledgeBaseQueryProperties queryProperties,
            ResourceLoader resourceLoader) throws IOException {
        this.chatClientRegistry = chatClientRegistry;
        this.vectorService = vectorService;
        this.listService = listService;
        this.countService = countService;
        this.systemPromptTemplate = new PromptTemplate(
                resourceLoader.getResource(queryProperties.getPrompt().getSystem())
                        .getContentAsString(StandardCharsets.UTF_8)
        );
        this.userPromptTemplate = new PromptTemplate(
                resourceLoader.getResource(queryProperties.getPrompt().getUser())
                        .getContentAsString(StandardCharsets.UTF_8)
        );
        this.rewritePromptTemplate = new PromptTemplate(
                resourceLoader.getResource(queryProperties.getPrompt().getRewrite())
                        .getContentAsString(StandardCharsets.UTF_8)
        );
        this.rewriteEnabled = queryProperties.getRewrite().isEnabled();
        this.mergeOriginalQuery = queryProperties.getSearch().isMergeOriginalQuery();
        this.shortQueryLength = queryProperties.getSearch().getShortQueryLength();
        this.topkShort = queryProperties.getSearch().getTopkShort();
        this.topkMedium = queryProperties.getSearch().getTopkMedium();
        this.topkLong = queryProperties.getSearch().getTopkLong();
        this.minScoreShort = queryProperties.getSearch().getMinScoreShort();
        this.minScoreDefault = queryProperties.getSearch().getMinScoreDefault();
    }

    /**
     * 基于单个知识库回答用户问题
     *
     * @param knowledgeBaseId 知识库ID
     * @param question 用户问题
     * @return AI回答
     */
    public String answerQuestion(Long knowledgeBaseId, String question) {
        throw new BusinessException(ErrorCode.UNAUTHORIZED, "缺少用户上下文");
    }

    public String answerQuestion(Long userId, Long knowledgeBaseId, String question) {
        return answerQuestion(userId, List.of(knowledgeBaseId), question);
    }

    /**
     * 基于多个知识库回答用户问题（RAG）
     *
     * @param knowledgeBaseIds 知识库ID列表
     * @param question 用户问题
     * @return AI回答
     */
    public String answerQuestion(List<Long> knowledgeBaseIds, String question) {
        throw new BusinessException(ErrorCode.UNAUTHORIZED, "缺少用户上下文");
    }

    public String answerQuestion(Long userId, List<Long> knowledgeBaseIds, String question) {
        log.info("收到知识库提问: kbIds={}, questionLength={}", knowledgeBaseIds, normalizeQuestion(question).length());
        if (knowledgeBaseIds == null || knowledgeBaseIds.isEmpty() || normalizeQuestion(question).isBlank()) {
            return NO_RESULT_RESPONSE;
        }

        // 1. 验证知识库是否存在并更新问题计数（合并数据库操作）
        countService.updateQuestionCounts(knowledgeBaseIds, userId);

        // 2. Query rewrite + 动态参数检索（RAG）
        QueryContext queryContext = buildQueryContext(question, "", userId);
        List<Document> relevantDocs = retrieveRelevantDocs(queryContext, knowledgeBaseIds);

        if (relevantDocs.isEmpty()) {
            return NO_RESULT_RESPONSE;
        }

        String systemPrompt = buildSystemPrompt();
        String userPrompt = buildUserPrompt(RagSources.context(relevantDocs), queryContext.originalQuestion(), "");

        try {
            // 5. 调用AI生成回答
            ChatClient chatClient = chatClientRegistry.getDefaultChatClient(userId);
            String answer = chatClient.prompt()
                    .system(systemPrompt)
                    .user(userPrompt)
                    .call()
                    .content();
            answer = normalizeAnswer(answer);

            log.info("知识库问答完成: kbIds={}", knowledgeBaseIds);
            return NO_RESULT_RESPONSE.equals(answer) ? answer : answer + RagSources.footer(relevantDocs);

        } catch (Exception e) {
            log.error("知识库问答失败: kbIds={}, errorType={}", knowledgeBaseIds, e.getClass().getSimpleName());
            throw new BusinessException(ErrorCode.KNOWLEDGE_BASE_QUERY_FAILED, "知识库查询失败，请稍后重试");
        }
    }

    /**
     * 构建系统提示词
     */
    private String buildSystemPrompt() {
        return systemPromptTemplate.render();
    }

    /**
     * 构建用户提示词
     */
    private String buildUserPrompt(String context, String question, String history) {
        Map<String, Object> variables = new HashMap<>();
        variables.put("context", context);
        variables.put("question", question);
        variables.put("history", history == null ? "" : history);
        return userPromptTemplate.render(variables);
    }

    /**
     * 查询知识库并返回完整响应
     */
    public QueryResponse queryKnowledgeBase(QueryRequest request) {
        throw new BusinessException(ErrorCode.UNAUTHORIZED, "缺少用户上下文");
    }

    public QueryResponse queryKnowledgeBase(Long userId, QueryRequest request) {
        String answer = answerQuestion(userId, request.knowledgeBaseIds(), request.question());

        // 获取知识库名称（多个知识库用逗号分隔）
        List<String> kbNames = listService.getKnowledgeBaseNames(userId, request.knowledgeBaseIds());
        String kbNamesStr = String.join("、", kbNames);

        // 使用第一个知识库ID作为主要标识（兼容前端）
        Long primaryKbId = request.knowledgeBaseIds().getFirst();

        return new QueryResponse(answer, primaryKbId, kbNamesStr);
    }

    /**
     * 流式查询知识库（SSE）
     *
     * @param knowledgeBaseIds 知识库ID列表
     * @param question 用户问题
     * @return 流式响应
     */
    public Flux<String> answerQuestionStream(List<Long> knowledgeBaseIds, String question) {
        return Flux.error(new BusinessException(ErrorCode.UNAUTHORIZED, "缺少用户上下文"));
    }

    public Flux<String> answerQuestionStream(Long userId, List<Long> knowledgeBaseIds, String question) {
        return answerQuestionStream(userId, knowledgeBaseIds, question, "");
    }

    public Flux<String> answerQuestionStream(Long userId, List<Long> knowledgeBaseIds, String question, String history) {
        log.info("收到知识库流式提问: kbIds={}, questionLength={}", knowledgeBaseIds, normalizeQuestion(question).length());
        if (knowledgeBaseIds == null || knowledgeBaseIds.isEmpty() || normalizeQuestion(question).isBlank()) {
            return Flux.just(NO_RESULT_RESPONSE);
        }

        try {
            // 1. 验证知识库是否存在并更新问题计数
            countService.updateQuestionCounts(knowledgeBaseIds, userId);

            // 2. Query rewrite + 动态参数检索
            QueryContext queryContext = buildQueryContext(question, history, userId);
            List<Document> relevantDocs = retrieveRelevantDocs(queryContext, knowledgeBaseIds);

            if (relevantDocs.isEmpty()) {
                return Flux.just(NO_RESULT_RESPONSE);
            }

            String systemPrompt = buildSystemPrompt();
            String userPrompt = buildUserPrompt(
                    RagSources.context(relevantDocs), queryContext.originalQuestion(), history);

            // 5. 流式调用 + 探测窗口归一化：既保留流式速度，又避免无信息长文
            ChatClient chatClient = chatClientRegistry.getDefaultChatClient(userId);
            Flux<String> responseFlux = chatClient.prompt()
                    .system(systemPrompt)
                    .user(userPrompt)
                    .stream()
                    .content();

            log.info("开始流式输出知识库回答(探测窗口): kbIds={}", knowledgeBaseIds);
            return normalizeStreamOutput(responseFlux, RagSources.footer(relevantDocs))
                    .doOnComplete(() -> log.info("流式输出完成: kbIds={}", knowledgeBaseIds))
                    .onErrorMap(e -> {
                        log.error("流式输出失败: kbIds={}, errorType={}", knowledgeBaseIds, e.getClass().getSimpleName());
                        return new BusinessException(ErrorCode.KNOWLEDGE_BASE_QUERY_FAILED, QUERY_ERROR_RESPONSE);
                    });

        } catch (BusinessException e) {
            return Flux.error(e);
        } catch (Exception e) {
            log.error("知识库流式问答失败: kbIds={}, errorType={}", knowledgeBaseIds, e.getClass().getSimpleName());
            return Flux.error(new BusinessException(ErrorCode.KNOWLEDGE_BASE_QUERY_FAILED, QUERY_ERROR_RESPONSE));
        }
    }

    private QueryContext buildQueryContext(String originalQuestion, String history, Long userId) {
        String normalizedQuestion = normalizeQuestion(originalQuestion);
        String rewrittenQuestion = rewriteQuestion(normalizedQuestion, history, userId);

        Set<String> candidates = new LinkedHashSet<>();
        candidates.add(rewrittenQuestion);
        candidates.add(normalizedQuestion);

        SearchParams searchParams = resolveSearchParams(normalizedQuestion);
        return new QueryContext(normalizedQuestion, List.copyOf(candidates), searchParams);
    }

    private String normalizeQuestion(String question) {
        return question == null ? "" : question.trim();
    }

    private List<Document> retrieveRelevantDocs(QueryContext queryContext, List<Long> knowledgeBaseIds) {
        Map<String, Document> merged = new LinkedHashMap<>();
        SearchParams params = queryContext.searchParams();
        for (String candidateQuery : queryContext.candidateQueries()) {
            List<Document> docs = vectorService.similaritySearch(
                    candidateQuery, knowledgeBaseIds, params.topK(), params.minScore());
            log.info("知识库检索完成: queryLength={}, hits={}", candidateQuery.length(), docs.size());
            if (!hasEffectiveHit(candidateQuery, docs)) {
                continue;
            }
            if (!mergeOriginalQuery) {
                return docs;
            }
            for (Document doc : docs) {
                merged.merge(doc.getId(), doc, (first, second) -> BY_SCORE.compare(first, second) <= 0 ? first : second);
            }
        }
        return merged.values().stream().sorted(BY_SCORE).limit(params.topK()).toList();
    }

    private SearchParams resolveSearchParams(String question) {
        int compactLength = question.replaceAll("\\s+", "").length();
        if (compactLength <= shortQueryLength) {
            return new SearchParams(topkShort, minScoreShort);
        }
        if (compactLength <= 12) {
            return new SearchParams(topkMedium, minScoreDefault);
        }
        return new SearchParams(topkLong, minScoreDefault);
    }

    private String rewriteQuestion(String question, String history, Long userId) {
        if (!rewriteEnabled || question.isBlank()) {
            return question;
        }
        try {
            Map<String, Object> variables = Map.of("question", question, "history", history);
            String rewritePrompt = rewritePromptTemplate.render(variables);
            ChatClient chatClient = chatClientRegistry.getDefaultChatClient(userId);
            String rewritten = chatClient.prompt()
                    .user(rewritePrompt)
                    .call()
                    .content();
            if (rewritten == null || rewritten.isBlank() || rewritten.length() > 500 || rewritten.strip().lines().count() > 1) {
                return question;
            }
            String normalized = rewritten.trim();
            log.info("Query rewrite 完成: questionLength={}, changed={}", question.length(), !question.equals(normalized));
            return normalized;
        } catch (Exception e) {
            log.warn("Query rewrite 失败，使用原问题继续检索: {}", e.getClass().getSimpleName());
            return question;
        }
    }

    /**
     * 检索命中不等于可回答。
     * 对短 token 场景增加一次命中确认，避免把弱相关片段交给模型后生成大段“信息不足说明”。
     */
    private boolean hasEffectiveHit(String question, List<Document> docs) {
        if (docs == null || docs.isEmpty()) {
            return false;
        }

        String normalized = normalizeQuestion(question);
        if (!isShortTokenQuery(normalized)) {
            return true;
        }

        String loweredToken = normalized.toLowerCase(Locale.ROOT);
        for (Document doc : docs) {
            String text = doc.getText();
            if (text != null && text.toLowerCase(Locale.ROOT).contains(loweredToken)) {
                return true;
            }
        }

        log.info("短 query 命中确认失败: questionLength={}, docs={}", normalized.length(), docs.size());
        return false;
    }

    private boolean isShortTokenQuery(String question) {
        if (question == null) {
            return false;
        }
        String compact = question.trim();
        return compact.length() >= 2 && compact.length() <= shortQueryLength
                && SHORT_TOKEN_PATTERN.matcher(compact).matches();
    }

    private String normalizeAnswer(String answer) {
        if (answer == null || answer.isBlank()) {
            return NO_RESULT_RESPONSE;
        }
        String normalized = answer.trim();
        if (isNoResultLike(normalized)) {
            return NO_RESULT_RESPONSE;
        }
        return normalized;
    }

    private boolean isNoResultLike(String text) {
        return text.equals(NO_RESULT_RESPONSE)
                || text.equals(NO_RESULT_MARKER)
                || text.startsWith(NO_RESULT_MARKER + "\n")
                || text.startsWith(NO_RESULT_MARKER + "\r");
    }

    /**
     * 先观察前一小段流式内容，快速识别“无信息”模板。
     * - 命中无信息：立即输出固定模板并结束，防止长篇拒答
     * - 非无信息：尽快释放缓冲并继续实时透传
     */
    private Flux<String> normalizeStreamOutput(Flux<String> rawFlux, String footer) {
        return Flux.defer(() -> {
            StringBuilder probeBuffer = new StringBuilder();
            return rawFlux.<String>handle((chunk, sink) -> {
                if (probeBuffer.length() >= STREAM_PROBE_CHARS) {
                    sink.next(chunk);
                    return;
                }

                probeBuffer.append(chunk);
                String probeText = probeBuffer.toString();
                if (isNoResultLike(probeText.strip())) {
                    sink.next(NO_RESULT_RESPONSE);
                } else if (probeBuffer.length() >= STREAM_PROBE_CHARS) {
                    sink.next(probeText);
                }
            }).concatWith(Flux.defer(() -> {
                if (probeBuffer.length() >= STREAM_PROBE_CHARS) {
                    return Flux.just(footer);
                }
                String answer = normalizeAnswer(probeBuffer.toString());
                return NO_RESULT_RESPONSE.equals(answer) ? Flux.just(answer) : Flux.just(answer, footer);
            })).takeUntil(NO_RESULT_RESPONSE::equals);
        });
    }

    private record SearchParams(int topK, double minScore) {
    }

    private record QueryContext(String originalQuestion, List<String> candidateQueries, SearchParams searchParams) {
    }
}


