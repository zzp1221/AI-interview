package interview.modules.voiceinterview.service;

import com.alibaba.dashscope.audio.omni.OmniRealtimeCallback;
import com.alibaba.dashscope.audio.omni.OmniRealtimeConfig;
import com.alibaba.dashscope.audio.omni.OmniRealtimeConversation;
import com.alibaba.dashscope.audio.omni.OmniRealtimeModality;
import com.alibaba.dashscope.audio.omni.OmniRealtimeParam;
import com.alibaba.dashscope.audio.omni.OmniRealtimeTranscriptionParam;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import interview.modules.voiceinterview.config.VoiceInterviewProperties;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.Base64;
import java.util.Collections;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

@Service
@Slf4j
@RequiredArgsConstructor
public class QwenAsrService {

    private static final int MAX_RECONNECT_ATTEMPTS = 3;
    private static final long RECONNECT_BACKOFF_MS = 200L;

    private final VoiceInterviewProperties voiceInterviewProperties;
    private final Map<String, AsrSession> sessions = new ConcurrentHashMap<>();

    public void startTranscription(
            String sessionId,
            Consumer<String> onFinal,
            Consumer<String> onPartial,
            Consumer<Throwable> onError,
            Consumer<String> onSystemEvent
    ) {
        AsrSession session = new AsrSession(onFinal, onPartial, onError, onSystemEvent);
        sessions.put(sessionId, session);
        if (isDashScopeEnabled()) {
            startDashScopeSession(sessionId, session);
        }
    }

    public void sendAudio(String sessionId, byte[] audioData) {
        AsrSession session = sessions.get(sessionId);
        if (session == null) {
            throw new IllegalStateException("No active ASR session: " + sessionId);
        }
        session.hasReportedRecovered = false;

        OmniRealtimeConversation conversation = session.conversation.get();
        if (conversation != null) {
            try {
                conversation.appendAudio(Base64.getEncoder().encodeToString(audioData));
            } catch (Exception e) {
                log.warn("ASR append audio failed, session={}, trying reconnect: {}", sessionId, e.getMessage());
                if (tryReconnectAndResend(sessionId, session, audioData)) {
                    return;
                }
                if (session.onError != null) {
                    session.onError.accept(new IllegalStateException("语音识别连接异常，请重试", e));
                }
            }
            return;
        }
        if (isDashScopeEnabled() && !session.stopRequested) {
            if (tryReconnectAndResend(sessionId, session, audioData)) {
                return;
            }
        }
    }

    public String flushRecognizedText(String sessionId, String submitText) {
        AsrSession session = sessions.get(sessionId);
        String recognized = session == null ? "" : session.drainRecognizedText();
        return submitText != null && !submitText.isBlank() ? submitText.trim() : recognized;
    }

    public void stopTranscription(String sessionId) {
        AsrSession session = sessions.remove(sessionId);
        if (session == null) {
            return;
        }
        session.stopRequested = true;
        OmniRealtimeConversation conversation = session.conversation.getAndSet(null);
        if (conversation != null) {
            try {
                conversation.endSession();
            } catch (Exception ignore) {
            }
            try {
                conversation.close();
            } catch (Exception ignore) {
            }
        }
    }

    private boolean isDashScopeEnabled() {
        VoiceInterviewProperties.AsrConfig asr = voiceInterviewProperties.getQwen().getAsr();
        return asr.isEnabled() && asr.getApiKey() != null && !asr.getApiKey().isBlank();
    }

    private void startDashScopeSession(String sessionId, AsrSession session) {
        VoiceInterviewProperties.AsrConfig asr = voiceInterviewProperties.getQwen().getAsr();
        OmniRealtimeParam param = OmniRealtimeParam.builder()
                .model(asr.getModel())
                .url(asr.getUrl())
                .apikey(asr.getApiKey())
                .build();

        AtomicReference<OmniRealtimeConversation> conversationRef = new AtomicReference<>();
        OmniRealtimeCallback callback = new OmniRealtimeCallback() {
            @Override
            public void onOpen() {
                log.debug("ASR opened, session={}", sessionId);
            }

            @Override
            public void onEvent(JsonObject message) {
                handleServerEvent(sessionId, session, message);
            }

            @Override
            public void onClose(int code, String reason) {
                log.info("ASR closed, session={}, code={}, reason={}", sessionId, code, reason);
                OmniRealtimeConversation closed = conversationRef.get();
                if (closed != null) {
                    session.conversation.compareAndSet(closed, null);
                }
                if (!session.stopRequested) {
                    scheduleReconnect(sessionId, session);
                }
            }
        };

        OmniRealtimeConversation conversation = new OmniRealtimeConversation(param, callback);
        conversationRef.set(conversation);
        session.conversation.set(conversation);

        Thread connectThread = new Thread(() -> {
            try {
                conversation.connect();
                OmniRealtimeTranscriptionParam transcriptionParam = new OmniRealtimeTranscriptionParam();
                transcriptionParam.setLanguage(asr.getLanguage());
                transcriptionParam.setInputSampleRate(asr.getSampleRate());
                transcriptionParam.setInputAudioFormat(asr.getFormat());
                OmniRealtimeConfig config = OmniRealtimeConfig.builder()
                        .modalities(Collections.singletonList(OmniRealtimeModality.TEXT))
                        .enableTurnDetection(asr.isEnableTurnDetection())
                        .turnDetectionType(asr.getTurnDetectionType())
                        .turnDetectionThreshold(asr.getTurnDetectionThreshold())
                        .turnDetectionSilenceDurationMs(asr.getTurnDetectionSilenceDurationMs())
                        .transcriptionConfig(transcriptionParam)
                        .build();
                conversation.updateSession(config);
                session.reconnectAttempts = 0;
                if (session.onSystemEvent != null && session.awaitingRecoveryNotice) {
                    session.onSystemEvent.accept("recovered");
                    session.awaitingRecoveryNotice = false;
                }
                log.info("ASR started, session={}", sessionId);
            } catch (Exception e) {
                log.error("ASR start failed, session={}: {}", sessionId, e.getMessage(), e);
                session.conversation.compareAndSet(conversation, null);
                if (session.onError != null) {
                    session.onError.accept(e);
                }
            }
        }, "voice-asr-" + sessionId);
        connectThread.setDaemon(true);
        connectThread.start();
    }

    private void scheduleReconnect(String sessionId, AsrSession session) {
        if (!isDashScopeEnabled() || session.stopRequested || session.reconnecting) {
            return;
        }
        if (session.reconnectAttempts >= MAX_RECONNECT_ATTEMPTS) {
            if (session.onSystemEvent != null) {
                session.onSystemEvent.accept("failed");
            }
            session.awaitingRecoveryNotice = false;
            if (session.onError != null) {
                session.onError.accept(new IllegalStateException("语音识别连接已断开，请刷新页面重试"));
            }
            return;
        }
        session.reconnecting = true;
        session.reconnectAttempts++;
        session.awaitingRecoveryNotice = true;
        if (session.onSystemEvent != null) {
            session.onSystemEvent.accept("reconnecting");
        }
        long backoff = RECONNECT_BACKOFF_MS * session.reconnectAttempts;
        Thread reconnectThread = new Thread(() -> {
            try {
                Thread.sleep(backoff);
                if (!session.stopRequested && sessions.containsKey(sessionId)) {
                    startDashScopeSession(sessionId, session);
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } finally {
                session.reconnecting = false;
            }
        }, "voice-asr-reconnect-" + sessionId);
        reconnectThread.setDaemon(true);
        reconnectThread.start();
    }

    private boolean tryReconnectAndResend(String sessionId, AsrSession session, byte[] audioData) {
        synchronized (session.lock) {
            OmniRealtimeConversation current = session.conversation.get();
            if (current != null) {
                try {
                    current.appendAudio(Base64.getEncoder().encodeToString(audioData));
                    return true;
                } catch (Exception ignore) {
                }
            }
            scheduleReconnect(sessionId, session);
        }
        for (int i = 0; i < 8; i++) {
            try {
                Thread.sleep(80);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return false;
            }
            OmniRealtimeConversation recovered = session.conversation.get();
            if (recovered == null) {
                continue;
            }
            try {
                recovered.appendAudio(Base64.getEncoder().encodeToString(audioData));
                if (session.onSystemEvent != null && !session.hasReportedRecovered) {
                    session.onSystemEvent.accept("recovered");
                    session.awaitingRecoveryNotice = false;
                    session.hasReportedRecovered = true;
                }
                return true;
            } catch (Exception ignore) {
            }
        }
        return false;
    }

    private void handleServerEvent(String sessionId, AsrSession session, JsonObject message) {
        try {
            String eventType = message.has("type") ? message.get("type").getAsString() : "";
            switch (eventType) {
                case "conversation.item.input_audio_transcription.completed" -> {
                    String transcript = message.has("transcript") ? message.get("transcript").getAsString() : "";
                    if (!transcript.isBlank()) {
                        session.appendRecognizedText(transcript);
                        if (session.onFinal != null) {
                            session.onFinal.accept(transcript);
                        }
                    }
                }
                case "conversation.item.input_audio_transcription.text",
                     "conversation.item.input_audio_transcription.delta" -> {
                    if (session.onPartial != null) {
                        String partial = extractTranscriptPayload(message);
                        if (partial != null && !partial.isBlank()) {
                            session.onPartial.accept(partial);
                        }
                    }
                }
                case "error" -> {
                    JsonObject error = message.has("error") && message.get("error").isJsonObject()
                            ? message.getAsJsonObject("error")
                            : null;
                    String errorMessage = error != null && error.has("message")
                            ? error.get("message").getAsString()
                            : "Unknown ASR error";
                    if (session.onError != null) {
                        session.onError.accept(new IllegalStateException(errorMessage));
                    }
                }
                default -> {
                }
            }
        } catch (Exception e) {
            log.warn("ASR event parse failed, session={}: {}", sessionId, e.getMessage());
            if (session.onError != null) {
                session.onError.accept(e);
            }
        }
    }

    private static String extractTranscriptPayload(JsonObject message) {
        if (message.has("transcript") && !message.get("transcript").isJsonNull()) {
            JsonElement transcript = message.get("transcript");
            if (transcript.isJsonPrimitive()) {
                return transcript.getAsString();
            }
        }
        if (message.has("text") || message.has("stash")) {
            String prefix = "";
            String suffix = "";
            if (message.has("text") && !message.get("text").isJsonNull() && message.get("text").isJsonPrimitive()) {
                prefix = message.get("text").getAsString();
            }
            if (message.has("stash") && !message.get("stash").isJsonNull() && message.get("stash").isJsonPrimitive()) {
                suffix = message.get("stash").getAsString();
            }
            String combined = prefix + suffix;
            if (!combined.isBlank()) {
                return combined;
            }
        }
        if (message.has("delta") && !message.get("delta").isJsonNull()) {
            JsonElement delta = message.get("delta");
            if (delta.isJsonPrimitive()) {
                return delta.getAsString();
            }
        }
        return null;
    }

    private static class AsrSession {
        private final StringBuilder recognizedText = new StringBuilder();
        private final AtomicReference<OmniRealtimeConversation> conversation = new AtomicReference<>();
        private final Object lock = new Object();
        private final Consumer<String> onFinal;
        private final Consumer<String> onPartial;
        private final Consumer<Throwable> onError;
        private final Consumer<String> onSystemEvent;
        private volatile int reconnectAttempts = 0;
        private volatile boolean stopRequested = false;
        private volatile boolean reconnecting = false;
        private volatile boolean hasReportedRecovered = false;
        private volatile boolean awaitingRecoveryNotice = false;

        private AsrSession(
                Consumer<String> onFinal,
                Consumer<String> onPartial,
                Consumer<Throwable> onError,
                Consumer<String> onSystemEvent
        ) {
            this.onFinal = onFinal;
            this.onPartial = onPartial;
            this.onError = onError;
            this.onSystemEvent = onSystemEvent;
        }

        private synchronized void appendRecognizedText(String text) {
            if (text == null || text.isBlank()) {
                return;
            }
            if (!recognizedText.isEmpty()) {
                recognizedText.append('\n');
            }
            recognizedText.append(text.trim());
        }

        private synchronized String drainRecognizedText() {
            String text = recognizedText.toString().trim();
            recognizedText.setLength(0);
            return text;
        }
    }
}
