package interview.modules.interviewschedule.service;

import interview.common.ai.StructuredOutputInvoker;
import interview.common.exception.BusinessException;
import interview.common.exception.ErrorCode;
import interview.modules.interviewschedule.model.CreateInterviewScheduleRequest;
import interview.modules.interviewschedule.model.ParseResponse;
import interview.modules.llmprovider.service.UserLlmChatClientRegistry;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.converter.BeanOutputConverter;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.Resource;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.format.ResolverStyle;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Slf4j
@Service
public class InterviewParseService {

    private static final Pattern COMPANY_PATTERN = labelPattern("公司|单位|企业");
    private static final Pattern POSITION_PATTERN = labelPattern("岗位|职位|面试岗位");
    private static final Pattern TIME_PATTERN = Pattern.compile(
            "(?<!\\d)(\\d{4})(?:[-/.]|年)(\\d{1,2})(?:[-/.]|月)(\\d{1,2})(?:日|号)?[ T\\t]+(\\d{1,2})[:：](\\d{2})(?:[:：](\\d{2}))?(?!\\d)"
    );
    private static final DateTimeFormatter INVITATION_TIME = DateTimeFormatter.ofPattern("uuuu-M-d H:mm:ss")
            .withResolverStyle(ResolverStyle.STRICT);
    private static final Pattern LINK_PATTERN = Pattern.compile("(https?://[^\\s<>，。；、）]+)");
    private static final Pattern ROUND_PATTERN = Pattern.compile("(?:轮次[：:]\\h*|第\\h*(?=\\d{1,2}\\h*轮))([1-9]\\d?)(?!\\d)");
    private static final Pattern INTERVIEWER_PATTERN = labelPattern("面试官");

    private final UserLlmChatClientRegistry llmChatClientRegistry;
    private final StructuredOutputInvoker structuredOutputInvoker;
    private final BeanOutputConverter<CreateInterviewScheduleRequest> outputConverter;
    private final String systemPrompt;

    public InterviewParseService(UserLlmChatClientRegistry llmChatClientRegistry, StructuredOutputInvoker structuredOutputInvoker,
                                 @Value("classpath:prompts/schedule-invitation-system.st") Resource prompt) throws IOException {
        this.llmChatClientRegistry = llmChatClientRegistry;
        this.structuredOutputInvoker = structuredOutputInvoker;
        this.outputConverter = new BeanOutputConverter<>(CreateInterviewScheduleRequest.class);
        this.systemPrompt = prompt.getContentAsString(StandardCharsets.UTF_8) + "\n\n" + outputConverter.getFormat();
    }

    public ParseResponse parse(String rawText, String source) {
        return parse(rawText, source, null);
    }

    public ParseResponse parse(String rawText, String source, Long userId) {
        if (rawText == null || rawText.isBlank()) {
            return new ParseResponse(false, null, 0.0, "none", "输入文本为空");
        }

        String company = match(COMPANY_PATTERN, rawText);
        String position = match(POSITION_PATTERN, rawText);
        LocalDateTime time = parseDateTime(rawText);
        String link = match(LINK_PATTERN, rawText);
        String type = detectType(rawText);

        if (company == null || position == null || time == null) {
            return parseWithAi(rawText, userId);
        }

        CreateInterviewScheduleRequest request = new CreateInterviewScheduleRequest(
                company,
                position,
                time,
                type,
                link,
                parseRound(rawText),
                match(INTERVIEWER_PATTERN, rawText),
                source == null || source.isBlank() || "other".equalsIgnoreCase(source) ? null : "来源: " + source
        );
        return new ParseResponse(true, request, 0.85, "rule", "规则解析成功");
    }

    private ParseResponse parseWithAi(String rawText, Long userId) {
        try {
            ChatClient chatClient = llmChatClientRegistry.getDefaultChatClient(userId);
            CreateInterviewScheduleRequest request = structuredOutputInvoker.invoke(chatClient, systemPrompt, rawText,
                    outputConverter, ErrorCode.AI_SERVICE_ERROR, "", "解析面试邀约", log);
            if (request != null && request.companyName() != null && !request.companyName().isBlank()
                    && request.position() != null && !request.position().isBlank() && request.interviewTime() != null) {
                return new ParseResponse(true, request, 0.8, "ai", "AI 已提取信息，请核对后保存");
            }
        } catch (BusinessException e) {
            log.warn("面试邀约 AI 解析失败: code={}", e.getCode());
        }
        return new ParseResponse(false, null, 0.0, "none", "未能提取公司、岗位和面试时间，请手动填写");
    }

    private static Pattern labelPattern(String labels) {
        return Pattern.compile("(?:^|[\\h,，;；])(?:" + labels + ")[：:]\\h*(\\S.{0,99}?)(?=\\h+(?:公司|企业|单位|岗位|职位|面试岗位|面试时间|时间|链接|会议链接|轮次|面试官)[：:]|[；;，,]|$)",
                Pattern.MULTILINE);
    }

    private Integer parseRound(String text) {
        String round = match(ROUND_PATTERN, text);
        return round == null ? null : Integer.valueOf(round);
    }

    private String match(Pattern pattern, String text) {
        Matcher matcher = pattern.matcher(text);
        return matcher.find() ? matcher.group(1).trim() : null;
    }

    private LocalDateTime parseDateTime(String text) {
        Matcher matcher = TIME_PATTERN.matcher(text);
        while (matcher.find()) {
            String seconds = matcher.group(6) == null ? "00" : matcher.group(6);
            String value = "%s-%s-%s %s:%s:%s".formatted(matcher.group(1), matcher.group(2), matcher.group(3),
                    matcher.group(4), matcher.group(5), seconds);
            try {
                return LocalDateTime.parse(value, INVITATION_TIME);
            } catch (DateTimeParseException e) {
                log.debug("跳过格式有效但无法表示的日期时间");
            }
        }
        return null;
    }

    private String detectType(String text) {
        String lower = text.toLowerCase(Locale.ROOT);
        if (lower.contains("电话") || lower.contains("phone")) {
            return "PHONE";
        }
        if (lower.contains("现场") || lower.contains("onsite")) {
            return "ONSITE";
        }
        return "VIDEO";
    }
}

