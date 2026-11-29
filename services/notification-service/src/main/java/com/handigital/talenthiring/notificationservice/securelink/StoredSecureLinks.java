package com.handigital.talenthiring.notificationservice.securelink;

import com.handigital.talenthiring.notificationservice.securelink.SecureLinkException.Code;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

import java.util.HashMap;
import java.util.Map;

/**
 * Reads the notifications.secure_links JSON — {"review": {"resolver": ...,
 * "linkRef": ...}} — back into validated SecureLinkReferences. Anything else
 * (extra fields, a URL, a token) is refused as INVALID_REFERENCE, so a
 * tampered row can never smuggle a link into a delivery.
 */
public final class StoredSecureLinks {

    private StoredSecureLinks() {
    }

    public static Map<String, SecureLinkReference> parse(JsonMapper jsonMapper, String json) {
        if (json == null || json.isBlank()) {
            return Map.of();
        }
        Map<?, ?> raw;
        try {
            raw = jsonMapper.readValue(json, Map.class);
        } catch (JacksonException exception) {
            throw new SecureLinkException(Code.INVALID_REFERENCE, "stored secure links are not valid JSON");
        }
        Map<String, SecureLinkReference> references = new HashMap<>();
        for (Map.Entry<?, ?> entry : raw.entrySet()) {
            if (!(entry.getKey() instanceof String name) || !(entry.getValue() instanceof Map<?, ?> link)
                    || link.size() != 2
                    || !(link.get("resolver") instanceof String resolver)
                    || !(link.get("linkRef") instanceof String linkRef)) {
                throw new SecureLinkException(Code.INVALID_REFERENCE, "stored secure link has an unexpected shape");
            }
            references.put(name, new SecureLinkReference(resolver, name, linkRef));
        }
        return Map.copyOf(references);
    }
}
