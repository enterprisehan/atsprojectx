package com.handigital.talenthiring.candidateservice.service;

/**
 * Guesses a resume's content type/extension from its magic bytes, and builds
 * a filesystem-safe display name from a candidate's name. The existing
 * frontend contract sends resumes as raw Base64 with no filename/content-type
 * field, so this is the only information available to label the document
 * uploaded to Document Service (or, for the legacy BYTEA fallback download
 * path, to build a response header).
 *
 * Shared by {@link CandidateServiceImpl} (new uploads) and
 * {@link CandidateResumeMigrationService} (migrating existing BYTEA rows) so
 * both label a resume identically.
 */
final class ResumeTypeSniffer {

    private ResumeTypeSniffer() {
    }

    static ResumeType sniff(byte[] data) {

        if (startsWith(data, new byte[]{
                '%', 'P', 'D', 'F', '-'
        })) {
            return new ResumeType("application/pdf", "pdf");
        }

        if (startsWith(data, new byte[]{
                (byte) 0xD0, (byte) 0xCF, (byte) 0x11, (byte) 0xE0,
                (byte) 0xA1, (byte) 0xB1, (byte) 0x1A, (byte) 0xE1
        })) {
            return new ResumeType("application/msword", "doc");
        }

        if (startsWith(data, new byte[]{'P', 'K', 0x03, 0x04}) && isDocx(data)) {
            return new ResumeType(
                    "application/vnd.openxmlformats-officedocument.wordprocessingml.document", "docx"
            );
        }

        if (isPrintableText(data)) {
            return new ResumeType("text/plain", "txt");
        }

        return new ResumeType("application/octet-stream", "bin");
    }

    static String buildSafeResumeName(String name) {
        if (name == null || name.isBlank()) {
            return "candidate_resume";
        }

        String safeName = name
                .replaceAll("[^a-zA-Z0-9._-]", "_")
                .replaceAll("_+", "_")
                .replaceAll("^[_\\.]+|[_\\.]+$", "");

        if (safeName.isBlank()) {
            return "candidate";
        }

        return safeName;
    }

    private static boolean startsWith(byte[] data, byte[] signature) {
        if (data.length < signature.length) {
            return false;
        }
        for (int i = 0; i < signature.length; i++) {
            if (data[i] != signature[i]) {
                return false;
            }
        }
        return true;
    }

    private static boolean isDocx(byte[] data) {
        try (java.util.zip.ZipInputStream zipInputStream =
                     new java.util.zip.ZipInputStream(new java.io.ByteArrayInputStream(data))) {

            boolean hasContentTypes = false;
            boolean hasDocumentXml = false;
            java.util.zip.ZipEntry entry;

            while ((entry = zipInputStream.getNextEntry()) != null) {
                String name = entry.getName();
                if ("[Content_Types].xml".equals(name)) {
                    hasContentTypes = true;
                }
                if ("word/document.xml".equals(name)) {
                    hasDocumentXml = true;
                }
                if (hasContentTypes && hasDocumentXml) {
                    return true;
                }
            }
            return false;
        } catch (java.io.IOException ex) {
            return false;
        }
    }

    private static boolean isPrintableText(byte[] data) {
        if (data.length == 0) {
            return false;
        }

        int printable = 0;
        for (byte value : data) {
            int unsigned = value & 0xFF;
            if (unsigned == 9 || unsigned == 10 || unsigned == 13
                    || (unsigned >= 32 && unsigned <= 126)) {
                printable++;
            }
        }

        return ((double) printable / data.length) >= 0.95;
    }

    record ResumeType(String mediaType, String extension) {
    }
}
