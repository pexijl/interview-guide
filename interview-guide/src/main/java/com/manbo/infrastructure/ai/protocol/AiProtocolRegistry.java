package com.manbo.infrastructure.ai.protocol;

import com.manbo.common.exception.BusinessException;
import com.manbo.common.exception.ErrorCode;
import com.manbo.modules.aiprovider.model.AiModelType;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.*;

/**
 * 协议策略注册表：自动收集容器内全部 {@link AiProtocolAdapter} Bean，提供 O(1) 策略路由与元数据查询。
 */
@Component
public class AiProtocolRegistry {

    private final Map<String, AiProtocolAdapter> adapters;
    private final List<ProtocolDescriptor> descriptors;

    public AiProtocolRegistry(List<AiProtocolAdapter> adapterList) {
        Map<String, AiProtocolAdapter> map = new LinkedHashMap<>();
        List<ProtocolDescriptor> descriptorList = new ArrayList<>();
        if (adapterList != null) {
            for (AiProtocolAdapter adapter : adapterList) {
                String key = normalizeKey(adapter.protocol());
                if (key == null) {
                    throw new IllegalStateException("AiProtocolAdapter.protocol() 不能为空: " + adapter.getClass().getName());
                }
                AiProtocolAdapter previous = map.putIfAbsent(key, adapter);
                if (previous != null) {
                    throw new IllegalStateException("存在重复的协议适配器注册: protocol=" + key
                            + " (" + previous.getClass().getName() + ", " + adapter.getClass().getName() + ")");
                }
                descriptorList.add(adapter.descriptor());
            }
        }
        this.adapters = Collections.unmodifiableMap(map);
        this.descriptors = List.copyOf(descriptorList);
    }

    /**
     * 按协议名获取适配器，未注册时抛出业务异常。
     */
    public AiProtocolAdapter getRequired(String protocol) {
        return find(protocol).orElseThrow(() -> new BusinessException(
                ErrorCode.AI_PROTOCOL_MISMATCH,
                "未注册或不支持的 AI 协议: " + protocol));
    }

    /**
     * 按协议名查找适配器。
     */
    public Optional<AiProtocolAdapter> find(String protocol) {
        String key = normalizeKey(protocol);
        if (key == null) {
            return Optional.empty();
        }
        return Optional.ofNullable(adapters.get(key));
    }

    /**
     * 判断协议是否已注册。
     */
    public boolean isRegistered(String protocol) {
        return find(protocol).isPresent();
    }

    /**
     * 判断协议是否已注册且支持指定模型类型。
     */
    public boolean supports(String protocol, AiModelType modelType) {
        if (modelType == null) {
            return false;
        }
        return find(protocol)
                .map(adapter -> adapter.descriptor().supportedModelTypes().contains(modelType))
                .orElse(false);
    }

    /**
     * 获取全部已注册协议的自描述元数据列表（供 {@code GET /api/ai/protocols} 返回）。
     */
    public List<ProtocolDescriptor> listDescriptors() {
        return descriptors;
    }

    private String normalizeKey(String protocol) {
        if (!StringUtils.hasText(protocol)) {
            return null;
        }
        return protocol.trim().toUpperCase(Locale.ROOT);
    }
}
