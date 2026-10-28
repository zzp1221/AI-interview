package interview.modules.voiceinterview.handler;

import interview.modules.voiceinterview.dto.WebSocketControlMessage;
import interview.common.model.AsyncTaskStatus;
import interview.common.exception.BusinessException;
import interview.modules.voiceinterview.model.VoiceInterviewSessionEntity;
import interview.modules.voiceinterview.model.VoiceInterviewSessionStatus;
import interview.modules.voiceinterview.service.DashscopeLlmService;
import interview.modules.voiceinterview.service.QwenAsrService;
import interview.modules.voiceinterview.service.QwenTtsService;
import interview.modules.voiceinterview.service.VoiceInterviewService;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.ConcurrentWebSocketSessionDecorator;
import org.springframework.web.socket.handler.TextWebSocketHandler;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

@Component
@RequiredArgsConstructor
@Slf4j
public class VoiceInterviewWebSocketHandler extends TextWebSocketHandler {

    private final ObjectMapper objectMapper;
    private final VoiceInterviewService interviewService;
    private final QwenAsrService asrService;
    private final QwenTtsService ttsService;
    private final DashscopeLlmService llmService;
    private final Map<String, WebSocketSession> sessions = new ConcurrentHashMap<>();
    private final Map<String, Boolean> asrRecoveringState = new ConcurrentHashMap<>();
    private final Map<String, Long> lastActivityTime = new ConcurrentHashMap<>();
    private final Map<String, Boolean> pauseWarningSent = new ConcurrentHashMap<>();
    private final ScheduledExecutorService pauseTimeoutScheduler = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread thread = new Thread(r);
        thread.setDaemon(true);
        thread.setName("voice-pause-timeout-checker");
        return thread;
    });
    private static final long PAUSE_TIMEOUT_MS = 5 * 60 * 1000L;
    private static final long WARNING_TIME_MS = PAUSE_TIMEOUT_MS - 30 * 1000L;

    @PostConstruct
    void initPauseScheduler() {
        pauseTimeoutScheduler.scheduleWithFixedDelay(this::checkPauseTimeout, 30, 15, TimeUnit.SECONDS);
    }

    @PreDestroy
    void destroyPauseScheduler() {
        pauseTimeoutScheduler.shutdownNow();
    }

    @Override
    public void afterConnectionEstablished(WebSocketSession session) throws Exception {
        String sessionId = extractSessionId(session);
        Long sessionIdLong = parseSessionId(sessionId);
        VoiceInterviewSessionEntity entity = sessionIdLong == null ? null : interviewService.getById(sessionIdLong);
        if (entity == null || entity.getStatus() != VoiceInterviewSessionStatus.IN_PROGRESS) {
            session.close(CloseStatus.POLICY_VIOLATION.withReason("Session is not active"));
            return;
        }
        session.setTextMessageSizeLimit(64 * 1024);
        WebSocketSession connection = new ConcurrentWebSocketSessionDecorator(session, 10_000, 512 * 1024);
        if (sessions.putIfAbsent(sessionId, connection) != null) {
            session.close(CloseStatus.POLICY_VIOLATION.withReason("Session already connected"));
            return;
        }
        asrRecoveringState.put(sessionId, false);
        touchActivity(sessionId);
        interviewService.registerEvaluationStatusListener(sessionIdLong,
                (status, error) -> sendEvaluationStatusControl(connection, status, error));
        asrService.startTranscription(
                sessionId,
                finalText -> send(connection, Map.of("type", "subtitle", "text", finalText, "isFinal", false)),
                partial -> send(connection, Map.of("type", "subtitle", "text", partial, "isFinal", false)),
                error -> send(connection, Map.of("type", "error", "message", "语音识别失败，请重试")),
                event -> handleAsrSystemEvent(sessionId, connection, event)
        );
        send(connection, Map.of(
                "type", "control",
                "action", "welcome",
                "message", "语音连接已建立，请开始作答"
        ));
        if (interviewService.getConversationHistoryLines(sessionIdLong).isEmpty()) {
            String opening = switch (entity.getCurrentPhase()) {
                case INTRO -> "请简要介绍自己，并说说你最熟悉的技术方向。";
                case PROJECT -> "请介绍一个有代表性的项目，以及你在其中负责的工作。";
                case HR -> "请介绍你希望在下一份工作中解决的问题。";
                default -> "请介绍你的相关经验，并举例说明你解决过的一个技术问题。";
            };
            interviewService.saveMessage(sessionIdLong, null, opening);
            sendInterviewerReply(connection, opening);
        }
    }

    @Override
    protected void handleTextMessage(WebSocketSession session, TextMessage message) throws Exception {
        String sessionId = extractSessionId(session);
        WebSocketSession connection = sessions.get(sessionId);
        if (connection == null || !connection.getId().equals(session.getId())) {
            return;
        }
        JsonNode node = objectMapper.readTree(message.getPayload());
        String type = node.path("type").asText();
        Long id = Long.parseLong(sessionId);

        if ("audio".equals(type)) {
            String base64Audio = node.path("data").asText();
            if (base64Audio != null && !base64Audio.isBlank()) {
                byte[] audioData = Base64.getDecoder().decode(base64Audio);
                asrService.sendAudio(sessionId, audioData);
                touchActivity(sessionId);
            }
            return;
        }

        if ("control".equals(type)) {
            WebSocketControlMessage control = objectMapper.treeToValue(node, WebSocketControlMessage.class);
            handleControl(id, connection, control);
        }
    }

    private void handleControl(Long sessionId, WebSocketSession session, WebSocketControlMessage control) {
        if (control == null || control.action() == null) {
            return;
        }
        try {
            switch (control.action()) {
                case "submit" -> {
                    String userTextFromTextInput = "";
                    if (control.data() != null && control.data().get("text") instanceof String t) {
                        userTextFromTextInput = t.trim();
                    }
                    String userText = asrService.flushRecognizedText(sessionId.toString(), userTextFromTextInput);
                    if (userText.isBlank()) {
                        send(session, Map.of("type", "error", "message", "未检测到可提交的回答，请继续作答"));
                        return;
                    }
                    if (userText.length() > 4_000) {
                        send(session, Map.of("type", "error", "message", "单次回答不能超过 4000 字"));
                        return;
                    }
                    touchActivity(sessionId.toString());
                    VoiceInterviewSessionEntity entity = interviewService.getById(sessionId);
                    if (entity == null || entity.getStatus() != VoiceInterviewSessionStatus.IN_PROGRESS) {
                        session.close(CloseStatus.POLICY_VIOLATION);
                        return;
                    }
                    List<String> history = interviewService.getConversationHistoryLines(sessionId);
                    String aiText = llmService.chat(userText, entity, history);
                    interviewService.saveMessage(sessionId, userText, aiText);
                    send(session, Map.of("type", "subtitle", "text", userText, "isFinal", true));
                    sendInterviewerReply(session, aiText);
                }
                case "start_phase" -> {
                    if (control.phase() == null || control.phase().isBlank()) {
                        send(session, Map.of("type", "error", "message", "缺少阶段参数"));
                        return;
                    }
                    interviewService.startPhase(sessionId, control.phase());
                    touchActivity(sessionId.toString());
                    send(session, Map.of(
                            "type", "control",
                            "action", "phase_started",
                            "phase", control.phase().toUpperCase(),
                            "message", "阶段已切换为 " + control.phase().toUpperCase()
                    ));
                }
                case "end_interview" -> {
                    interviewService.endSessionBySystem(sessionId);
                    send(session, Map.of(
                            "type", "control",
                            "action", "ended",
                            "message", "面试已结束，评估任务已提交"
                    ));
                }
                default -> log.debug("ignore control action={}", control.action());
            }
        } catch (BusinessException e) {
            send(session, Map.of("type", "error", "message", e.getMessage()));
        } catch (Exception e) {
            log.warn("语音面试指令处理失败: sessionId={}, errorType={}", sessionId, e.getClass().getSimpleName());
            send(session, Map.of("type", "error", "message", "处理回答失败，请重试"));
        }
    }

    private void sendInterviewerReply(WebSocketSession session, String text) {
        send(session, Map.of("type", "text", "content", text));
        byte[] audio = ttsService.synthesize(text);
        if (audio.length > 0) {
            byte[] wavAudio = convertPcmToWav(audio, 24000);
            send(session, Map.of("type", "audio", "data", Base64.getEncoder().encodeToString(wavAudio)));
        }
    }

    @Override
    public void afterConnectionClosed(WebSocketSession session, CloseStatus status) throws Exception {
        String sessionId = extractSessionId(session);
        Long sessionIdLong = parseSessionId(sessionId);
        WebSocketSession connection = sessions.get(sessionId);
        if (connection == null || !connection.getId().equals(session.getId())) {
            return;
        }
        asrRecoveringState.remove(sessionId);
        lastActivityTime.remove(sessionId);
        pauseWarningSent.remove(sessionId);
        if (sessionIdLong != null) {
            interviewService.unregisterEvaluationStatusListener(sessionIdLong);
        }
        try {
            asrService.stopTranscription(sessionId);
        } finally {
            sessions.remove(sessionId, connection);
        }
    }

    private void send(WebSocketSession session, Object payload) {
        try {
            if (session != null && session.isOpen()) {
                session.sendMessage(new TextMessage(objectMapper.writeValueAsString(payload)));
            }
        } catch (Exception e) {
            log.warn("发送WebSocket消息失败: {}", e.getMessage());
        }
    }

    private String extractSessionId(WebSocketSession session) {
        String path = session.getUri() == null ? "" : session.getUri().getPath();
        return path.substring(path.lastIndexOf('/') + 1);
    }

    private Long parseSessionId(String sessionId) {
        try {
            return Long.parseLong(sessionId);
        } catch (Exception e) {
            return null;
        }
    }

    private byte[] convertPcmToWav(byte[] pcmData, int sampleRate) {
        int bitsPerSample = 16;
        int channels = 1;
        int byteRate = sampleRate * channels * bitsPerSample / 8;
        int blockAlign = channels * bitsPerSample / 8;
        int dataSize = pcmData.length;
        int fileSize = 36 + dataSize;
        byte[] wavData = new byte[44 + dataSize];

        int p = 0;
        wavData[p++] = 'R'; wavData[p++] = 'I'; wavData[p++] = 'F'; wavData[p++] = 'F';
        writeIntLE(wavData, p, fileSize); p += 4;
        wavData[p++] = 'W'; wavData[p++] = 'A'; wavData[p++] = 'V'; wavData[p++] = 'E';
        wavData[p++] = 'f'; wavData[p++] = 'm'; wavData[p++] = 't'; wavData[p++] = ' ';
        writeIntLE(wavData, p, 16); p += 4;
        writeShortLE(wavData, p, (short) 1); p += 2;
        writeShortLE(wavData, p, (short) channels); p += 2;
        writeIntLE(wavData, p, sampleRate); p += 4;
        writeIntLE(wavData, p, byteRate); p += 4;
        writeShortLE(wavData, p, (short) blockAlign); p += 2;
        writeShortLE(wavData, p, (short) bitsPerSample); p += 2;
        wavData[p++] = 'd'; wavData[p++] = 'a'; wavData[p++] = 't'; wavData[p++] = 'a';
        writeIntLE(wavData, p, dataSize);
        System.arraycopy(pcmData, 0, wavData, 44, dataSize);
        return wavData;
    }

    private void writeIntLE(byte[] target, int offset, int value) {
        target[offset] = (byte) (value & 0xFF);
        target[offset + 1] = (byte) ((value >>> 8) & 0xFF);
        target[offset + 2] = (byte) ((value >>> 16) & 0xFF);
        target[offset + 3] = (byte) ((value >>> 24) & 0xFF);
    }

    private void writeShortLE(byte[] target, int offset, short value) {
        target[offset] = (byte) (value & 0xFF);
        target[offset + 1] = (byte) ((value >>> 8) & 0xFF);
    }

    private void handleAsrSystemEvent(String sessionId, WebSocketSession session, String event) {
        if (event == null || event.isBlank()) {
            return;
        }
        switch (event) {
            case "reconnecting" -> {
                asrRecoveringState.put(sessionId, true);
                send(session, Map.of(
                        "type", "control",
                        "action", "asr_reconnecting",
                        "message", "语音识别连接中断，正在自动恢复..."
                ));
            }
            case "recovered" -> {
                if (Boolean.TRUE.equals(asrRecoveringState.get(sessionId))) {
                    send(session, Map.of(
                            "type", "control",
                            "action", "asr_recovered",
                            "message", "语音识别连接已恢复"
                    ));
                }
                asrRecoveringState.put(sessionId, false);
            }
            case "failed" -> send(session, Map.of(
                    "type", "control",
                    "action", "asr_reconnect_required",
                    "message", "语音识别恢复失败，请结束后重新进入会话"
            ));
            default -> log.debug("Ignore ASR system event: {}", event);
        }
    }

    private void sendEvaluationStatusControl(WebSocketSession session, AsyncTaskStatus status, String error) {
        if (status == null) {
            return;
        }
        switch (status) {
            case PENDING -> send(session, Map.of(
                    "type", "control",
                    "action", "evaluation_pending",
                    "message", "评估任务已提交，等待处理"
            ));
            case PROCESSING -> send(session, Map.of(
                    "type", "control",
                    "action", "evaluation_processing",
                    "message", "评估进行中，请稍候"
            ));
            case COMPLETED -> send(session, Map.of(
                    "type", "control",
                    "action", "evaluation_completed",
                    "message", "评估已完成，可查看报告"
            ));
            case FAILED -> send(session, Map.of(
                    "type", "control",
                    "action", "evaluation_failed",
                    "message", error == null || error.isBlank() ? "评估失败，请重试" : error
            ));
            default -> {
            }
        }
    }

    private void touchActivity(String sessionId) {
        lastActivityTime.put(sessionId, System.currentTimeMillis());
        pauseWarningSent.put(sessionId, false);
    }

    private void checkPauseTimeout() {
        long now = System.currentTimeMillis();
        for (Map.Entry<String, Long> entry : lastActivityTime.entrySet()) {
            String sessionId = entry.getKey();
            long elapsed = now - entry.getValue();
            // 先处理超时再处理预警，避免同一轮同时发出 warning 与 timeout 两种控制消息。
            if (elapsed >= PAUSE_TIMEOUT_MS) {
                handlePauseTimeout(sessionId);
                continue;
            }
            if (elapsed >= WARNING_TIME_MS && !Boolean.TRUE.equals(pauseWarningSent.get(sessionId))) {
                sendPauseWarning(sessionId);
                pauseWarningSent.put(sessionId, true);
            }
        }
    }

    private void sendPauseWarning(String sessionId) {
        WebSocketSession session = sessions.get(sessionId);
        if (session == null || !session.isOpen()) {
            return;
        }
        send(session, Map.of(
                "type", "control",
                "action", "pause_timeout_warning",
                "message", "会话将在30秒后自动暂停，请继续作答或提交"
        ));
    }

    private void handlePauseTimeout(String sessionId) {
        WebSocketSession session = sessions.get(sessionId);
        Long sessionIdLong = parseSessionId(sessionId);
        try {
            if (session != null && session.isOpen()) {
                send(session, Map.of(
                        "type", "control",
                        "action", "pause_timeout",
                        "message", "会话已因超时暂停，可稍后恢复"
                ));
            }
            if (sessionIdLong != null) {
                interviewService.pauseSessionBySystem(sessionIdLong, "timeout");
            }
            if (session != null && session.isOpen()) {
                session.close(CloseStatus.GOING_AWAY);
            }
        } catch (Exception e) {
            log.warn("pause timeout处理失败, sessionId={}, error={}", sessionId, e.getMessage());
        } finally {
            // 统一在 finally 做资源回收，确保异常路径也不会残留会话状态与ASR连接。
            sessions.remove(sessionId);
            asrRecoveringState.remove(sessionId);
            lastActivityTime.remove(sessionId);
            pauseWarningSent.remove(sessionId);
            asrService.stopTranscription(sessionId);
            if (sessionIdLong != null) {
                interviewService.unregisterEvaluationStatusListener(sessionIdLong);
            }
        }
    }
}

