package interview.modules.voiceinterview.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

@Data
@Component
@ConfigurationProperties(prefix = "app.voice-interview")
public class VoiceInterviewProperties {

    private String llmProvider = "dashscope";
    private int aiQuestionMaxChars = 120;
    private QwenConfig qwen = new QwenConfig();

    @Data
    public static class QwenConfig {
        private AsrConfig asr = new AsrConfig();
        private TtsConfig tts = new TtsConfig();
    }

    @Data
    public static class AsrConfig {
        private boolean enabled = false;
        private String url = "wss://dashscope.aliyuncs.com/api-ws/v1/realtime";
        private String model = "qwen3-asr-flash-realtime";
        private String apiKey;
        private String language = "zh";
        private String format = "pcm";
        private int sampleRate = 16000;
        private boolean enableTurnDetection = true;
        private String turnDetectionType = "server_vad";
        private float turnDetectionThreshold = 0.0f;
        private int turnDetectionSilenceDurationMs = 2000;
    }

    @Data
    public static class TtsConfig {
        private boolean enabled = false;
        private String model = "qwen3-tts-flash-realtime";
        private String apiKey;
        private String voice = "Cherry";
        private String format = "pcm";
        private int sampleRate = 24000;
        private String mode = "commit";
        private String languageType = "Chinese";
        private float speechRate = 1.0f;
        private int volume = 60;
    }
}
