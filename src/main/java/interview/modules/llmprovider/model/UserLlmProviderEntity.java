package interview.modules.llmprovider.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;

import java.time.LocalDateTime;

@Entity
@Table(name = "user_llm_providers",
    uniqueConstraints = @UniqueConstraint(name = "uk_user_llm_provider", columnNames = {"user_id", "provider_id"}),
    indexes = @Index(name = "idx_user_llm_provider_user", columnList = "user_id"))
public class UserLlmProviderEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "user_id", nullable = false)
    private Long userId;

    @Column(name = "provider_id", nullable = false, length = 32)
    private String providerId;

    @Column(nullable = false, length = 128)
    private String model;

    @Column(name = "api_key_nonce", nullable = false, length = 24)
    private String apiKeyNonce;

    @Column(name = "api_key_ciphertext", nullable = false, length = 2048)
    private String apiKeyCiphertext;

    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt;

    protected UserLlmProviderEntity() {}

    public UserLlmProviderEntity(Long userId, String providerId, String model,
                                 String apiKeyNonce, String apiKeyCiphertext) {
        this.userId = userId;
        this.providerId = providerId;
        this.model = model;
        this.apiKeyNonce = apiKeyNonce;
        this.apiKeyCiphertext = apiKeyCiphertext;
        this.updatedAt = LocalDateTime.now();
    }

    public void update(String model, String apiKeyNonce, String apiKeyCiphertext) {
        this.model = model;
        if (apiKeyNonce != null) {
            this.apiKeyNonce = apiKeyNonce;
            this.apiKeyCiphertext = apiKeyCiphertext;
        }
        this.updatedAt = LocalDateTime.now();
    }

    public Long getUserId() { return userId; }
    public String getProviderId() { return providerId; }
    public String getModel() { return model; }
    public String getApiKeyNonce() { return apiKeyNonce; }
    public String getApiKeyCiphertext() { return apiKeyCiphertext; }
}
