package interview.modules.llmprovider.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.LocalDateTime;

@Entity
@Table(name = "user_llm_settings")
public class UserLlmSettingsEntity {

    public static final String ENVIRONMENT_PROVIDER = "environment";

    @Id
    @Column(name = "user_id")
    private Long userId;

    @Column(name = "default_provider_id", nullable = false, length = 32)
    private String defaultProviderId;

    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt;

    protected UserLlmSettingsEntity() {}

    public UserLlmSettingsEntity(Long userId, String defaultProviderId) {
        this.userId = userId;
        this.defaultProviderId = defaultProviderId;
        this.updatedAt = LocalDateTime.now();
    }

    public String getDefaultProviderId() { return defaultProviderId; }

    public void setDefaultProviderId(String defaultProviderId) {
        this.defaultProviderId = defaultProviderId;
        this.updatedAt = LocalDateTime.now();
    }
}
