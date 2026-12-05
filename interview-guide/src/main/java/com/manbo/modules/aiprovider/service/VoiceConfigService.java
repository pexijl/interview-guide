package com.manbo.modules.aiprovider.service;

import com.manbo.modules.voiceinterview.speech.QwenAsrService;
import com.manbo.modules.voiceinterview.speech.QwenTtsService;
import com.manbo.infrastructure.ai.model.ProviderTestResult;
import com.manbo.modules.aiprovider.dto.*;
import com.manbo.modules.voiceinterview.config.VoiceInterviewProperties;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URI;
import java.util.concurrent.locks.ReentrantReadWriteLock;

/**
 * 语音面试 ASR/TTS 运行时配置服务（过渡期从旧 AiProviderConfigService 拆出，P4 统一迁入三表）。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class VoiceConfigService {

    private final VoiceInterviewProperties voiceProperties;
    private final QwenAsrService asrService;
    private final QwenTtsService ttsService;
    private final ReentrantReadWriteLock rwLock = new ReentrantReadWriteLock();

    public AsrConfigDTO getAsrConfig() {
        rwLock.readLock().lock();
        try {
            VoiceInterviewProperties.AsrConfig asr = voiceProperties.getQwen().getAsr();
            return AsrConfigDTO.builder()
                    .url(asr.getUrl())
                    .model(asr.getModel())
                    .maskedApiKey(ApiKeyMasker.mask(asr.getApiKey()))
                    .language(asr.getLanguage())
                    .format(asr.getFormat())
                    .sampleRate(asr.getSampleRate())
                    .enableTurnDetection(asr.isEnableTurnDetection())
                    .turnDetectionType(asr.getTurnDetectionType())
                    .turnDetectionThreshold(asr.getTurnDetectionThreshold())
                    .turnDetectionSilenceDurationMs(asr.getTurnDetectionSilenceDurationMs())
                    .build();
        } finally {
            rwLock.readLock().unlock();
        }
    }

    public TtsConfigDTO getTtsConfig() {
        rwLock.readLock().lock();
        try {
            VoiceInterviewProperties.QwenTtsConfig tts = voiceProperties.getQwen().getTts();
            return TtsConfigDTO.builder()
                    .model(tts.getModel())
                    .maskedApiKey(ApiKeyMasker.mask(tts.getApiKey()))
                    .voice(tts.getVoice())
                    .format(tts.getFormat())
                    .sampleRate(tts.getSampleRate())
                    .mode(tts.getMode())
                    .languageType(tts.getLanguageType())
                    .speechRate(tts.getSpeechRate())
                    .volume(tts.getVolume())
                    .build();
        } finally {
            rwLock.readLock().unlock();
        }
    }

    public void updateAsrConfig(AsrConfigRequest request) {
        rwLock.writeLock().lock();
        try {
            VoiceInterviewProperties.AsrConfig asr = voiceProperties.getQwen().getAsr();
            VoiceInterviewProperties.QwenTtsConfig tts = voiceProperties.getQwen().getTts();
            if (request.url() != null) asr.setUrl(request.url());
            if (request.model() != null) asr.setModel(request.model());
            if (request.language() != null) asr.setLanguage(request.language());
            if (request.format() != null) asr.setFormat(request.format());
            if (request.sampleRate() != null) asr.setSampleRate(request.sampleRate());
            if (request.enableTurnDetection() != null) asr.setEnableTurnDetection(request.enableTurnDetection());
            if (request.turnDetectionType() != null) asr.setTurnDetectionType(request.turnDetectionType());
            if (request.turnDetectionThreshold() != null)
                asr.setTurnDetectionThreshold(request.turnDetectionThreshold());
            if (request.turnDetectionSilenceDurationMs() != null)
                asr.setTurnDetectionSilenceDurationMs(request.turnDetectionSilenceDurationMs());
            if (request.apiKey() != null) {
                asr.setApiKey(request.apiKey());
                tts.setApiKey(request.apiKey());
            }

            asrService.reload(voiceProperties);
            if (request.apiKey() != null) {
                ttsService.reload(voiceProperties);
            }
            log.info("Updated ASR config");
        } finally {
            rwLock.writeLock().unlock();
        }
    }

    public void updateTtsConfig(TtsConfigRequest request) {
        rwLock.writeLock().lock();
        try {
            VoiceInterviewProperties.AsrConfig asr = voiceProperties.getQwen().getAsr();
            VoiceInterviewProperties.QwenTtsConfig tts = voiceProperties.getQwen().getTts();
            if (request.model() != null) tts.setModel(request.model());
            if (request.voice() != null) tts.setVoice(request.voice());
            if (request.format() != null) tts.setFormat(request.format());
            if (request.sampleRate() != null) tts.setSampleRate(request.sampleRate());
            if (request.mode() != null) tts.setMode(request.mode());
            if (request.languageType() != null) tts.setLanguageType(request.languageType());
            if (request.speechRate() != null) tts.setSpeechRate(request.speechRate());
            if (request.volume() != null) tts.setVolume(request.volume());
            if (request.apiKey() != null) {
                tts.setApiKey(request.apiKey());
                asr.setApiKey(request.apiKey());
            }

            ttsService.reload(voiceProperties);
            if (request.apiKey() != null) {
                asrService.reload(voiceProperties);
            }
            log.info("Updated TTS config");
        } finally {
            rwLock.writeLock().unlock();
        }
    }

    public ProviderTestResult testAsrConfig() {
        rwLock.readLock().lock();
        try {
            VoiceInterviewProperties.AsrConfig asr = voiceProperties.getQwen().getAsr();
            try (Socket socket = new Socket()) {
                URI wsUri = URI.create(asr.getUrl());
                String host = wsUri.getHost();
                int port = wsUri.getPort() > 0 ? wsUri.getPort() : ("wss".equalsIgnoreCase(wsUri.getScheme()) ? 443 : 80);
                socket.connect(new InetSocketAddress(host, port), 5000);
                return ProviderTestResult.builder()
                        .success(true)
                        .message("ASR 服务网络端口可达: " + host + "；尚未验证 API Key、模型权限及语音识别能力")
                        .model(asr.getModel())
                        .build();
            } catch (Exception e) {
                return ProviderTestResult.builder()
                        .success(false)
                        .message("ASR 连接失败: " + e.getMessage())
                        .model(asr.getModel())
                        .build();
            }
        } finally {
            rwLock.readLock().unlock();
        }
    }
}
