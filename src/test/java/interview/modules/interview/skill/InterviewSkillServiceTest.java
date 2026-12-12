package interview.modules.interview.skill;

import interview.common.ai.StructuredOutputInvoker;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.core.io.ClassPathResource;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class InterviewSkillServiceTest {

    @Test
    void loadsPresetMetadataAndResolvesSharedReferences() throws Exception {
        InterviewSkillService skills = new InterviewSkillService(mock(ChatClient.Builder.class),
            mock(StructuredOutputInvoker.class), JsonMapper.builder().build(),
            new ClassPathResource("prompts/jd-parse-system.st"));

        assertThat(skills.getAllSkills()).extracting(InterviewSkillService.SkillDTO::id)
            .contains("frontend", "java-backend", "python-backend");
        assertThat(skills.getSkill("frontend").categories()).extracting(InterviewSkillService.CategoryDTO::key)
            .contains("JAVASCRIPT");
        assertThat(skills.findReference("JAVASCRIPT", "shared/java.md")).isEqualTo("javascript.md");
        assertThat(skills.referenceContent("javascript.md")).contains("事件循环").contains("\n");
        assertThat(skills.findReference("UNKNOWN", "../application.yml")).isNull();
    }
}
