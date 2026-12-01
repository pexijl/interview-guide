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
 * LLM 全局默认配置，对应表 {@code llm_global_setting}。
 *
 * <p>单行配置表，固定使用 {@link #SINGLETON_ID} 存储唯一记录；首次启动时按 yml
 * （{@code app.ai.default-provider} / {@code app.ai.default-embedding-provider}）初始化，
 * 运行期默认 Provider 切换以本表为准。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Entity
@Table(name = "llm_global_setting")
public class LlmGlobalSettingEntity {

    /**
     * 全局配置单例记录的固定主键，所有读写均通过该 ID 定位。
     */
    public static final Long SINGLETON_ID = 1L;

    /**
     * 主键，非自增，固定取 {@link #SINGLETON_ID}。
     */
    @Id
    private Long id;

    /**
     * 默认对话 Provider ID，对应 {@link LlmProviderEntity} 的主键；被引用时该 Provider 不可删除。
     */
    @Column(name = "default_chat_provider_id", nullable = false, length = 64)
    private String defaultChatProviderId;

    /**
     * 默认向量（Embedding）Provider ID，对应 {@link LlmProviderEntity} 的主键；
     * 目标 Provider 须支持 Embedding 且配置向量模型，被引用时不可删除。
     */
    @Column(name = "default_embedding_provider_id", nullable = false, length = 64)
    private String defaultEmbeddingProviderId;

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
