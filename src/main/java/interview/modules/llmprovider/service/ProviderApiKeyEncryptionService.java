package interview.modules.llmprovider.service;

import interview.common.exception.BusinessException;
import interview.common.exception.ErrorCode;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;

@Service
public class ProviderApiKeyEncryptionService {

    private static final int NONCE_SIZE = 12;
    private static final int TAG_SIZE_BITS = 128;
    private static final String CIPHER = "AES/GCM/NoPadding";

    private final String configuredKey;
    private final SecureRandom secureRandom = new SecureRandom();

    public ProviderApiKeyEncryptionService(@Value("${APP_AI_PROVIDER_ENCRYPTION_KEY:}") String configuredKey) {
        this.configuredKey = configuredKey;
    }

    public EncryptedKey encrypt(String apiKey) {
        try {
            byte[] nonce = new byte[NONCE_SIZE];
            secureRandom.nextBytes(nonce);
            Cipher cipher = Cipher.getInstance(CIPHER);
            cipher.init(Cipher.ENCRYPT_MODE, resolveSecretKey(), new GCMParameterSpec(TAG_SIZE_BITS, nonce));
            byte[] encrypted = cipher.doFinal(apiKey.getBytes(StandardCharsets.UTF_8));
            return new EncryptedKey(Base64.getEncoder().encodeToString(nonce),
                Base64.getEncoder().encodeToString(encrypted));
        } catch (BusinessException e) {
            throw e;
        } catch (Exception e) {
            throw new BusinessException(ErrorCode.INTERNAL_ERROR, "加密模型服务密钥失败");
        }
    }

    public boolean isConfigured() {
        return configuredKey != null && !configuredKey.isBlank();
    }

    public String decrypt(String nonce, String encryptedKey) {
        try {
            Cipher cipher = Cipher.getInstance(CIPHER);
            cipher.init(Cipher.DECRYPT_MODE, resolveSecretKey(),
                new GCMParameterSpec(TAG_SIZE_BITS, Base64.getDecoder().decode(nonce)));
            return new String(cipher.doFinal(Base64.getDecoder().decode(encryptedKey)), StandardCharsets.UTF_8);
        } catch (BusinessException e) {
            throw e;
        } catch (Exception e) {
            throw new BusinessException(ErrorCode.INTERNAL_ERROR,
                "读取模型服务密钥失败，请检查 APP_AI_PROVIDER_ENCRYPTION_KEY");
        }
    }

    private SecretKeySpec resolveSecretKey() {
        if (configuredKey == null || configuredKey.isBlank()) {
            throw new BusinessException(ErrorCode.BAD_REQUEST,
                "请先配置 APP_AI_PROVIDER_ENCRYPTION_KEY，再保存个人模型服务密钥");
        }
        try {
            byte[] decoded = Base64.getDecoder().decode(configuredKey.trim());
            if (decoded.length == 32) {
                return new SecretKeySpec(decoded, "AES");
            }
        } catch (IllegalArgumentException ignored) {
            // Human-readable environment secrets are reduced to a fixed AES-256 key.
        }
        try {
            byte[] key = MessageDigest.getInstance("SHA-256")
                .digest(configuredKey.trim().getBytes(StandardCharsets.UTF_8));
            return new SecretKeySpec(key, "AES");
        } catch (Exception e) {
            throw new BusinessException(ErrorCode.INTERNAL_ERROR, "初始化模型服务密钥加密失败");
        }
    }

    public record EncryptedKey(String nonce, String ciphertext) {
    }
}
