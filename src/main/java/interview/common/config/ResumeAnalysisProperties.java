package interview.common.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

@Data
@Component
@ConfigurationProperties(prefix = "app.resume.analysis")
public class ResumeAnalysisProperties {

    private Prompt prompt = new Prompt();

    @Data
    public static class Prompt {
        private String system = "classpath:prompts/resume-analysis-system.st";
        private String user = "classpath:prompts/resume-analysis-user.st";
    }
}
