package interview.modules.resume.service;

import interview.common.config.AppConfigProperties;
import interview.common.exception.BusinessException;
import interview.common.exception.ErrorCode;
import interview.common.model.AsyncTaskStatus;
import interview.common.security.CurrentUserProvider;
import interview.infrastructure.file.FileStorageService;
import interview.infrastructure.file.FileValidationService;
import interview.modules.interview.model.ResumeAnalysisResponse;
import interview.modules.resume.listener.AnalyzeStreamProducer;
import interview.modules.resume.model.ResumeEntity;
import interview.modules.resume.repository.ResumeRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.time.LocalDateTime;
import java.util.Map;
import java.util.Optional;


@Slf4j
@Service
@RequiredArgsConstructor
public class ResumeUploadService {

    private final ResumeParseService parseService;
    private final FileStorageService storageService;
    private final ResumePersistenceService persistenceService;
    private final AppConfigProperties appConfig;
    private final FileValidationService fileValidationService;
    private final AnalyzeStreamProducer analyzeStreamProducer;
    private final ResumeRepository resumeRepository;
    private final CurrentUserProvider currentUserProvider;

    private static final long MAX_FILE_SIZE = 10 * 1024 * 1024; // 10MB

    /**
     * 上传并分析简历（异步）
     *
     * @param file 简历文件
     * @return 上传结果（分析将异步进行）
     */
    public Map<String, Object> uploadAndAnalyze(MultipartFile file) {
        // 1. 验证文件
        fileValidationService.validateFile(file, MAX_FILE_SIZE, "简历");

        String fileName = file.getOriginalFilename();
        log.info("收到简历上传请求: {}, 大小: {} bytes", fileName, file.getSize());

        // 2. 验证文件类型
        String contentType = parseService.detectContentType(file);
        validateContentType(contentType);

        // 3. 检查简历是否已存在（去重）
        Optional<ResumeEntity> existingResume = persistenceService.findExistingResume(file);
        if (existingResume.isPresent()) {
            return handleDuplicateResume(existingResume.get());
        }

        // 4. 解析简历文本
        String resumeText = parseService.parseResume(file);
        if (resumeText == null || resumeText.trim().isEmpty()) {
            throw new BusinessException(ErrorCode.RESUME_PARSE_FAILED, "无法从文件中提取文本内容，请确保文件不是扫描版PDF");
        }

        // 5. 保存简历到RustFS
        String fileKey = storageService.uploadResume(file);
        String fileUrl = storageService.getFileUrl(fileKey);
        log.info("简历已存储到RustFS: {}", fileKey);

        // 6. 保存简历到数据库（状态为 PENDING）
        ResumeEntity savedResume;
        try {
            savedResume = persistenceService.saveResume(file, resumeText, fileKey, fileUrl);
        } catch (RuntimeException saveError) {
            try {
                storageService.deleteResume(fileKey);
            } catch (RuntimeException cleanupError) {
                log.warn("清理未入库的简历文件失败: fileKey={}", fileKey, cleanupError);
            }
            throw saveError;
        }

        // 7. 发送分析任务到 Redis Stream（异步处理）
        boolean enqueueAccepted = analyzeStreamProducer.sendAnalyzeTask(savedResume.getId());
        log.info("简历上传完成: {}, resumeId={}, enqueueAccepted={}", fileName, savedResume.getId(), enqueueAccepted);

        // 8. 返回结果（状态为 PENDING，前端可轮询获取最新状态）
        return Map.of(
                "resume", Map.of(
                        "id", savedResume.getId(),
                        "filename", savedResume.getOriginalFilename(),
                        "analyzeStatus", enqueueAccepted ? AsyncTaskStatus.PENDING.name() : AsyncTaskStatus.FAILED.name()
                ),
                "storage", Map.of(
                        "fileKey", fileKey,
                        "fileUrl", fileUrl,
                        "resumeId", savedResume.getId()
                ),
                "duplicate", false,
                "enqueueAccepted", enqueueAccepted,
                "message", enqueueAccepted ? "" : "简历已保存，但分析任务投递失败，请稍后重试"
        );
    }

    /**
     * 验证文件类型
     */
    private void validateContentType(String contentType) {
        fileValidationService.validateContentTypeByList(
                contentType,
                appConfig.getAllowedTypes(),
                "不支持的文件类型: " + contentType
        );
    }

    /**
     * 处理重复简历
     */
    private Map<String, Object> handleDuplicateResume(ResumeEntity resume) {
        log.info("检测到重复简历，返回历史分析结果: resumeId={}", resume.getId());

        // 获取历史分析结果
        Optional<ResumeAnalysisResponse> analysisOpt = persistenceService.getLatestAnalysisAsDTO(resume.getId());

        // 已有分析结果，直接返回
        // 没有分析结果（可能之前分析失败），返回当前状态
        return analysisOpt.map(resumeAnalysisResponse -> Map.of(
                "analysis", resumeAnalysisResponse,
                "storage", Map.of(
                        "fileKey", resume.getStorageKey() != null ? resume.getStorageKey() : "",
                        "fileUrl", resume.getStorageUrl() != null ? resume.getStorageUrl() : "",
                        "resumeId", resume.getId()
                ),
                "duplicate", true
        )).orElseGet(() -> Map.of(
                "resume", Map.of(
                        "id", resume.getId(),
                        "filename", resume.getOriginalFilename(),
                        "analyzeStatus", resume.getAnalyzeStatus() != null ? resume.getAnalyzeStatus().name() : AsyncTaskStatus.PENDING.name()
                ),
                "storage", Map.of(
                        "fileKey", resume.getStorageKey() != null ? resume.getStorageKey() : "",
                        "fileUrl", resume.getStorageUrl() != null ? resume.getStorageUrl() : "",
                        "resumeId", resume.getId()
                ),
                "duplicate", true
        ));
    }

    public void reanalyze(Long resumeId) {
        Long userId = currentUserProvider.getRequiredUserId();
        if (resumeRepository.prepareReanalysis(resumeId, userId, AsyncTaskStatus.PENDING,
                AsyncTaskStatus.PROCESSING, LocalDateTime.now()) == 0) {
            resumeRepository.findByIdAndUserId(resumeId, userId)
                    .orElseThrow(() -> new BusinessException(ErrorCode.RESUME_NOT_FOUND));
            return;
        }
        if (!analyzeStreamProducer.sendAnalyzeTask(resumeId)) {
            throw new BusinessException(ErrorCode.RESUME_ANALYSIS_FAILED, "分析任务投递失败，请稍后重试");
        }
    }
}
