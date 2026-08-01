package interview.modules.llmprovider.service;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ProviderApiKeyEncryptionServiceTest {

    @Test
    void encryptsAndDecryptsWithConfiguredKey() {
        ProviderApiKeyEncryptionService service = new ProviderApiKeyEncryptionService("test-encryption-key");
        var encrypted = service.encrypt("secret-api-key");

        assertThat(encrypted.ciphertext()).doesNotContain("secret-api-key");
        assertThat(service.decrypt(encrypted.nonce(), encrypted.ciphertext())).isEqualTo("secret-api-key");
    }

    @Test
    void refusesToStoreKeysWithoutEncryptionKey() {
        ProviderApiKeyEncryptionService service = new ProviderApiKeyEncryptionService("");

        assertThatThrownBy(() -> service.encrypt("secret-api-key"))
            .hasMessageContaining("APP_AI_PROVIDER_ENCRYPTION_KEY");
    }
}
