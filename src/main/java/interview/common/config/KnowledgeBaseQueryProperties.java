package interview.common.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

@Data
@Component
@ConfigurationProperties(prefix = "app.ai.rag")
public class KnowledgeBaseQueryProperties {

    private Rewrite rewrite = new Rewrite();
    private Search search = new Search();
    private Prompt prompt = new Prompt();

    @Data
    public static class Rewrite {
        private boolean enabled = true;
    }

    @Data
    public static class Search {
        private boolean mergeOriginalQuery;
        private int shortQueryLength = 4;
        private int topkShort = 20;
        private int topkMedium = 12;
        private int topkLong = 8;
        private double minScoreShort = 0.18;
        private double minScoreDefault = 0.28;
    }

    @Data
    public static class Prompt {
        private String system = "classpath:prompts/knowledgebase-query-system.st";
        private String user = "classpath:prompts/knowledgebase-query-user.st";
        private String rewrite = "classpath:prompts/knowledgebase-query-rewrite.st";
    }
}
