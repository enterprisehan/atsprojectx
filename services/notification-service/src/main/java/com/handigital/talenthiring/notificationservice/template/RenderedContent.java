package com.handigital.talenthiring.notificationservice.template;

/**
 * The output of rendering one template: provider-neutral, independent of SMTP
 * or any other channel. htmlBody is null when the template has no HTML part.
 * Rendered text is recipient data, so toString() is redacted.
 */
public record RenderedContent(String subject, String textBody, String htmlBody) {

    @Override
    public String toString() {
        return "RenderedContent[redacted, html=" + (htmlBody != null) + "]";
    }
}
