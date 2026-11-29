package com.handigital.talenthiring.candidateservice.dto.export;

import java.util.List;

/**
 * Encapsulates the output of a candidate export operation.
 *
 * @param data       The UTF-8 encoded CSV bytes
 * @param totalRows  The total number of matching candidate rows exported
 * @param missingIds The list of explicitly requested candidate IDs that were not found
 */
public record ExportResult(
        byte[] data,
        long totalRows,
        List<Integer> missingIds
) {
}
