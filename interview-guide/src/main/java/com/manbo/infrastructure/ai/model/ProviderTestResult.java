package com.manbo.infrastructure.ai.model;

import lombok.Builder;

@Builder
public record ProviderTestResult(
    boolean success,
    String message,
    String model
) {}
