package com.manbo.modules.knowledgebase.mapper;

import com.manbo.modules.knowledgebase.dto.KnowledgeBaseListItemDTO;
import com.manbo.modules.knowledgebase.dto.RagChatDTO.MessageDTO;
import com.manbo.modules.knowledgebase.dto.RagChatDTO.SessionDTO;
import com.manbo.modules.knowledgebase.dto.RagChatDTO.SessionDetailDTO;
import com.manbo.modules.knowledgebase.dto.RagChatDTO.SessionListItemDTO;
import com.manbo.modules.knowledgebase.dto.RagSourceCitation;
import com.manbo.modules.knowledgebase.model.KnowledgeBase;
import com.manbo.modules.knowledgebase.model.RagChatMessage;
import com.manbo.modules.knowledgebase.model.RagChatSession;
import org.mapstruct.*;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

import java.util.Collection;
import java.util.List;

/**
 * RAG聊天相关实体到DTO的映射器
 * 使用MapStruct自动生成转换代码
 */
@Mapper(
        componentModel = MappingConstants.ComponentModel.SPRING,
        unmappedTargetPolicy = ReportingPolicy.IGNORE,
        uses = KnowledgeBaseMapper.class
)
public interface RagChatMapper {

    JsonMapper JSON_MAPPER = JsonMapper.builder().build();

    TypeReference<List<RagSourceCitation>> SOURCE_LIST_TYPE = new TypeReference<>() {
    };

    /**
     * 将会话实体转换为会话DTO
     */
    @Mapping(target = "knowledgeBaseIds", source = "session", qualifiedByName = "extractKnowledgeBaseIds")
    SessionDTO toSessionDTO(RagChatSession session);

    /**
     * 将消息实体转换为消息DTO
     */
    @Mapping(target = "type", source = "message", qualifiedByName = "getTypeString")
    @Mapping(target = "status", source = "message", qualifiedByName = "getStatusString")
    @Mapping(target = "sources", source = "message.sourcesJson", qualifiedByName = "parseSources")
    MessageDTO toMessageDTO(RagChatMessage message);

    /**
     * 将消息实体列表转换为消息DTO列表
     */
    List<MessageDTO> toMessageDTOList(List<RagChatMessage> messages);

    /**
     * 将知识库实体集合转换为知识库名称列表
     * 支持 Set 和 List 类型
     */
    @Named("extractKnowledgeBaseNames")
    default List<String> extractKnowledgeBaseNames(Collection<KnowledgeBase> knowledgeBases) {
        return knowledgeBases.stream()
                .map(KnowledgeBase::getName)
                .toList();
    }

    /**
     * 从会话实体中提取知识库ID列表
     */
    @Named("extractKnowledgeBaseIds")
    default List<Long> extractKnowledgeBaseIds(RagChatSession session) {
        return session.getKnowledgeBaseIds();
    }

    /**
     * 获取消息类型字符串
     */
    @Named("getTypeString")
    default String getTypeString(RagChatMessage message) {
        return message.getTypeString();
    }

    /**
     * 获取消息状态字符串
     */
    @Named("getStatusString")
    default String getStatusString(RagChatMessage message) {
        return message.getStatus() != null ? message.getStatus().name() : "COMPLETED";
    }

    /**
     * 解析持久化的结构化引用来源 JSON
     */
    @Named("parseSources")
    default List<RagSourceCitation> parseSources(String sourcesJson) {
        if (sourcesJson == null || sourcesJson.isBlank()) {
            return List.of();
        }

        try {
            return JSON_MAPPER.readValue(sourcesJson, SOURCE_LIST_TYPE);
        } catch (Exception e) {
            return List.of();
        }
    }

    /**
     * 将会话实体转换为会话列表项DTO
     * 需要特殊处理：提取知识库名称列表和处理isPinned的null值
     */
    @Mapping(target = "knowledgeBaseNames", source = "session.knowledgeBases", qualifiedByName = "extractKnowledgeBaseNames")
    @Mapping(target = "isPinned", source = "session", qualifiedByName = "getIsPinnedWithDefault")
    SessionListItemDTO toSessionListItemDTO(RagChatSession session);

    /**
     * 处理isPinned的null值，默认为false
     */
    @Named("getIsPinnedWithDefault")
    default Boolean getIsPinnedWithDefault(RagChatSession session) {
        return session.getIsPinned() != null && session.getIsPinned();
    }

    /**
     * 将会话实体和消息列表转换为会话详情DTO
     * 注意：这个方法需要手动实现，因为需要组合多个数据源
     * 知识库列表的转换在Service层使用KnowledgeBaseMapper完成
     */
    default SessionDetailDTO toSessionDetailDTO(
            RagChatSession session,
            List<RagChatMessage> messages,
            List<KnowledgeBaseListItemDTO> knowledgeBases) {
        List<MessageDTO> messageDTOs = toMessageDTOList(messages);

        return new SessionDetailDTO(
                session.getId(),
                session.getTitle(),
                knowledgeBases,
                messageDTOs,
                session.getCreatedAt(),
                session.getUpdatedAt()
        );
    }
}

