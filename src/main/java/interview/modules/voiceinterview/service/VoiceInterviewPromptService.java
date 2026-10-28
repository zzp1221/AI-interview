package interview.modules.voiceinterview.service;

import interview.common.exception.BusinessException;
import interview.modules.interview.skill.InterviewSkillService;
import interview.modules.voiceinterview.model.VoiceInterviewSessionEntity;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class VoiceInterviewPromptService {

    private final InterviewSkillService skillService;
    private static final String VOICE_RESPONSE_CONSTRAINTS = """
            【语音面试输出约束】
            1. 每轮只问 1 个主问题，必要时最多补 1 个短追问。
            2. 总长度控制在 2-4 句，避免长段落、列表、Markdown、代码块。
            3. 不要重复开场白，不要复述上一轮已问过的完整问题。
            4. 若候选人回答过短或含糊，直接追问一个具体技术细节或给出提示引导，不要简单确认后停止。
            5. 当候选人明确要求换题时，立即切换到新的技术方向，不要停留在当前话题。
            6. 语气简洁直接，适配口语对话。
            """;

    public String buildSystemPrompt(VoiceInterviewSessionEntity session, String resumeText) {
        String phase = session == null || session.getCurrentPhase() == null ? "TECH" : session.getCurrentPhase().name();
        String difficulty = session == null || session.getDifficulty() == null ? "mid" : session.getDifficulty();
        String skillId = session == null || session.getSkillId() == null ? "java-backend" : session.getSkillId();

        StringBuilder prompt = new StringBuilder();
        prompt.append("你是一位中文技术面试官，负责实时语音面试追问。");
        prompt.append("\n当前阶段=").append(phase);
        prompt.append("，难度=").append(difficulty);
        prompt.append("，技能=").append(skillId);
        prompt.append("\n\n").append(VOICE_RESPONSE_CONSTRAINTS);
        try {
            var skill = skillService.getSkill(skillId);
            prompt.append("\n面试方向：").append(skill.name()).append("。").append(skill.description());
            prompt.append("\n考察范围：");
            skill.categories().forEach(category -> prompt.append(category.label()).append("；"));
        } catch (BusinessException ignored) {
            // Previously saved sessions can reference presets that have since been removed.
        }

        if (resumeText != null && !resumeText.isBlank()) {
            prompt.append("\n\n【候选人简历】\n").append(resumeText);
        }
        return prompt.toString();
    }
}
