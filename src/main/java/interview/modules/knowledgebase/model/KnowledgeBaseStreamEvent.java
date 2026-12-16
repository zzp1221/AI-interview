package interview.modules.knowledgebase.model;

import org.springframework.http.codec.ServerSentEvent;

public record KnowledgeBaseStreamEvent(String text) {
    public static ServerSentEvent<KnowledgeBaseStreamEvent> chunk(String text) {
        return event("chunk", text);
    }

    public static ServerSentEvent<KnowledgeBaseStreamEvent> error(String text) {
        return event("error", text);
    }

    public static ServerSentEvent<KnowledgeBaseStreamEvent> done() {
        return event("done", "");
    }

    private static ServerSentEvent<KnowledgeBaseStreamEvent> event(String name, String text) {
        return ServerSentEvent.<KnowledgeBaseStreamEvent>builder(new KnowledgeBaseStreamEvent(text))
                .event(name)
                .build();
    }
}
