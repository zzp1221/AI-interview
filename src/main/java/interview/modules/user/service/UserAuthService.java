package interview.modules.user.service;

import interview.common.exception.BusinessException;
import interview.common.exception.ErrorCode;
import interview.infrastructure.mapper.KnowledgeBaseMapper;
import interview.modules.knowledgebase.model.KnowledgeBaseListItemDTO;
import interview.modules.knowledgebase.repository.KnowledgeBaseRepository;
import interview.modules.user.model.UserAuthDTO.AuthResponse;
import interview.modules.user.model.UserAuthDTO.LoginRequest;
import interview.modules.user.model.UserAuthDTO.RegisterRequest;
import interview.modules.user.model.UserAuthDTO.UserInfoDTO;
import interview.modules.user.model.UserEntity;
import interview.modules.user.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.List;
import java.util.Objects;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;

@Slf4j
@Service
@RequiredArgsConstructor
public class UserAuthService {

    private static final String HASH_SPLITTER = ":";
    private static final int SALT_BYTES = 16;
    private static final int PASSWORD_HASH_ITERATIONS = 210_000;
    private static final int PASSWORD_HASH_BITS = 256;
    private static final String PASSWORD_HASH_PREFIX = "pbkdf2-sha256";

    private final UserRepository userRepository;
    private final KnowledgeBaseRepository knowledgeBaseRepository;
    private final KnowledgeBaseMapper knowledgeBaseMapper;
    private final SecureRandom secureRandom = new SecureRandom();

    @Transactional
    public AuthResponse register(RegisterRequest request) {
        String username = normalizeUsername(request.username());
        String password = request.password();
        if (userRepository.existsByUsername(username)) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "用户名已存在");
        }

        UserEntity entity = new UserEntity();
        entity.setUsername(username);
        entity.setPasswordHash(hashPassword(password));
        UserEntity saved = userRepository.save(entity);
        log.info("用户注册成功: userId={}, username={}", saved.getId(), saved.getUsername());
        return buildAuthResponse(saved);
    }

    @Transactional
    public AuthResponse login(LoginRequest request) {
        String username = normalizeUsername(request.username());
        UserEntity user = userRepository.findByUsername(username)
                .orElseThrow(() -> new BusinessException(ErrorCode.UNAUTHORIZED, "用户名或密码错误"));
        if (!verifyPassword(request.password(), user.getPasswordHash())) {
            throw new BusinessException(ErrorCode.UNAUTHORIZED, "用户名或密码错误");
        }
        if (isLegacyHash(user.getPasswordHash())) {
            user.setPasswordHash(hashPassword(request.password()));
            userRepository.save(user);
        }
        log.info("用户登录成功: userId={}, username={}", user.getId(), user.getUsername());
        return buildAuthResponse(user);
    }

    private AuthResponse buildAuthResponse(UserEntity user) {
        List<KnowledgeBaseListItemDTO> knowledgeBases = knowledgeBaseMapper.toListItemDTOList(
                knowledgeBaseRepository.findByUserIdOrderByUploadedAtDesc(user.getId())
        );
        return new AuthResponse(
                new UserInfoDTO(user.getId(), user.getUsername()),
                knowledgeBases
        );
    }

    private String hashPassword(String rawPassword) {
        byte[] salt = new byte[SALT_BYTES];
        secureRandom.nextBytes(salt);
        byte[] digest = derivePasswordHash(salt, rawPassword, PASSWORD_HASH_ITERATIONS);
        return String.join(HASH_SPLITTER,
                PASSWORD_HASH_PREFIX,
                String.valueOf(PASSWORD_HASH_ITERATIONS),
                Base64.getEncoder().encodeToString(salt),
                Base64.getEncoder().encodeToString(digest));
    }

    private boolean verifyPassword(String rawPassword, String storedHash) {
        if (storedHash == null || storedHash.isBlank()) {
            return false;
        }
        try {
            if (isLegacyHash(storedHash)) {
                String[] parts = storedHash.split(HASH_SPLITTER);
                if (parts.length != 2) {
                    return false;
                }
                byte[] salt = Base64.getDecoder().decode(parts[0]);
                byte[] expectedDigest = Base64.getDecoder().decode(parts[1]);
                return MessageDigest.isEqual(digestLegacyPassword(salt, rawPassword), expectedDigest);
            }

            String[] parts = storedHash.split(HASH_SPLITTER, -1);
            if (parts.length != 4 || !PASSWORD_HASH_PREFIX.equals(parts[0])) {
                return false;
            }
            int iterations = Integer.parseInt(parts[1]);
            if (iterations < 1 || iterations > 1_000_000) {
                return false;
            }
            byte[] salt = Base64.getDecoder().decode(parts[2]);
            byte[] expectedDigest = Base64.getDecoder().decode(parts[3]);
            return MessageDigest.isEqual(
                    derivePasswordHash(salt, rawPassword, iterations), expectedDigest);
        } catch (IllegalArgumentException | ArithmeticException e) {
            return false;
        }
    }

    private boolean isLegacyHash(String storedHash) {
        return !storedHash.startsWith(PASSWORD_HASH_PREFIX + HASH_SPLITTER);
    }

    private byte[] derivePasswordHash(byte[] salt, String rawPassword, int iterations) {
        PBEKeySpec spec = new PBEKeySpec(rawPassword.toCharArray(), salt, iterations, PASSWORD_HASH_BITS);
        try {
            return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).getEncoded();
        } catch (Exception e) {
            throw new BusinessException(ErrorCode.INTERNAL_ERROR, "密码处理失败");
        } finally {
            spec.clearPassword();
        }
    }

    private byte[] digestLegacyPassword(byte[] salt, String rawPassword) {
        try {
            MessageDigest messageDigest = MessageDigest.getInstance("SHA-256");
            messageDigest.update(salt);
            messageDigest.update(rawPassword.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            return messageDigest.digest();
        } catch (Exception e) {
            throw new BusinessException(ErrorCode.INTERNAL_ERROR, "密码处理失败");
        }
    }

    private String normalizeUsername(String username) {
        String normalized = Objects.requireNonNullElse(username, "").trim();
        if (normalized.isEmpty()) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "用户名不能为空");
        }
        return normalized;
    }
}
