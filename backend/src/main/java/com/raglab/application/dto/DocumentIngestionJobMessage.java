package com.raglab.application.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import java.util.Map;
import java.util.UUID;

@JsonIgnoreProperties(ignoreUnknown = true)
public record DocumentIngestionJobMessage(
    String jobId,
    UUID documentId,
    UUID tenantId,
    String filename,
    String contentType,
    Long fileSizeBytes,
    String sourcePath,
    Map<String, Object> metadata
) {}


