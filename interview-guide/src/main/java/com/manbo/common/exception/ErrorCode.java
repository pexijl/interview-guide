package com.manbo.common.exception;

import lombok.AllArgsConstructor;
import lombok.Getter;

/**
 * 业务错误码枚举，统一维护「错误码 + 默认提示语」，供 {@code Result.error(...)} 与
 * {@code BusinessException} 使用。
 *
 * <p><b>码段规划</b>：通用错误沿用 HTTP 状态码（400~500），业务错误按模块分段——
 * 2xxx 简历 / 3xxx 面试 / 4xxx 存储 / 5xxx 导出 / 6xxx 知识库 / 7xxx AI / 8xxx 本系统限流 /
 * 9xxx 日程 / 10xxx 语音 / 11xxx 配置管理。段号即模块，线上码值可直接反查归属。
 *
 * <p><b>维护约定</b>：已有码值只增不改、不复用。现存缺号 2005、6003、10002、10003、10005、
 * 11003 是已下线枚举，<b>不要填入新含义</b>——旧客户端与历史日志仍按原语义解读这些码值。
 *
 * <p>注意：构造器由 {@code @AllArgsConstructor} 生成，参数顺序与字段声明一致：{@code (code, message)}。
 */
@Getter
@AllArgsConstructor
public enum ErrorCode {

    // ========== 通用错误：直接沿用 HTTP 状态码 4xx/5xx（不是 1xxx 段） ==========
    /**
     * 参数缺失、类型不符、JSON 解析失败
     */
    BAD_REQUEST(400, "请求参数错误"),
    /**
     * 未携带令牌，或令牌过期/无效
     */
    UNAUTHORIZED(401, "未授权"),
    /**
     * 已认证，但无权访问该资源
     */
    FORBIDDEN(403, "禁止访问"),
    /**
     * 路径不存在，或通用性的资源查无
     */
    NOT_FOUND(404, "资源不存在"),
    /**
     * 请求方法不匹配（如该用 POST 却发了 GET）
     */
    METHOD_NOT_ALLOWED(405, "请求方法不支持"),
    /**
     * 未预期异常的兜底码；HTTP 状态仍为 200，仅 body.code 为 500
     */
    INTERNAL_ERROR(500, "服务器内部错误"),

    // ========== 简历模块错误 2xxx ==========
    /**
     * 按 id 查无结果，或已被删除
     */
    RESUME_NOT_FOUND(2001, "简历不存在"),
    /**
     * 文档内容抽不出有效文本（损坏、纯图片扫描件等）
     */
    RESUME_PARSE_FAILED(2002, "简历解析失败"),
    /**
     * 落盘或元数据写入失败
     */
    RESUME_UPLOAD_FAILED(2003, "简历上传失败"),
    /**
     * 文件哈希命中已有记录，判定为重复上传
     */
    RESUME_DUPLICATE(2004, "简历已存在"),
    /**
     * 后缀或 MIME 不在白名单内
     */
    RESUME_FILE_TYPE_NOT_SUPPORTED(2006, "不支持的文件类型"),
    /**
     * 简历分析执行失败（模型调用异常、结果解析失败）
     */
    RESUME_ANALYSIS_FAILED(2007, "简历分析失败"),
    /**
     * 分析任务未完成，或结果已被清理
     */
    RESUME_ANALYSIS_NOT_FOUND(2008, "简历分析结果不存在"),

    // ========== 面试模块错误 3xxx ==========
    /**
     * 会话 id 无效或已删除
     */
    INTERVIEW_SESSION_NOT_FOUND(3001, "面试会话不存在"),
    /**
     * 超出会话有效期，需重新开始
     */
    INTERVIEW_SESSION_EXPIRED(3002, "面试会话已过期"),
    /**
     * 问题 id 不属于当前会话，或已删除
     */
    INTERVIEW_QUESTION_NOT_FOUND(3003, "面试问题不存在"),
    /**
     * 重复提交答案、重复请求评估时拦截
     */
    INTERVIEW_ALREADY_COMPLETED(3004, "面试已完成"),
    /**
     * 评估环节 LLM 调用或结果解析失败
     */
    INTERVIEW_EVALUATION_FAILED(3005, "面试评估失败"),
    /**
     * 题目生成环节的 LLM 调用或结果解析失败
     */
    INTERVIEW_QUESTION_GENERATION_FAILED(3006, "面试问题生成失败"),
    /**
     * 未答完就请求报告或评估结果
     */
    INTERVIEW_NOT_COMPLETED(3007, "面试尚未完成"),
    /**
     * 答案落库失败（含事务回滚后的兜底）
     */
    INTERVIEW_ANSWER_SAVE_FAILED(3008, "面试答案保存失败"),
    /**
     * 按技能+难度过滤后题库条数不足以支撑本轮题量
     */
    INTERVIEW_QUESTION_INSUFFICIENT(3009, "符合条件的面试问题不足"),

    // ========== 存储模块错误 4xxx ==========
    /**
     * 对象存储写入失败（超时、配额、鉴权）
     */
    STORAGE_UPLOAD_FAILED(4001, "文件上传失败"),
    /**
     * 对象不存在或读取流中断
     */
    STORAGE_DOWNLOAD_FAILED(4002, "文件下载失败"),
    /**
     * 对象删除失败，通常需重试
     */
    STORAGE_DELETE_FAILED(4003, "文件删除失败"),

    // ========== 导出模块错误 5xxx ==========
    /**
     * PDF 渲染或字体/模板资源缺失导致导出失败
     */
    EXPORT_PDF_FAILED(5001, "PDF导出失败"),

    // ========== 知识库模块错误 6xxx ==========
    /**
     * 知识库 id 无效或已删除
     */
    KNOWLEDGE_BASE_NOT_FOUND(6001, "知识库不存在"),
    /**
     * 上传文档无法抽取文本（损坏、加密、扫描件）
     */
    KNOWLEDGE_BASE_PARSE_FAILED(6002, "知识库文件解析失败"),
    /**
     * 向量检索或 RAG 问答环节异常
     */
    KNOWLEDGE_BASE_QUERY_FAILED(6004, "知识库查询失败"),
    /**
     * 向量与元数据未全部清理成功
     */
    KNOWLEDGE_BASE_DELETE_FAILED(6005, "知识库删除失败"),
    /**
     * 切分或 embedding 环节失败
     */
    KNOWLEDGE_BASE_VECTORIZATION_FAILED(6006, "知识库向量化失败"),
    /**
     * 知识库上传的文件类型不在白名单内
     */
    KNOWLEDGE_BASE_FILE_TYPE_NOT_SUPPORTED(6007, "不支持的知识库文件类型"),

    // ========== AI服务错误 7xxx ==========
    /**
     * 上游服务不可达或熔断中
     */
    AI_SERVICE_UNAVAILABLE(7001, "AI服务暂时不可用，请稍后重试"),
    /**
     * 上游响应超时，请求可重试
     */
    AI_SERVICE_TIMEOUT(7002, "AI服务响应超时"),
    /**
     * 上游返回非预期结构或业务报错
     */
    AI_SERVICE_ERROR(7003, "AI服务调用失败"),
    /**
     * 配置的 API Key 无效或已吊销
     */
    AI_API_KEY_INVALID(7004, "AI服务密钥无效"),
    /**
     * 上游供应商侧的频率限制（区别于本系统的 8001）
     */
    AI_RATE_LIMIT_EXCEEDED(7005, "AI服务调用频率超限"),

    // ========== 限流模块错误 8xxx ==========
    /**
     * 本系统自身限流器拦截（区别于上游的 7005）
     */
    RATE_LIMIT_EXCEEDED(8001, "请求过于频繁，请稍后再试"),

    // ========== 面试日程模块错误 9xxx ==========
    /**
     * 日程 id 无效或已删除
     */
    INTERVIEW_SCHEDULE_NOT_FOUND(9001, "面试日程不存在"),

    // ========== 语音面试模块错误 10xxx ==========
    /**
     * 语音会话 id 无效或已结束
     */
    VOICE_SESSION_NOT_FOUND(10001, "语音面试会话不存在"),
    /**
     * 语音评估生成或转写结果处理失败
     */
    VOICE_EVALUATION_FAILED(10004, "语音面试评估失败"),
    /**
     * 评估任务未完成，或结果已被清理
     */
    VOICE_EVALUATION_NOT_FOUND(10006, "语音面试评估结果不存在"),

    // ========== 配置管理模块错误 11xxx（Provider / Module / Voice） ==========
    /**
     * Provider 标识不存在于配置文件
     */
    PROVIDER_NOT_FOUND(11001, "LLM Provider 不存在"),
    /**
     * 同名 Provider 重复创建
     */
    PROVIDER_ALREADY_EXISTS(11002, "LLM Provider 已存在"),
    /**
     * 配置文件读取或反序列化失败
     */
    PROVIDER_CONFIG_READ_FAILED(11004, "读取 Provider 配置失败"),
    /**
     * 配置文件写入失败（权限、磁盘、并发覆盖）
     */
    PROVIDER_CONFIG_WRITE_FAILED(11005, "写入 Provider 配置失败"),
    /**
     * 连通性探活失败（密钥、地址、网络）
     */
    PROVIDER_TEST_FAILED(11006, "Provider 连通性测试失败"),
    /**
     * 默认 Provider 是兜底项，禁止删除
     */
    PROVIDER_DEFAULT_CANNOT_DELETE(11007, "默认 Provider 不可删除"),
    /**
     * Provider 配置中引用的模块标识不存在
     */
    PROVIDER_MODULE_NOT_FOUND(11008, "模块不存在"),
    /**
     * 语音服务配置文件读取失败
     */
    VOICE_CONFIG_READ_FAILED(11009, "读取语音服务配置失败"),
    /**
     * 语音服务配置文件写入失败
     */
    VOICE_CONFIG_WRITE_FAILED(11010, "写入语音服务配置失败"),
    /**
     * 语音服务连通性探活失败
     */
    VOICE_CONFIG_TEST_FAILED(11011, "语音服务连通性测试失败"),
    /**
     * 指定 AI 模型不存在
     */
    AI_MODEL_NOT_FOUND(11012, "AI 模型不存在"),
    /**
     * 同名 AI 模型重复创建
     */
    AI_MODEL_ALREADY_EXISTS(11013, "AI 模型已存在"),
    /**
     * AI 模型尚未完成必要配置，无法使用
     */
    AI_MODEL_NOT_CONFIGURED(11014, "AI 模型未配置"),
    /**
     * AI 模型已被禁用
     */
    AI_MODEL_DISABLED(11015, "AI 模型已禁用"),
    /**
     * Provider 下仍存在关联模型，禁止删除
     */
    AI_PROVIDER_HAS_MODELS(11016, "该 Provider 下存在 AI 模型，无法删除"),
    /**
     * 默认 AI 模型是兜底项，禁止禁用或删除
     */
    AI_DEFAULT_CANNOT_DISABLE_OR_DELETE(11017, "默认 AI 模型不可禁用或删除"),
    /**
     * 模型协议与 Provider 或调用端不匹配
     */
    AI_PROTOCOL_MISMATCH(11018, "AI 协议不匹配"),
    /**
     * Base URL 格式非法或不可用
     */
    AI_INVALID_BASE_URL(11019, "AI Base URL 无效");

    /**
     * 业务状态码；通用错误与 HTTP 状态码同名同值，业务错误按模块分段
     */
    private final Integer code;

    /**
     * 默认提示语，可直接展示给用户；调用方可通过 error(errorCode, message) 覆盖
     */
    private final String message;
}
