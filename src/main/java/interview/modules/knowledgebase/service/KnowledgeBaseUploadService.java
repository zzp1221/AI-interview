package interview.modules.knowledgebase.service;

import interview.common.exception.BusinessException;
import interview.common.exception.ErrorCode;
import interview.infrastructure.file.FileHashService;
import interview.infrastructure.file.FileStorageService;
import interview.infrastructure.file.FileValidationService;
import interview.modules.knowledgebase.listener.VectorizeStreamProducer;
import interview.modules.knowledgebase.model.KnowledgeBaseEntity;
import interview.modules.knowledgebase.model.VectorStatus;
import interview.modules.knowledgebase.repository.KnowledgeBaseRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.util.Map;
import java.util.Optional;

/**
 * 知识库上传服务
 * 处理知识库上传、解析的业务逻辑
 * 向量化改为异步处理，通过 Redis Stream 实现
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class KnowledgeBaseUploadService {

    private final KnowledgeBaseParseService parseService;
    private final KnowledgeBasePersistenceService persistenceService;
    private final FileStorageService storageService;
    private final KnowledgeBaseRepository knowledgeBaseRepository;
    private final FileValidationService fileValidationService;
    private final FileHashService fileHashService;
    private final VectorizeStreamProducer vectorizeStreamProducer;

    private static final long MAX_FILE_SIZE = 50 * 1024 * 1024; // 50MB

    /**
     * 上传知识库文件
     *
     * @param file 知识库文件
     * @param name 知识库名称（可选，如果为空则从文件名提取）
     * @param category 分类（可选）
     * @return 上传结果和存储信息（包含duplicate字段，表示是否为重复上传）
     */
    public Map<String, Object> uploadKnowledgeBase(MultipartFile file, String name, String category) {
        throw new BusinessException(ErrorCode.UNAUTHORIZED, "缺少用户上下文");
    }

    public Map<String, Object> uploadKnowledgeBase(MultipartFile file, String name, String category, Long userId) {
        // 1. 验证文件
        fileValidationService.validateFile(file, MAX_FILE_SIZE, "知识库");

        String fileName = file.getOriginalFilename();
        log.info("收到知识库上传请求: {}, 大小: {} bytes, category: {}", fileName, file.getSize(), category);

        // 2. 验证文件类型
        String contentType = parseService.detectContentType(file);
        validateContentType(contentType, fileName);

        // 3. 检查知识库是否已存在（去重）
        String fileHash = fileHashService.calculateHash(file);
        Optional<KnowledgeBaseEntity> existingKb = knowledgeBaseRepository.findByUserIdAndFileHash(userId, fileHash);
        if (existingKb.isPresent()) {
            log.info("检测到重复知识库: hash={}", fileHash);
            return persistenceService.handleDuplicateKnowledgeBase(existingKb.get());
        }

        // 4. 解析知识库文本（用于向量化）
        String content = parseService.parseContent(file);
        if (content == null || content.trim().isEmpty()) {
            throw new BusinessException(ErrorCode.INTERNAL_ERROR, "无法从文件中提取文本内容，请确保文件格式正确");
        }

        String fileKey = storageService.uploadKnowledgeBase(file);
        String fileUrl = storageService.getFileUrl(fileKey);
        log.info("知识库已存储到RustFS: {}", fileKey);

        KnowledgeBaseEntity savedKb;
        try {
            savedKb = persistenceService.saveKnowledgeBase(file, name, category, fileKey, fileUrl, fileHash, userId);
        } catch (RuntimeException error) {
            compensateOrphanFile(fileKey);
            if (error instanceof DataIntegrityViolationException) {
                Optional<KnowledgeBaseEntity> duplicate = knowledgeBaseRepository.findByUserIdAndFileHash(userId, fileHash);
                if (duplicate.isPresent()) {
                    return persistenceService.handleDuplicateKnowledgeBase(duplicate.get());
                }
            }
            throw error;
        }

        boolean queued = vectorizeStreamProducer.sendVectorizeTask(savedKb.getId());
        log.info("知识库上传完成: kbId={}, vectorTaskQueued={}", savedKb.getId(), queued);

        return Map.of(
                "knowledgeBase", Map.of(
                        "id", savedKb.getId(),
                        "name", savedKb.getName(),
                        "category", savedKb.getCategory() != null ? savedKb.getCategory() : "",
                        "fileSize", savedKb.getFileSize(),
                        "contentLength", content.length(),
                        "vectorStatus", queued ? VectorStatus.PENDING.name() : VectorStatus.FAILED.name()
                ),
                "storage", Map.of(
                        "fileKey", fileKey,
                        "fileUrl", fileUrl
                ),
                "duplicate", false
        );
    }

    private void compensateOrphanFile(String fileKey) {
        try {
            storageService.deleteKnowledgeBase(fileKey);
        } catch (RuntimeException error) {
            log.error("数据库保存失败后清理知识库原文件失败: fileKey={}, errorType={}", fileKey, error.getClass().getSimpleName());
        }
    }

    /**
     * 验证文件类型
     */
    private void validateContentType(String contentType, String fileName) {
        fileValidationService.validateContentType(
                contentType,
                fileName,
                fileValidationService::isKnowledgeBaseMimeType,
                fileValidationService::isMarkdownExtension,
                "不支持的文件类型: " + contentType + "，支持的类型：PDF、DOCX、DOC、TXT、MD等"
        );
    }

    /**
     * 重新向量化知识库（手动重试）
     * 向 Redis 投递知识库 ID，由消费者从对象存储读取原文件。
     *
     * @param kbId 知识库ID
     */
    public void revectorize(Long userId, Long kbId) {
        persistenceService.updateVectorStatusToPending(userId, kbId);
        if (!vectorizeStreamProducer.sendVectorizeTask(kbId)) {
            throw new BusinessException(ErrorCode.KNOWLEDGE_BASE_VECTORIZATION_FAILED, "任务投递失败，请稍后重试");
        }
        log.info("重新向量化任务已发送: kbId={}", kbId);
    }
}


