package interview.modules.voiceinterview.service;

import com.alibaba.dashscope.audio.qwen_tts_realtime.QwenTtsRealtime;
import com.alibaba.dashscope.audio.qwen_tts_realtime.QwenTtsRealtimeAudioFormat;
import com.alibaba.dashscope.audio.qwen_tts_realtime.QwenTtsRealtimeCallback;
import com.alibaba.dashscope.audio.qwen_tts_realtime.QwenTtsRealtimeConfig;
import com.alibaba.dashscope.audio.qwen_tts_realtime.QwenTtsRealtimeParam;
import com.google.gson.JsonObject;
import interview.modules.voiceinterview.config.VoiceInterviewProperties;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.Base64;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

@Service
@Slf4j
@RequiredArgsConstructor
public class QwenTtsService {

    private final VoiceInterviewProperties voiceInterviewProperties;

    public byte[] synthesize(String text) {
        if (text == null || text.trim().isEmpty()) {
            return new byte[0];
        }
        VoiceInterviewProperties.TtsConfig tts = voiceInterviewProperties.getQwen().getTts();
        if (!tts.isEnabled() || tts.getApiKey() == null || tts.getApiKey().isBlank()) {
            return new byte[0];
        }

        CountDownLatch latch = new CountDownLatch(1);
        ByteArrayBuffer audioBuffer = new ByteArrayBuffer();
        AtomicReference<Throwable> errorRef = new AtomicReference<>();

        QwenTtsRealtimeParam param = QwenTtsRealtimeParam.builder()
                .model(tts.getModel())
                .apikey(tts.getApiKey())
                .build();

        QwenTtsRealtimeCallback callback = new QwenTtsRealtimeCallback() {
            @Override
            public void onOpen() {
                log.debug("TTS opened");
            }

            @Override
            public void onEvent(JsonObject message) {
                handleServerEvent(message, audioBuffer, latch, errorRef);
            }

            @Override
            public void onClose(int code, String reason) {
                log.debug("TTS closed, code={}, reason={}", code, reason);
                latch.countDown();
            }
        };

        QwenTtsRealtime realtime = new QwenTtsRealtime(param, callback);
        try {
            realtime.connect();
            QwenTtsRealtimeConfig config = QwenTtsRealtimeConfig.builder()
                    .voice(tts.getVoice())
                    .responseFormat(resolveAudioFormat(tts.getSampleRate()))
                    .mode(tts.getMode())
                    .languageType(tts.getLanguageType())
                    .speechRate(tts.getSpeechRate())
                    .volume(tts.getVolume())
                    .build();
            realtime.updateSession(config);
            realtime.appendText(text);
            realtime.commit();

            boolean completed = latch.await(30, TimeUnit.SECONDS);
            if (!completed) {
                log.warn("TTS timeout");
                return new byte[0];
            }
            Throwable error = errorRef.get();
            if (error != null) {
                log.warn("TTS failed: {}", error.getMessage());
                return new byte[0];
            }
            return audioBuffer.toByteArray();
        } catch (Exception e) {
            log.error("TTS synthesize failed: {}", e.getMessage(), e);
            return new byte[0];
        } finally {
            try {
                realtime.close();
            } catch (Exception ignore) {
            }
        }
    }

    private void handleServerEvent(
            JsonObject message,
            ByteArrayBuffer audioBuffer,
            CountDownLatch latch,
            AtomicReference<Throwable> errorRef
    ) {
        try {
            String type = message.has("type") ? message.get("type").getAsString() : "";
            switch (type) {
                case "response.audio.delta" -> {
                    if (message.has("delta")) {
                        byte[] chunk = Base64.getDecoder().decode(message.get("delta").getAsString());
                        audioBuffer.append(chunk);
                    }
                }
                case "response.done" -> latch.countDown();
                case "error" -> {
                    String errorMsg = "Unknown TTS error";
                    if (message.has("error") && message.get("error").isJsonObject()) {
                        JsonObject error = message.getAsJsonObject("error");
                        if (error.has("message")) {
                            errorMsg = error.get("message").getAsString();
                        }
                    }
                    errorRef.set(new IllegalStateException(errorMsg));
                    latch.countDown();
                }
                default -> {
                }
            }
        } catch (Exception e) {
            errorRef.set(e);
            latch.countDown();
        }
    }

    private QwenTtsRealtimeAudioFormat resolveAudioFormat(int sampleRate) {
        // dashscope-sdk-java 2.22.7 currently exposes only 24k PCM enum.
        // Keep the method signature for forward compatibility if more formats are added later.
        return QwenTtsRealtimeAudioFormat.PCM_24000HZ_MONO_16BIT;
    }

    private static class ByteArrayBuffer {
        private final java.io.ByteArrayOutputStream outputStream = new java.io.ByteArrayOutputStream();

        private synchronized void append(byte[] bytes) {
            outputStream.write(bytes, 0, bytes.length);
        }

        private synchronized byte[] toByteArray() {
            return outputStream.toByteArray();
        }
    }
}
