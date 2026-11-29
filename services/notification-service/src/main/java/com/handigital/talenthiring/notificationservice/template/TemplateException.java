package com.handigital.talenthiring.notificationservice.template;

/**
 * A template could not be loaded, resolved or rendered. The message names the
 * template and, where relevant, a variable — never template source, rendered
 * text or a variable value — so it is safe to log and to store.
 */
public class TemplateException extends RuntimeException {

    public enum Code {
        /** A template file or definition breaks a structural or security rule (load time). */
        INVALID_TEMPLATE,
        /** No template matches the key, owner chain and locale chain (and version, if requested). */
        TEMPLATE_NOT_FOUND,
        /** The explicitly requested version exists but is inactive. */
        TEMPLATE_INACTIVE,
        /** A placeholder the template uses has no value. */
        MISSING_VARIABLE,
        /** A supplied variable is not declared by the template. */
        UNKNOWN_VARIABLE,
        /** A variable value is not allowed (wrong type, line break in a subject, token-like). */
        INVALID_VARIABLE_VALUE,
        /** The resolution request itself is malformed (key or locale). */
        INVALID_REQUEST
    }

    private final Code code;

    public TemplateException(Code code, String safeMessage) {
        super(code + ": " + safeMessage);
        this.code = code;
    }

    public Code getCode() {
        return code;
    }
}
