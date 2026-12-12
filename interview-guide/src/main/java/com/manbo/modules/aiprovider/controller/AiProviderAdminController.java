package com.manbo.modules.aiprovider.controller;

import com.manbo.common.annotation.RateLimit;
import com.manbo.common.api.Result;
import com.manbo.infrastructure.ai.model.AiScope;
import com.manbo.infrastructure.ai.model.ProviderTestResult;
import com.manbo.modules.aiprovider.dto.*;
import com.manbo.modules.aiprovider.service.AiModelConfigService;
import com.manbo.modules.aiprovider.service.AiModelDiscoveryService;
import com.manbo.modules.aiprovider.service.AiProviderConfigService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/**
 * AI 供应商与模型目录管理接口（支持 SYSTEM 管理员配置与 USER 个人 BYOK）。
 */
@RestController
@RequestMapping("/api/ai")
@RequiredArgsConstructor
public class AiProviderAdminController {

    private final AiProviderConfigService providerConfigService;
    private final AiModelConfigService modelConfigService;
    private final AiModelDiscoveryService modelDiscoveryService;

    // ==================== 供应商配置（ai_provider_configs） ====================

    @GetMapping("/providers")
    @RateLimit(dimension = RateLimit.Dimension.GLOBAL, count = 30)
    public Result<List<ProviderConfigDTO>> listProviders(
            @RequestParam(required = false) AiScope scope) {
        List<ProviderConfigDTO> list = scope != null
                ? providerConfigService.listProvidersByScope(scope)
                : providerConfigService.listVisibleProviders();
        return Result.success(list);
    }

    @GetMapping("/providers/{id}")
    @RateLimit(dimension = RateLimit.Dimension.GLOBAL, count = 30)
    public Result<ProviderConfigDTO> getProvider(@PathVariable Long id) {
        return Result.success(providerConfigService.getProvider(id));
    }

    @PostMapping("/providers")
    @RateLimit(dimension = RateLimit.Dimension.GLOBAL, count = 5)
    public Result<ProviderConfigDTO> createProvider(@RequestBody @Valid CreateProviderConfigRequest request) {
        return Result.success(providerConfigService.createProvider(request));
    }

    @PutMapping("/providers/{id}")
    @RateLimit(dimension = RateLimit.Dimension.GLOBAL, count = 5)
    public Result<ProviderConfigDTO> updateProvider(
            @PathVariable Long id,
            @RequestBody UpdateProviderConfigRequest request) {
        return Result.success(providerConfigService.updateProvider(id, request));
    }

    @PutMapping("/providers/{id}/enabled")
    @RateLimit(dimension = RateLimit.Dimension.GLOBAL, count = 5)
    public Result<Void> setProviderEnabled(
            @PathVariable Long id,
            @RequestParam boolean enabled) {
        providerConfigService.setProviderEnabled(id, enabled);
        return Result.success();
    }

    @PutMapping("/providers/{id}/default")
    @RateLimit(dimension = RateLimit.Dimension.GLOBAL, count = 5)
    public Result<Void> setDefaultProvider(@PathVariable Long id) {
        providerConfigService.setDefaultProvider(id);
        return Result.success();
    }

    @DeleteMapping("/providers/{id}")
    @RateLimit(dimension = RateLimit.Dimension.GLOBAL, count = 5)
    public Result<Void> deleteProvider(@PathVariable Long id) {
        providerConfigService.deleteProvider(id);
        return Result.success();
    }

    @PostMapping("/providers/{id}/test")
    @RateLimit(dimension = RateLimit.Dimension.GLOBAL, count = 10)
    public Result<ProviderTestResult> testProvider(
            @PathVariable Long id,
            @RequestParam(required = false) Long modelId) {
        return Result.success(providerConfigService.testProvider(id, modelId));
    }

    @PostMapping("/providers/reload")
    @PreAuthorize("hasAuthority('ai:provider:system:manage')")
    @RateLimit(dimension = RateLimit.Dimension.GLOBAL, count = 5)
    public Result<Void> reloadProviders() {
        providerConfigService.reloadProviders();
        return Result.success();
    }

    // ==================== 模型目录（ai_models） ====================

    @GetMapping("/providers/{providerId}/models")
    @RateLimit(dimension = RateLimit.Dimension.GLOBAL, count = 30)
    public Result<List<AiModelDTO>> listModelsByProvider(@PathVariable Long providerId) {
        return Result.success(modelConfigService.listModelsByProvider(providerId));
    }

    @GetMapping("/providers/{providerId}/remote-models")
    @RateLimit(dimension = RateLimit.Dimension.GLOBAL, count = 10)
    public Result<RemoteModelDiscoveryDTO> discoverRemoteModels(@PathVariable Long providerId) {
        return Result.success(modelDiscoveryService.discoverModels(providerId));
    }

    @PostMapping("/providers/{providerId}/models/batch")
    @RateLimit(dimension = RateLimit.Dimension.GLOBAL, count = 5)
    public Result<BatchCreateModelsResultDTO> batchCreateModels(
            @PathVariable Long providerId,
            @RequestBody @Valid BatchCreateModelsRequest request) {
        return Result.success(modelConfigService.batchCreateModels(providerId, request));
    }

    @GetMapping("/models/{id}")
    @RateLimit(dimension = RateLimit.Dimension.GLOBAL, count = 30)
    public Result<AiModelDTO> getModel(@PathVariable Long id) {
        return Result.success(modelConfigService.getModel(id));
    }

    @PostMapping("/models")
    @RateLimit(dimension = RateLimit.Dimension.GLOBAL, count = 5)
    public Result<AiModelDTO> createModel(@RequestBody @Valid CreateAiModelRequest request) {
        return Result.success(modelConfigService.createModel(request));
    }

    @PutMapping("/models/{id}")
    @RateLimit(dimension = RateLimit.Dimension.GLOBAL, count = 5)
    public Result<AiModelDTO> updateModel(
            @PathVariable Long id,
            @RequestBody UpdateAiModelRequest request) {
        return Result.success(modelConfigService.updateModel(id, request));
    }

    @PutMapping("/models/{id}/enabled")
    @RateLimit(dimension = RateLimit.Dimension.GLOBAL, count = 5)
    public Result<Void> setModelEnabled(
            @PathVariable Long id,
            @RequestParam boolean enabled) {
        modelConfigService.setModelEnabled(id, enabled);
        return Result.success();
    }

    @DeleteMapping("/models/{id}")
    @RateLimit(dimension = RateLimit.Dimension.GLOBAL, count = 5)
    public Result<Void> deleteModel(@PathVariable Long id) {
        modelConfigService.deleteModel(id);
        return Result.success();
    }

    /**
     * 管理员原子切换 SYSTEM 作用域下同 model_type 的系统全局兜底默认模型。
     */
    @PutMapping("/admin/models/{id}/default")
    @PreAuthorize("hasAuthority('ai:provider:system:manage')")
    @RateLimit(dimension = RateLimit.Dimension.GLOBAL, count = 5)
    public Result<Void> setSystemDefaultModel(@PathVariable Long id) {
        modelConfigService.setSystemDefaultModel(id);
        return Result.success();
    }
}
