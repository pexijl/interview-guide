package com.manbo.modules.interviewschedule.service;

import com.manbo.infrastructure.ai.PromptSanitizer;
import com.manbo.infrastructure.ai.gateway.AiChatRequest;
import com.manbo.infrastructure.ai.gateway.AiGatewayService;
import com.manbo.infrastructure.ai.runtime.ChatProfile;
import com.manbo.infrastructure.constant.PromptSecurityConstants;
import com.manbo.modules.interviewschedule.dto.CreateInterviewScheduleRequest;
import com.manbo.modules.interviewschedule.dto.ParseResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.TextStyle;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 统一的面试邀约解析服务 - 整合规则解析和 AI 结构化解析
 */
@Slf4j
@Service
public class InterviewParseService {

    private static final DateTimeFormatter DATE_TIME_FORMATTER = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");
    private static final DateTimeFormatter DATE_TIME_SECONDS_FORMATTER = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    private static final Set<String> VALID_INTERVIEW_TYPES = Set.of("VIDEO", "ONSITE", "PHONE");
    private static final Map<String, Integer> CHINESE_NUMBERS = Map.of(
            "一", 1, "二", 2, "三", 3, "四", 4, "五", 5,
            "六", 6, "七", 7, "八", 8, "九", 9, "十", 10
    );

    // 飞书（同时兼容 vc.feishu.cn 与 meeting.feishu.cn）
    private static final Pattern TIME_PATTERN_FEISHU = Pattern.compile("(?:时间|时段)[：:]\\s*(\\d{4}[-/]\\d{2}[-/]\\d{2}\\s+\\d{2}:\\d{2})");
    private static final Pattern LINK_PATTERN_FEISHU = Pattern.compile("https://(?:meeting|vc)\\.feishu\\.cn/[^\\s\\n]+");
    private static final Pattern COMPANY_PATTERN_FEISHU = Pattern.compile("(?:公司|单位|组织)[：:]\\s*([^\\s\\n]{1,50})");
    private static final Pattern POSITION_PATTERN_FEISHU = Pattern.compile("(?:岗位|职位|职务)[：:]\\s*([^\\s\\n]{1,50})");
    private static final Pattern ROUND_PATTERN_FEISHU = Pattern.compile("第\\s*[一二三四五六七八九十\\d]+\\s*[轮场面]");

    // 腾讯会议（优先提取完整链接，其次回退会议号+密码）
    private static final Pattern TIME_PATTERN_TENCENT = Pattern.compile("(\\d{4}[-/]\\d{2}[-/]\\d{2})\\s+(\\d{2}:\\d{2})");
    private static final Pattern LINK_PATTERN_TENCENT = Pattern.compile("https://meeting\\.tencent\\.com/[^\\s\\n]+");
    private static final Pattern MEETING_ID_PATTERN_TENCENT = Pattern.compile("(?:会议号|ID)[：:]?\\s*([\\d\\s-]{9,20})");
    private static final Pattern PASSWORD_PATTERN_TENCENT = Pattern.compile("(?:密码|Passcode)[：:]?\\s*(\\w{4,12})", Pattern.CASE_INSENSITIVE);
    private static final Pattern COMPANY_PATTERN_TENCENT = Pattern.compile("(?:公司|单位)[：:]\\s*([^\\s\\n]{1,50})");
    private static final Pattern POSITION_PATTERN_TENCENT = Pattern.compile("(?:岗位|职位)[：:]\\s*([^\\s\\n]{1,50})");

    // Zoom（支持企业子域名如 shopee.zoom.us）
    private static final Pattern LINK_PATTERN_ZOOM = Pattern.compile("https://(?:[\\w-]+\\.)?zoom\\.us/j/[^\\s\\n]+");
    private static final Pattern DATE_PATTERN_ZOOM = Pattern.compile("(\\d{4}[-/]\\d{2}[-/]\\d{2})");
    private static final Pattern HOUR_PATTERN_ZOOM = Pattern.compile("(\\d{1,2}:\\d{2})");

    private static final Pattern ROUND_NUMBER_PATTERN = Pattern.compile("[一二三四五六七八九十]|\\d+");

    private static final String PARSE_SYSTEM_PROMPT = """
            你是一个专业的面试邀约信息提取助手。请从用户提供的面试邀约文本中精准提取结构化字段。
            
            【当前参考时间】
            今天是：%s（用于准确推算“明天”、“这周五”、“下周二”等相对时间）
            
            【字段提取规则】
            1. companyName（必需）：公司全称或常用简称，如“字节跳动”、“美团”、“Shopee”。
            2. position（必需）：应聘岗位名称，如“Java 后端开发工程师”。
            3. interviewTime（必需）：面试开始时间，格式必须为 ISO-8601 本地时间 `YYYY-MM-DDTHH:MM:SS`（例如 `2026-12-15T14:30:00`）。
               - 若涉及“改期/调整时间”，只提取最新生效的面试时间，忽略已作废的旧时间。
            4. interviewType：必须为 `VIDEO`（视频面：腾讯会议/飞书/Zoom等）、`ONSITE`（线下现场面试）或 `PHONE`（电话面试）之一。
            5. meetingLink：优先提取最新生效的完整 `https://` 会议链接；无链接但有会议号时可填“会议号 xxx（密码 xxx）”；线下或电话面试可为空。
            6. roundNumber：第几轮面试（1-10 的整数，如“一面”为 1，“二面/复试”为 2，“三面/终面”按文本标注提取，未提及默认 1）。
            7. interviewer：面试官姓名或称呼（如“陈工（架构师）”、“David Lin”）；未提及则填 null。
            8. notes：其他关键补充信息（如线下详细地址、会议密码、面试时长、手撕算法提醒、携带纸质简历等），不要重复已提取的公司/岗位/时间。
            """;

    private final AiGatewayService aiGatewayService;
    private final PromptSanitizer promptSanitizer;

    public InterviewParseService(AiGatewayService aiGatewayService,
                                 PromptSanitizer promptSanitizer) {
        this.aiGatewayService = aiGatewayService;
        this.promptSanitizer = promptSanitizer;
    }

    /**
     * 解析面试邀约文本：优先规则快速解析，未命中则回退到 AI 结构化解析。
     */
    public ParseResponse parse(String rawText, String source) {
        log.info("开始解析文本，来源: {}, 文本长度: {}", source, rawText != null ? rawText.length() : 0);

        if (!StringUtils.hasText(rawText)) {
            log.warn("Input text is null or empty");
            return new ParseResponse(false, null, 0.0, "none", "输入文本为空");
        }

        // Step 1: 规则快速解析
        CreateInterviewScheduleRequest result = tryRuleParsing(rawText, source);
        if (isValidResult(result)) {
            log.info("规则解析成功: company={}", result.getCompanyName());
            return new ParseResponse(true, result, 0.95, "rule", "规则解析成功");
        }

        // Step 2: AI 强类型结构化解析（不把平台 source 混作 AI providerCode）
        log.info("规则解析未完整命中，回退至 AI 结构化解析");
        result = parseWithAI(rawText);
        if (isValidResult(result)) {
            log.info("AI 解析成功: company={}", result.getCompanyName());
            return new ParseResponse(true, result, 0.85, "ai", "AI 解析成功");
        }

        log.warn("所有解析方式均未提取到完整必需字段");
        return new ParseResponse(false, null, 0.0, "none", "解析失败，未能完整提取公司、岗位或面试时间");
    }

    private CreateInterviewScheduleRequest tryRuleParsing(String rawText, String source) {
        if ("feishu".equalsIgnoreCase(source)) {
            return parseFeishu(rawText);
        } else if ("tencent".equalsIgnoreCase(source)) {
            return parseTencent(rawText);
        } else if ("zoom".equalsIgnoreCase(source)) {
            return parseZoom(rawText);
        }

        if (rawText.contains("飞书") || rawText.contains("Feishu")
                || rawText.contains("meeting.feishu.cn") || rawText.contains("vc.feishu.cn")) {
            CreateInterviewScheduleRequest result = parseFeishu(rawText);
            if (isValidResult(result)) return result;
        }

        if (rawText.contains("腾讯会议") || rawText.contains("Tencent Meeting")
                || rawText.contains("meeting.tencent.com") || rawText.contains("会议号")) {
            CreateInterviewScheduleRequest result = parseTencent(rawText);
            if (isValidResult(result)) return result;
        }

        if (rawText.contains("Zoom") || rawText.contains("zoom.us")) {
            CreateInterviewScheduleRequest result = parseZoom(rawText);
            if (isValidResult(result)) return result;
        }

        CreateInterviewScheduleRequest result = parseFeishu(rawText);
        if (isValidResult(result)) return result;

        result = parseTencent(rawText);
        if (isValidResult(result)) return result;

        return parseZoom(rawText);
    }

    // ========== Rule Parsers ==========

    private CreateInterviewScheduleRequest parseFeishu(String rawText) {
        CreateInterviewScheduleRequest request = new CreateInterviewScheduleRequest();
        try {
            Matcher timeMatcher = TIME_PATTERN_FEISHU.matcher(rawText);
            if (timeMatcher.find()) {
                request.setInterviewTime(parseDateTime(timeMatcher.group(1)));
            }
            Matcher linkMatcher = LINK_PATTERN_FEISHU.matcher(rawText);
            if (linkMatcher.find()) {
                request.setMeetingLink(linkMatcher.group());
            }
            Matcher companyMatcher = COMPANY_PATTERN_FEISHU.matcher(rawText);
            if (companyMatcher.find()) {
                request.setCompanyName(companyMatcher.group(1).trim());
            }
            Matcher positionMatcher = POSITION_PATTERN_FEISHU.matcher(rawText);
            if (positionMatcher.find()) {
                request.setPosition(positionMatcher.group(1).trim());
            }
            Matcher roundMatcher = ROUND_PATTERN_FEISHU.matcher(rawText);
            if (roundMatcher.find()) {
                request.setRoundNumber(parseRoundNumber(roundMatcher.group()));
            }
            request.setInterviewType("VIDEO");
            return request;
        } catch (Exception e) {
            log.error("飞书格式解析异常", e);
            return request;
        }
    }

    private CreateInterviewScheduleRequest parseTencent(String rawText) {
        CreateInterviewScheduleRequest request = new CreateInterviewScheduleRequest();
        try {
            Matcher timeMatcher = TIME_PATTERN_TENCENT.matcher(rawText);
            if (timeMatcher.find()) {
                request.setInterviewTime(parseDateTime(timeMatcher.group(1) + " " + timeMatcher.group(2)));
            }

            // 优先取完整的腾讯会议 URL，避免覆盖成纯文本会议号
            Matcher urlMatcher = LINK_PATTERN_TENCENT.matcher(rawText);
            if (urlMatcher.find()) {
                request.setMeetingLink(urlMatcher.group());
            } else {
                Matcher meetingIdMatcher = MEETING_ID_PATTERN_TENCENT.matcher(rawText);
                Matcher passwordMatcher = PASSWORD_PATTERN_TENCENT.matcher(rawText);
                StringBuilder meetingLink = new StringBuilder();
                if (meetingIdMatcher.find()) {
                    meetingLink.append("会议号: ").append(meetingIdMatcher.group(1).trim());
                }
                if (passwordMatcher.find()) {
                    if (!meetingLink.isEmpty()) meetingLink.append(" ");
                    meetingLink.append("密码: ").append(passwordMatcher.group(1).trim());
                }
                if (!meetingLink.isEmpty()) {
                    request.setMeetingLink(meetingLink.toString());
                }
            }

            Matcher companyMatcher = COMPANY_PATTERN_TENCENT.matcher(rawText);
            if (companyMatcher.find()) {
                request.setCompanyName(companyMatcher.group(1).trim());
            }
            Matcher positionMatcher = POSITION_PATTERN_TENCENT.matcher(rawText);
            if (positionMatcher.find()) {
                request.setPosition(positionMatcher.group(1).trim());
            }
            request.setInterviewType("VIDEO");
            return request;
        } catch (Exception e) {
            log.error("腾讯会议格式解析异常", e);
            return request;
        }
    }

    private CreateInterviewScheduleRequest parseZoom(String rawText) {
        CreateInterviewScheduleRequest request = new CreateInterviewScheduleRequest();
        try {
            Matcher linkMatcher = LINK_PATTERN_ZOOM.matcher(rawText);
            if (linkMatcher.find()) {
                request.setMeetingLink(linkMatcher.group());
            }
            Matcher dateMatcher = DATE_PATTERN_ZOOM.matcher(rawText);
            Matcher hourMatcher = HOUR_PATTERN_ZOOM.matcher(rawText);
            if (dateMatcher.find() && hourMatcher.find()) {
                request.setInterviewTime(parseDateTime(dateMatcher.group(1) + " " + hourMatcher.group(1)));
            }
            request.setInterviewType("VIDEO");
            return request;
        } catch (Exception e) {
            log.error("Zoom 格式解析异常", e);
            return request;
        }
    }

    // ========== AI Structured Parsing ==========

    private CreateInterviewScheduleRequest parseWithAI(String rawText) {
        try {
            LocalDateTime now = LocalDateTime.now();
            String currentDateWithWeekday = now.format(DateTimeFormatter.ISO_LOCAL_DATE)
                    + "（" + now.getDayOfWeek().getDisplayName(TextStyle.FULL, Locale.CHINA) + "）";
            String systemPrompt = String.format(PARSE_SYSTEM_PROMPT, currentDateWithWeekday);

            String safeRawText = promptSanitizer.sanitize(rawText);
            String userPrompt = PromptSecurityConstants.DATA_BOUNDARY_INSTRUCTION + "\n"
                    + promptSanitizer.wrapWithDelimiters("parse-input", safeRawText);

            AiParsedSchedule parsed = aiGatewayService.structured(
                    AiChatRequest.builder()
                            .scene("INTERVIEW_SCHEDULE")
                            .chatProfile(ChatProfile.PLAIN)
                            .systemPrompt(systemPrompt)
                            .userPrompt(userPrompt)
                            .antiInjectionEnabled(false) // userPrompt 内已含 DATA_BOUNDARY_INSTRUCTION
                            .logContext("interview_schedule_parse")
                            .build(),
                    AiParsedSchedule.class
            );

            if (parsed == null) {
                log.error("AI 结构化解析返回 null");
                return null;
            }

            CreateInterviewScheduleRequest request = new CreateInterviewScheduleRequest();
            request.setCompanyName(trimToNull(parsed.companyName()));
            request.setPosition(trimToNull(parsed.position()));
            request.setInterviewTime(parseAiDateTime(parsed.interviewTime()));
            request.setInterviewType(normalizeInterviewType(parsed.interviewType()));
            request.setMeetingLink(trimToNull(parsed.meetingLink()));
            request.setRoundNumber(normalizeRoundNumber(parsed.roundNumber()));
            request.setInterviewer(trimToNull(parsed.interviewer()));
            request.setNotes(trimToNull(parsed.notes()));
            return request;
        } catch (Exception e) {
            log.error("AI 结构化解析异常: {}", e.getMessage(), e);
            return null;
        }
    }

    // ========== Helper Methods ==========

    private LocalDateTime parseAiDateTime(String raw) {
        String text = trimToNull(raw);
        if (text == null) {
            return null;
        }
        try {
            String normalized = text.replace("/", "-").replace(" ", "T");
            if (normalized.length() == 16) {
                return LocalDateTime.parse(normalized + ":00");
            }
            if (normalized.endsWith("Z") || normalized.matches(".*[+-]\\d{2}:?\\d{2}$")) {
                return OffsetDateTime.parse(normalized).toLocalDateTime();
            }
            return LocalDateTime.parse(normalized);
        } catch (Exception e) {
            log.warn("AI 返回的时间格式无法解析: {}", raw);
            return null;
        }
    }

    private LocalDateTime parseDateTime(String timeStr) {
        try {
            String normalized = timeStr.trim().replace("/", "-");
            if (normalized.length() == 16) {
                return LocalDateTime.parse(normalized, DATE_TIME_FORMATTER);
            } else if (normalized.length() == 19) {
                return LocalDateTime.parse(normalized, DATE_TIME_SECONDS_FORMATTER);
            }
            return LocalDateTime.parse(normalized);
        } catch (Exception e) {
            log.error("时间解析失败: {}", timeStr, e);
            return null;
        }
    }

    private String normalizeInterviewType(String raw) {
        String text = trimToNull(raw);
        if (text == null) {
            return "VIDEO";
        }
        String upper = text.toUpperCase(Locale.ROOT);
        return VALID_INTERVIEW_TYPES.contains(upper) ? upper : "VIDEO";
    }

    private int normalizeRoundNumber(Integer raw) {
        if (raw == null || raw < 1 || raw > 10) {
            return 1;
        }
        return raw;
    }

    private int parseRoundNumber(String text) {
        if (!StringUtils.hasText(text)) return 1;
        String trimmed = text.trim();
        if (trimmed.matches("\\d+")) {
            return normalizeRoundNumber(Integer.parseInt(trimmed));
        }
        Matcher matcher = ROUND_NUMBER_PATTERN.matcher(trimmed);
        if (matcher.find()) {
            String num = matcher.group();
            Integer mapped = CHINESE_NUMBERS.get(num);
            if (mapped != null) {
                return mapped;
            }
            String digits = num.replaceAll("\\D", "");
            if (!digits.isEmpty()) {
                return normalizeRoundNumber(Integer.parseInt(digits));
            }
        }
        return 1;
    }

    private String trimToNull(String value) {
        if (value == null) return null;
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private boolean isValidResult(CreateInterviewScheduleRequest result) {
        return result != null
                && StringUtils.hasText(result.getCompanyName())
                && StringUtils.hasText(result.getPosition())
                && result.getInterviewTime() != null;
    }

    /**
     * AI 结构化输出强类型映射载体（时间先用 String 接收再宽容解析，避免模型漏秒数导致反序列化失败）。
     */
    public record AiParsedSchedule(
            String companyName,
            String position,
            String interviewTime,
            String interviewType,
            String meetingLink,
            Integer roundNumber,
            String interviewer,
            String notes
    ) {
    }
}