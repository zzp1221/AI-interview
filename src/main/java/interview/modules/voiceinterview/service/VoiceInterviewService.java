package interview.modules.voiceinterview.service;

import interview.common.exception.BusinessException;
import interview.common.exception.ErrorCode;
import interview.common.model.AsyncTaskStatus;
import interview.modules.interview.skill.InterviewSkillService;
import interview.modules.resume.repository.ResumeRepository;
import interview.modules.voiceinterview.listener.VoiceEvaluateStreamProducer;
import interview.modules.voiceinterview.dto.CreateSessionRequest;
import interview.modules.voiceinterview.dto.SessionMetaDTO;
import interview.modules.voiceinterview.dto.SessionResponseDTO;
import interview.modules.voiceinterview.dto.VoiceEvaluationDetailDTO;
import interview.modules.voiceinterview.dto.VoiceEvaluationStatusDTO;
import interview.modules.voiceinterview.dto.VoiceInterviewMessageDTO;
import interview.modules.voiceinterview.model.VoiceInterviewMessageEntity;
import interview.modules.voiceinterview.model.VoiceInterviewSessionEntity;
import interview.modules.voiceinterview.model.VoiceInterviewSessionStatus;
import interview.modules.llmprovider.service.UserLlmChatClientRegistry;
import interview.modules.voiceinterview.repository.VoiceInterviewEvaluationRepository;
import interview.modules.voiceinterview.repository.VoiceInterviewMessageRepository;
import interview.modules.voiceinterview.repository.VoiceInterviewSessionRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiConsumer;

@Service
@RequiredArgsConstructor
public class VoiceInterviewService {

    private final VoiceInterviewSessionRepository sessionRepository;
    private final VoiceInterviewMessageRepository messageRepository;
    private final VoiceInterviewEvaluationRepository evaluationRepository;
    private final VoiceInterviewEvaluationService evaluationService;
    private final VoiceEvaluateStreamProducer evaluateStreamProducer;
    private final UserLlmChatClientRegistry llmChatClientRegistry;
    private final InterviewSkillService skillService;
    private final ResumeRepository resumeRepository;
    private final Set<Long> evaluatingSessions = ConcurrentHashMap.newKeySet(); // queued + processing
    private final Map<Long, BiConsumer<AsyncTaskStatus, String>> evaluationStatusListeners = new ConcurrentHashMap<>();

    @Transactional
    public SessionResponseDTO createSession(Long userId, CreateSessionRequest request) {
        VoiceInterviewSessionEntity session = new VoiceInterviewSessionEntity();
        String skillId = request.skillId() == null || request.skillId().isBlank() ? "java-backend" : request.skillId();
        var skill = skillService.getSkill(skillId);
        if (request.resumeId() != null && resumeRepository.findByIdAndUserId(request.resumeId(), userId).isEmpty()) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "简历不存在");
        }
        session.setUserId(userId);
        session.setSkillId(skillId);
        session.setRoleType(skill.name());
        session.setDifficulty(request.difficulty() == null ? "mid" : request.difficulty());
        session.setResumeId(request.resumeId());
        UserLlmChatClientRegistry.ProviderSelection providerSelection =
            llmChatClientRegistry.resolveProviderSelection(userId, request.llmProvider());
        session.setLlmProvider(providerSelection.providerId());
        session.setLlmModel(providerSelection.model());
        session.setPlannedDuration(request.plannedDuration() == null ? 20 : request.plannedDuration());
        session.setStatus(VoiceInterviewSessionStatus.IN_PROGRESS);
        session.setCurrentPhase(determineFirstPhase(request));
        VoiceInterviewSessionEntity saved = sessionRepository.save(session);
        return toSessionResponse(saved);
    }

    public SessionResponseDTO getSessionDTO(Long userId, Long sessionId) {
        return toSessionResponse(getByIdAndUserOrThrow(userId, sessionId));
    }

    public List<SessionMetaDTO> getAllSessions(Long userId, String status) {
        List<VoiceInterviewSessionEntity> sessions;
        if (status != null && !status.isBlank()) {
            VoiceInterviewSessionStatus s = VoiceInterviewSessionStatus.valueOf(status.toUpperCase());
            sessions = sessionRepository.findByUserIdAndStatusOrderByUpdatedAtDesc(userId, s);
        } else {
            sessions = sessionRepository.findByUserIdOrderByUpdatedAtDesc(userId);
        }
        return sessions.stream()
                .map(s -> new SessionMetaDTO(
                        s.getId(),
                        s.getRoleType(),
                        s.getStatus().name(),
                        s.getCurrentPhase().name(),
                        s.getCreatedAt(),
                        s.getUpdatedAt(),
                        s.getActualDuration(),
                        messageRepository.countBySessionId(s.getId()),
                        s.getEvaluateStatus() == null ? null : s.getEvaluateStatus().name(),
                        s.getEvaluateError()
                ))
                .toList();
    }

    public List<VoiceInterviewMessageDTO> getConversationHistoryDTO(Long userId, Long sessionId) {
        getByIdAndUserOrThrow(userId, sessionId);
        return messageRepository.findBySessionIdOrderBySequenceNumAsc(sessionId).stream()
                .map(m -> new VoiceInterviewMessageDTO(
                        m.getId(),
                        m.getSessionId(),
                        m.getMessageType(),
                        m.getPhase(),
                        m.getUserRecognizedText(),
                        m.getAiGeneratedText(),
                        m.getTimestamp(),
                        m.getSequenceNum()
                )).toList();
    }

    @Transactional
    public void saveMessage(Long sessionId, String userText, String aiText) {
        VoiceInterviewSessionEntity session = sessionRepository.findById(sessionId)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "会话不存在"));
        if (session.getStatus() != VoiceInterviewSessionStatus.IN_PROGRESS) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "请继续面试后再提交回答");
        }
        VoiceInterviewMessageEntity msg = new VoiceInterviewMessageEntity();
        msg.setSessionId(sessionId);
        msg.setMessageType("DIALOGUE");
        msg.setPhase(session.getCurrentPhase().name());
        msg.setUserRecognizedText(userText);
        msg.setAiGeneratedText(aiText);
        msg.setSequenceNum((int) messageRepository.countBySessionId(sessionId) + 1);
        messageRepository.save(msg);
    }

    @Transactional
    public void endSession(Long userId, Long sessionId) {
        VoiceInterviewSessionEntity session = getByIdAndUserOrThrow(userId, sessionId);
        if (session.getStatus() == VoiceInterviewSessionStatus.COMPLETED) {
            return;
        }
        completeSession(session);
    }

    @Transactional
    public void pauseSession(Long userId, Long sessionId, String reason) {
        VoiceInterviewSessionEntity session = getByIdAndUserOrThrow(userId, sessionId);
        if (session.getStatus() != VoiceInterviewSessionStatus.IN_PROGRESS) {
            return;
        }
        session.setStatus(VoiceInterviewSessionStatus.PAUSED);
        sessionRepository.save(session);
    }

    @Transactional
    public SessionResponseDTO resumeSession(Long userId, Long sessionId) {
        VoiceInterviewSessionEntity session = getByIdAndUserOrThrow(userId, sessionId);
        if (session.getStatus() == VoiceInterviewSessionStatus.COMPLETED) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "已结束的面试不能继续，请查看评估报告");
        }
        session.setStatus(VoiceInterviewSessionStatus.IN_PROGRESS);
        sessionRepository.save(session);
        return toSessionResponse(session);
    }

    @Transactional
    public void deleteSession(Long userId, Long sessionId) {
        getByIdAndUserOrThrow(userId, sessionId);
        evaluationRepository.findBySessionId(sessionId).ifPresent(evaluationRepository::delete);
        messageRepository.deleteBySessionId(sessionId);
        sessionRepository.deleteById(sessionId);
    }

    @Transactional
    public void triggerEvaluation(Long userId, Long sessionId) {
        VoiceInterviewSessionEntity session = getByIdAndUserOrThrow(userId, sessionId);
        if (session.getStatus() != VoiceInterviewSessionStatus.COMPLETED) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "请结束面试后再生成评估");
        }
        if (session.getEvaluateStatus() == AsyncTaskStatus.COMPLETED
                || session.getEvaluateStatus() == AsyncTaskStatus.PROCESSING) {
            return;
        }
        scheduleEvaluation(session);
    }

    private void scheduleEvaluation(VoiceInterviewSessionEntity session) {
        Long sessionId = session.getId();
        if (!evaluatingSessions.add(sessionId)) {
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                notifyEvaluationStatus(sessionId, AsyncTaskStatus.PENDING, null);
                evaluateStreamProducer.sendEvaluateTask(String.valueOf(sessionId));
            }

            @Override
            public void afterCompletion(int status) {
                if (status != STATUS_COMMITTED) {
                    evaluatingSessions.remove(sessionId);
                }
            }
        });
        session.setEvaluateStatus(AsyncTaskStatus.PENDING);
        session.setEvaluateError(null);
        sessionRepository.save(session);
    }

    public VoiceEvaluationStatusDTO getEvaluationStatus(Long userId, Long sessionId) {
        VoiceInterviewSessionEntity session = getByIdAndUserOrThrow(userId, sessionId);
        VoiceEvaluationDetailDTO detail = null;
        if (session.getEvaluateStatus() == AsyncTaskStatus.COMPLETED) {
            detail = evaluationService.getEvaluation(sessionId);
        }
        return new VoiceEvaluationStatusDTO(
                session.getEvaluateStatus() == null ? null : session.getEvaluateStatus().name(),
                session.getEvaluateError(),
                detail
        );
    }

    public VoiceInterviewSessionEntity getById(Long sessionId) {
        return sessionRepository.findById(sessionId).orElse(null);
    }

    public List<String> getConversationHistoryLines(Long sessionId) {
        var messages = new ArrayList<>(messageRepository.findTop12BySessionIdOrderBySequenceNumDesc(sessionId));
        Collections.reverse(messages);
        return messages.stream()
                .flatMap(msg -> {
                    String user = clipHistoryLine(msg.getUserRecognizedText());
                    String ai = clipHistoryLine(msg.getAiGeneratedText());
                    if (user != null && !user.isBlank() && ai != null && !ai.isBlank()) {
                        return List.of("用户：" + user, "面试官：" + ai).stream();
                    }
                    if (user != null && !user.isBlank()) {
                        return List.of("用户：" + user).stream();
                    }
                    if (ai != null && !ai.isBlank()) {
                        return List.of("面试官：" + ai).stream();
                    }
                    return List.<String>of().stream();
                })
                .toList();
    }

    private String clipHistoryLine(String text) {
        if (text == null || text.length() <= 500) {
            return text;
        }
        return text.substring(text.offsetByCodePoints(text.length(), -Math.min(500, text.codePointCount(0, text.length()))));
    }

    @Transactional
    public void endSessionBySystem(Long sessionId) {
        VoiceInterviewSessionEntity session = sessionRepository.findById(sessionId)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "语音面试会话不存在: " + sessionId));
        if (session.getStatus() == VoiceInterviewSessionStatus.COMPLETED) {
            return;
        }
        completeSession(session);
    }

    private void completeSession(VoiceInterviewSessionEntity session) {
        session.setStatus(VoiceInterviewSessionStatus.COMPLETED);
        session.setCurrentPhase(VoiceInterviewSessionEntity.InterviewPhase.COMPLETED);
        session.setEndTime(LocalDateTime.now());
        session.setActualDuration((int) Duration.between(session.getStartTime(), session.getEndTime()).toSeconds());
        sessionRepository.save(session);
        scheduleEvaluation(session);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void updateEvaluateStatus(Long sessionId, AsyncTaskStatus status, String error) {
        VoiceInterviewSessionEntity session = sessionRepository.findById(sessionId).orElse(null);
        if (session == null || status == null) {
            evaluatingSessions.remove(sessionId);
            return;
        }
        session.setEvaluateStatus(status);
        if (status == AsyncTaskStatus.FAILED) {
            String safeError = (error == null || error.isBlank()) ? "评估失败" : error;
            session.setEvaluateError(safeError.length() > 400 ? safeError.substring(0, 400) : safeError);
        } else {
            session.setEvaluateError(null);
        }
        sessionRepository.save(session);
        notifyEvaluationStatus(sessionId, status, session.getEvaluateError());
        if (status == AsyncTaskStatus.COMPLETED || status == AsyncTaskStatus.FAILED) {
            evaluatingSessions.remove(sessionId);
        }
    }

    @Transactional
    public void startPhase(Long sessionId, String phaseStr) {
        VoiceInterviewSessionEntity session = sessionRepository.findById(sessionId)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "语音面试会话不存在: " + sessionId));
        VoiceInterviewSessionEntity.InterviewPhase phase;
        try {
            phase = VoiceInterviewSessionEntity.InterviewPhase.valueOf(phaseStr.toUpperCase());
        } catch (Exception e) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "不支持的阶段: " + phaseStr);
        }
        if (phase == VoiceInterviewSessionEntity.InterviewPhase.COMPLETED) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "无法手动切换到COMPLETED阶段");
        }
        session.setCurrentPhase(phase);
        sessionRepository.save(session);
    }

    @Transactional
    public void pauseSessionBySystem(Long sessionId, String reason) {
        VoiceInterviewSessionEntity session = sessionRepository.findById(sessionId)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "语音面试会话不存在: " + sessionId));
        if (session.getStatus() != VoiceInterviewSessionStatus.IN_PROGRESS) {
            return;
        }
        session.setStatus(VoiceInterviewSessionStatus.PAUSED);
        sessionRepository.save(session);
    }

    public void registerEvaluationStatusListener(Long sessionId, BiConsumer<AsyncTaskStatus, String> listener) {
        if (sessionId == null || listener == null) {
            return;
        }
        evaluationStatusListeners.put(sessionId, listener);
    }

    public void unregisterEvaluationStatusListener(Long sessionId) {
        if (sessionId == null) {
            return;
        }
        evaluationStatusListeners.remove(sessionId);
    }

    private void notifyEvaluationStatus(Long sessionId, AsyncTaskStatus status, String error) {
        BiConsumer<AsyncTaskStatus, String> listener = evaluationStatusListeners.get(sessionId);
        if (listener == null || status == null) {
            return;
        }
        try {
            listener.accept(status, error);
        } catch (Exception ignore) {
        }
    }

    private VoiceInterviewSessionEntity getByIdAndUserOrThrow(Long userId, Long sessionId) {
        return sessionRepository.findByIdAndUserId(sessionId, userId)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "语音面试会话不存在: " + sessionId));
    }

    private SessionResponseDTO toSessionResponse(VoiceInterviewSessionEntity session) {
        return new SessionResponseDTO(
                session.getId(),
                session.getRoleType(),
                session.getCurrentPhase().name(),
                session.getStatus().name(),
                session.getStartTime(),
                session.getPlannedDuration(),
                "/ws/voice-interview/" + session.getId()
        );
    }

    private VoiceInterviewSessionEntity.InterviewPhase determineFirstPhase(CreateSessionRequest request) {
        if (Boolean.TRUE.equals(request.introEnabled())) return VoiceInterviewSessionEntity.InterviewPhase.INTRO;
        if (Boolean.TRUE.equals(request.techEnabled()) || request.techEnabled() == null) return VoiceInterviewSessionEntity.InterviewPhase.TECH;
        if (Boolean.TRUE.equals(request.projectEnabled())) return VoiceInterviewSessionEntity.InterviewPhase.PROJECT;
        if (Boolean.TRUE.equals(request.hrEnabled())) return VoiceInterviewSessionEntity.InterviewPhase.HR;
        return VoiceInterviewSessionEntity.InterviewPhase.TECH;
    }
}

