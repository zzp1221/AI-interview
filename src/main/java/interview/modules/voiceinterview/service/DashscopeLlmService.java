package interview.modules.voiceinterview.service;

import interview.modules.resume.model.ResumeEntity;
import interview.modules.resume.repository.ResumeRepository;
import interview.modules.voiceinterview.config.VoiceInterviewProperties;
import interview.modules.voiceinterview.model.VoiceInterviewSessionEntity;
import interview.modules.llmprovider.model.UserLlmSettingsEntity;
import interview.modules.llmprovider.service.UserLlmChatClientRegistry;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.stereotype.Service;

import java.util.List;

@Service
@Slf4j
public class DashscopeLlmService {

    private final UserLlmChatClientRegistry llmChatClientRegistry;
    private final ResumeRepository resumeRepository;
    private final VoiceInterviewProperties voiceInterviewProperties;
    private final VoiceInterviewPromptService promptService;

    public DashscopeLlmService(
            UserLlmChatClientRegistry llmChatClientRegistry,
            ResumeRepository resumeRepository,
            VoiceInterviewProperties voiceInterviewProperties,
            VoiceInterviewPromptService promptService
    ) {
        this.llmChatClientRegistry = llmChatClientRegistry;
        this.resumeRepository = resumeRepository;
        this.voiceInterviewProperties = voiceInterviewProperties;
        this.promptService = promptService;
    }

    public String chat(String userInput, VoiceInterviewSessionEntity session, List<String> conversationHistory) {
        String resumeText = loadResumeText(session);
        String systemPrompt = promptService.buildSystemPrompt(session, resumeText);
        String userPrompt = buildUserPrompt(userInput, conversationHistory);
        try {
            ChatClient chatClient = resolveChatClient(session);
            String content = chatClient.prompt()
                    .system(systemPrompt)
                    .user(userPrompt)
                    .call()
                    .content();
            return clipForVoice(content);
        } catch (Exception e) {
            log.warn("语音模型调用失败: sessionId={}, errorType={}",
                session == null ? null : session.getId(), e.getClass().getSimpleName());
            return "收到，你继续展开你刚才的关键决策、风险控制和结果量化。";
        }
    }

    private ChatClient resolveChatClient(VoiceInterviewSessionEntity session) {
        if (session == null || session.getUserId() == null || session.getLlmProvider() == null
                || UserLlmSettingsEntity.ENVIRONMENT_PROVIDER.equals(session.getLlmProvider())
                || session.getLlmModel() == null) {
            return llmChatClientRegistry.getEnvironmentChatClient();
        }
        return llmChatClientRegistry.getChatClient(session.getUserId(), session.getLlmProvider(), session.getLlmModel());
    }

    private String buildUserPrompt(String userInput, List<String> conversationHistory) {
        StringBuilder builder = new StringBuilder();
        if (conversationHistory != null && !conversationHistory.isEmpty()) {
            builder.append("历史对话：\n");
            conversationHistory.forEach(line -> builder.append(line).append('\n'));
        }
        builder.append("候选人最新回答：").append(userInput);
        return builder.toString();
    }

    private String loadResumeText(VoiceInterviewSessionEntity session) {
        if (session == null || session.getResumeId() == null) {
            return "";
        }
        ResumeEntity resume = resumeRepository.findByIdAndUserId(session.getResumeId(), session.getUserId()).orElse(null);
        if (resume == null || resume.getResumeText() == null) {
            return "";
        }
        String text = resume.getResumeText().trim();
        if (text.length() <= 500) {
            return text;
        }
        return text.substring(0, 500);
    }

    private String clipForVoice(String content) {
        if (content == null || content.isBlank()) {
            return "请继续补充你刚才方案里的关键技术取舍。";
        }
        String normalized = content.replaceAll("\\s+", " ").trim();
        int maxChars = Math.max(80, voiceInterviewProperties.getAiQuestionMaxChars());
        if (normalized.length() <= maxChars) {
            return normalized;
        }
        return normalized.substring(0, maxChars) + "…";
    }
}
