package com.manbo.modules.aiprovider.controller;

import com.manbo.common.annotation.RateLimit;
import com.manbo.common.api.Result;
import com.manbo.infrastructure.ai.model.ProviderTestResult;
import com.manbo.modules.aiprovider.dto.*;
import com.manbo.modules.aiprovider.service.VoiceConfigService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

/**
 * 语音面试 ASR/TTS 过渡期配置接口（P4 统一迁入三表体系）。
 */
@RestController
@RequestMapping("/api/ai-provider")
@RequiredArgsConstructor
public class AiProviderController {

    private final VoiceConfigService voiceConfigService;

    @GetMapping("/voice/asr")
    @RateLimit(dimension = RateLimit.Dimension.GLOBAL, count = 30)
    public Result<AsrConfigDTO> getAsrConfig() {
        return Result.success(voiceConfigService.getAsrConfig());
    }

    @PutMapping("/voice/asr")
    @RateLimit(dimension = RateLimit.Dimension.GLOBAL, count = 5)
    public Result<Void> updateAsrConfig(@RequestBody AsrConfigRequest request) {
        voiceConfigService.updateAsrConfig(request);
        return Result.success();
    }

    @GetMapping("/voice/tts")
    @RateLimit(dimension = RateLimit.Dimension.GLOBAL, count = 30)
    public Result<TtsConfigDTO> getTtsConfig() {
        return Result.success(voiceConfigService.getTtsConfig());
    }

    @PutMapping("/voice/tts")
    @RateLimit(dimension = RateLimit.Dimension.GLOBAL, count = 5)
    public Result<Void> updateTtsConfig(@RequestBody TtsConfigRequest request) {
        voiceConfigService.updateTtsConfig(request);
        return Result.success();
    }

    @PostMapping("/voice/asr/test")
    @RateLimit(dimension = RateLimit.Dimension.GLOBAL, count = 10)
    public Result<ProviderTestResult> testAsrConfig() {
        return Result.success(voiceConfigService.testAsrConfig());
    }
}
