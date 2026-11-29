package com.handigital.talenthiring.documentservice.service;

/**
 * A resume that ApplicationResumeIntake has decoded, structurally checked
 * (PDF or DOCX, no active content), named, hashed and malware-scanned. Only
 * code in this package can create one, so DocumentService#storeApplicationResume
 * can never be handed unchecked bytes. Never logged: toString() leaves out the
 * filename and the content.
 */
public final class ValidatedResume {

    private final String filename;
    private final String mediaType;
    private final byte[] content;
    private final String sha256;

    ValidatedResume(String filename, String mediaType, byte[] content, String sha256) {
        this.filename = filename;
        this.mediaType = mediaType;
        this.content = content;
        this.sha256 = sha256;
    }

    String filename() {
        return filename;
    }

    String mediaType() {
        return mediaType;
    }

    byte[] content() {
        return content;
    }

    String sha256() {
        return sha256;
    }

    @Override
    public String toString() {
        return "ValidatedResume[" + mediaType + ", " + content.length + " bytes, filename and content redacted]";
    }
}
