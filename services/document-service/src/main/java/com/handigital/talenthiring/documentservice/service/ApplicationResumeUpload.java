package com.handigital.talenthiring.documentservice.service;

import java.util.UUID;

/**
 * Outcome of the internal application-resume upload: the resume's document
 * id, and whether this call was a replay — the same bytes already stored for
 * the same tenant and application, returned without writing anything (HTTP
 * 200) — rather than a new upload (HTTP 201).
 */
public record ApplicationResumeUpload(UUID documentId, boolean replayed) {
}
