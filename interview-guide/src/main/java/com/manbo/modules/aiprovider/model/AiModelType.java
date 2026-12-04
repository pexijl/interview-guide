package com.manbo.modules.aiprovider.model;

/**
 * AI 模型能力类型。
 */
public enum AiModelType {

    /**
     * 对话/生成模型（Chat / Completion）。
     *
     * <p>涵盖纯文本对话以及<b>多模态对话</b>（文本 + 图像/音频输入），
     * 例如 GPT-4o、Claude Sonnet、Qwen-VL 等。图像<b>理解</b>（图生文）走本值，
     * 图像<b>生成</b>（文生图）走 {@link #IMAGE}。</p>
     */
    CHAT,

    /**
     * 文本嵌入模型（Embedding）。
     *
     * <p>将文本转换为稠密向量，用于语义检索、聚类、RAG 召回等。
     * 输入为文本（单条或批量），输出为固定维度浮点数组。</p>
     */
    EMBEDDING,

    /**
     * 重排序模型（Rerank）。
     *
     * <p>对一组候选文档按与查询的相关性重新打分排序，通常与 {@link #EMBEDDING}
     * 配合用于 RAG 的两阶段召回（向量召回 → 重排精排）。输入为 query + 文档列表，
     * 输出为带相关性分数的排序结果。</p>
     */
    RERANK,

    /**
     * 图像生成模型（Image Generation）。
     *
     * <p>文生图 / 图生图 / 图像编辑，输入为文本 prompt（可带参考图），
     * 输出为图像 URL 或 Base64。注意：图像<b>理解</b>（图生文）不属于本值，走 {@link #CHAT}。</p>
     */
    IMAGE,

    /**
     * 语音识别模型（ASR，Automatic Speech Recognition）。
     *
     * <p>将音频转写为文本（Speech-to-Text），支持短音频同步转写与长音频异步转写。
     * 输入为音频文件/流，输出为文本（可带时间戳、说话人分离）。</p>
     */
    ASR,

    /**
     * 语音合成模型（TTS，Text-to-Speech）。
     *
     * <p>将文本合成为音频（Text-to-Speech），支持多种音色、语速、情感参数，
     * 输出为音频流或文件。与 {@link #ASR} 互为反向能力。</p>
     */
    TTS
}
