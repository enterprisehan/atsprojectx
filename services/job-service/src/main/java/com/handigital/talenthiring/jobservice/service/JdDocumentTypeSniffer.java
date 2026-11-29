package com.handigital.talenthiring.jobservice.service;

/**
 * Guesses a JD document's content type/extension from its magic bytes. The
 * inline-JD field has no filename/content-type field of its own (matching
 * candidate-service's resume upload), so this is the only information
 * available to label the document uploaded to Document Service.
 */
final class JdDocumentTypeSniffer {

    private JdDocumentTypeSniffer() {
    }

    static DocumentType sniff(byte[] data) {
        if (startsWith(data, new byte[]{'%', 'P', 'D', 'F', '-'})) {
            return new DocumentType("application/pdf", "pdf");
        }

        if (startsWith(data, new byte[]{
                (byte) 0xD0, (byte) 0xCF, (byte) 0x11, (byte) 0xE0,
                (byte) 0xA1, (byte) 0xB1, (byte) 0x1A, (byte) 0xE1
        })) {
            return new DocumentType("application/msword", "doc");
        }

        if (startsWith(data, new byte[]{'P', 'K', 0x03, 0x04}) && isDocx(data)) {
            return new DocumentType(
                    "application/vnd.openxmlformats-officedocument.wordprocessingml.document", "docx"
            );
        }

        if (isPrintableText(data)) {
            return new DocumentType("text/plain", "txt");
        }

        return new DocumentType("application/octet-stream", "bin");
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

    record DocumentType(String mediaType, String extension) {
    }
}
