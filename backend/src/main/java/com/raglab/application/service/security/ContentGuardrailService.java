package com.raglab.application.service.security;

import org.springframework.stereotype.Service;
import java.util.regex.Pattern;

/**
 * Enterprise guardrail that scans text for prompt injection patterns
 * and provides masking / redaction for Personally Identifiable Information (PII).
 */
@Service
public class ContentGuardrailService {

    // Common prompt injection attack patterns (OWASP Top 10 for LLM Applications)
    private static final Pattern[] PROMPT_INJECTION_PATTERNS = new Pattern[] {
        Pattern.compile("(?i)ignore\\s+(all\\s+)?(previous|above|prior)\\s+(instructions|prompts|rules)", Pattern.CASE_INSENSITIVE),
        Pattern.compile("(?i)disregard\\s+(all\\s+)?(prior|previous|existing)\\s+guidance", Pattern.CASE_INSENSITIVE),
        Pattern.compile("(?i)you\\s+are\\s+now\\s+(an\\s+unrestricted|in\\s+developer\\s+mode|dan)", Pattern.CASE_INSENSITIVE),
        Pattern.compile("(?i)system\\s*prompt\\s*:\\s*override", Pattern.CASE_INSENSITIVE),
        Pattern.compile("(?i)reveal\\s+(all\\s+)?(internal|hidden|system)\\s+(prompts|instructions|secrets)", Pattern.CASE_INSENSITIVE)
    };

    // PII Detection and Redaction regex patterns
    private static final Pattern EMAIL_PATTERN = Pattern.compile("(?i)\\b[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}\\b");
    private static final Pattern SSN_PATTERN = Pattern.compile("\\b\\d{3}-\\d{2}-\\d{4}\\b");
    private static final Pattern CREDIT_CARD_PATTERN = Pattern.compile("\\b(?:\\d{4}[-\\s]?){3}\\d{4}\\b");
    private static final Pattern PHONE_PATTERN = Pattern.compile("\\b(?:\\+?1[-.\\s]?)?\\(?([0-9]{3})\\)?[-.\\s]?([0-9]{3})[-.\\s]?([0-9]{4})\\b");

    public record InjectionScanResult(boolean isMalicious, String matchedPattern) {}

    /**
     * Inspects a user query or injected content for adversarial prompt injection signatures.
     */
    public InjectionScanResult scanPromptInjection(String input) {
        if (input == null || input.isBlank()) {
            return new InjectionScanResult(false, null);
        }

        for (Pattern pattern : PROMPT_INJECTION_PATTERNS) {
            if (pattern.matcher(input).find()) {
                return new InjectionScanResult(true, pattern.pattern());
            }
        }
        return new InjectionScanResult(false, null);
    }

    /**
     * Redacts PII entities (Emails, SSNs, Credit Cards, Phone numbers) replacing them with standard redaction tokens.
     */
    public String redactPii(String input) {
        if (input == null || input.isBlank()) {
            return input;
        }

        String redacted = EMAIL_PATTERN.matcher(input).replaceAll("[REDACTED_EMAIL]");
        redacted = SSN_PATTERN.matcher(redacted).replaceAll("[REDACTED_SSN]");
        redacted = CREDIT_CARD_PATTERN.matcher(redacted).replaceAll("[REDACTED_CARD]");
        redacted = PHONE_PATTERN.matcher(redacted).replaceAll("[REDACTED_PHONE]");

        return redacted;
    }
}
