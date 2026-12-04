package com.manbo.modules.aiprovider.controller;

import com.manbo.common.annotation.RateLimit;
import com.manbo.common.api.Result;
import com.manbo.modules.aiprovider.dto.AvailableProviderModelsDTO;
import com.manbo.modules.aiprovider.dto.SwitchActiveModelRequest;
import com.manbo.modules.aiprovider.dto.UserAiPreferenceDTO;
import com.manbo.modules.aiprovider.model.AiModelType;
import com.manbo.modules.aiprovider.service.AiModelConfigService;
import com.manbo.modules.aiprovider.service.UserAiPreferenceService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/**
 * 用户侧可用模型树与动态切换偏好接口（对应 user_ai_preferences）。
 */
@RestController
@RequestMapping("/api/ai")
@RequiredArgsConstructor
public class AiPreferenceController {

    private final AiModelConfigService modelConfigService;
    private final UserAiPreferenceService preferenceService;

    /**
     * 获取当前用户可见且启用的供应商-模型树（聚合 SYSTEM + 本人 USER，标记当前激活项 active=true）。
     */
    @GetMapping("/models/available")
    @RateLimit(dimension = RateLimit.Dimension.GLOBAL, count = 30)
    public Result<List<AvailableProviderModelsDTO>> listAvailableModels(
            @RequestParam(required = false, defaultValue = "CHAT") AiModelType modelType,
            @RequestParam(required = false, defaultValue = "DEFAULT") String scene) {
        return Result.success(modelConfigService.listAvailableModels(modelType, scene));
    }

    /**
     * 查询当前用户的全部（或指定类型）偏好记录。
     */
    @GetMapping("/preferences")
    @RateLimit(dimension = RateLimit.Dimension.GLOBAL, count = 30)
    public Result<List<UserAiPreferenceDTO>> listMyPreferences(
            @RequestParam(required = false) AiModelType modelType) {
        return Result.success(preferenceService.listMyPreferences(modelType));
    }

    /**
     * 一键动态切换当前用户在指定场景下的激活模型（仅改偏好指针，不污染 SYSTEM 全局默认）。
     */
    @PutMapping("/preferences/active")
    @RateLimit(dimension = RateLimit.Dimension.GLOBAL, count = 10)
    public Result<UserAiPreferenceDTO> switchActiveModel(
            @RequestBody @Valid SwitchActiveModelRequest request) {
        return Result.success(preferenceService.switchActiveModel(request));
    }

    /**
     * 重置当前用户指定类型与场景的偏好，回退为跟随 SYSTEM 全局默认模型。
     */
    @DeleteMapping("/preferences/active")
    @RateLimit(dimension = RateLimit.Dimension.GLOBAL, count = 10)
    public Result<Void> resetActiveModel(
            @RequestParam AiModelType modelType,
            @RequestParam(required = false, defaultValue = "DEFAULT") String scene) {
        preferenceService.resetActiveModel(modelType, scene);
        return Result.success();
    }
}
