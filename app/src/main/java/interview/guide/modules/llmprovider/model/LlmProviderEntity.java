package interview.guide.modules.llmprovider.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;

import java.time.LocalDateTime;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * LLM Provider 配置，对应表 {@code llm_provider_config}。
 *
 * <p>运行期以本表为准，查不到才回落到 yml 的 {@code app.ai.providers}。API Key 只存密文。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Entity
@Table(name = "llm_provider_config")
public class LlmProviderEntity {

    /**
     * 主键，同时用作 yml 键、接口 providerId 和 {@code PROVIDER_<ID>_API_KEY}。
     */
    @Id
    @Column(length = 64)
    private String id;

    /**
     * OpenAI 兼容根地址；缺版本号时自动补 {@code /v1}。
     */
    @Column(name = "base_url", nullable = false, length = 512)
    private String baseUrl;

    /**
     * API Key 密文（AES/GCM，Base64）。
     */
    @Column(name = "api_key_ciphertext", nullable = false, length = 4096)
    private String apiKeyCiphertext;

    /**
     * 密文对应的 GCM nonce，每次加密重新生成。
     */
    @Column(name = "api_key_nonce", nullable = false, length = 64)
    private String apiKeyNonce;

    /**
     * 对话模型名。
     */
    @Column(nullable = false, length = 128)
    private String model;

    /**
     * 向量模型名，为空表示不支持 Embedding。
     */
    @Column(name = "embedding_model", length = 128)
    private String embeddingModel;

    /**
     * 向量维度，为空时取 {@code app.ai.embedding-dimensions}；须与 pgvector 列定义一致。
     */
    @Column(name = "embedding_dimensions")
    private Integer embeddingDimensions;

    /**
     * 是否具备 Embedding 能力。
     */
    @Column(name = "supports_embedding", nullable = false)
    private boolean supportsEmbedding;

    /**
     * 采样温度，仅对话模型使用，为空时取 0.2。
     */
    private Double temperature;

    /**
     * 是否启用；为 false 时该 Provider 等同不存在。
     */
    @Column(nullable = false)
    private boolean enabled;

    /**
     * 是否由 yml 播种（true）而非管理端创建（false）。
     */
    @Column(nullable = false)
    private boolean builtin;

    /**
     * 创建时间，由 {@link #prePersist()} 自动填充。
     */
    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;

    /**
     * 更新时间，由 {@link #prePersist()} / {@link #preUpdate()} 自动维护。
     */
    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt;

    @PrePersist
    void prePersist() {
        LocalDateTime now = LocalDateTime.now();
        createdAt = now;
        updatedAt = now;
    }

    @PreUpdate
    void preUpdate() {
        updatedAt = LocalDateTime.now();
    }
}
