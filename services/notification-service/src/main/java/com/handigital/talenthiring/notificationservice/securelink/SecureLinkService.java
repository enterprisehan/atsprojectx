package com.handigital.talenthiring.notificationservice.securelink;

import com.handigital.talenthiring.notificationservice.securelink.SecureLinkException.Code;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * The only way to turn stored secure-link references into usable links.
 *
 * For one notification it checks that the references are exactly the links
 * its type requires, each naming that link's registered resolver; asks the
 * resolver for the transient URL; checks the URL against the link's
 * ResolvedUrlPolicy; and only then hands out ResolvedSecureLinks keyed by the
 * template variable each fills. Nothing is stored, cached or logged except
 * the outcome code: never a reference value, URL or token.
 *
 * Resolving happens per delivery (the later dispatcher integration); the
 * result lives only as long as that render.
 */
public class SecureLinkService {

    private static final Logger log = LoggerFactory.getLogger(SecureLinkService.class);

    private final SecureLinkRules rules;
    private final Map<String, SecureLinkResolver> resolvers;

    public SecureLinkService(SecureLinkRules rules, List<SecureLinkResolver> resolvers) {
        this.rules = rules;
        Map<String, SecureLinkResolver> byName = resolvers.stream()
                .collect(Collectors.toMap(SecureLinkResolver::name, Function.identity(), (a, b) -> {
                    throw new IllegalStateException("Two SecureLinkResolvers are named " + a.name());
                }));
        for (String name : byName.keySet()) {
            if (!rules.isRegisteredResolver(name)) {
                throw new IllegalStateException("SecureLinkResolver " + name + " is not named by any secure link rule");
            }
        }
        this.resolvers = Map.copyOf(byName);
    }

    /**
     * Resolves every secure link a notification needs.
     *
     * @param references the stored references, by link name (empty or null when none)
     * @return transient links keyed by the template variable each fills
     */
    public Map<String, ResolvedSecureLink> resolveForTemplate(String tenantId, String notificationType,
                                                              Map<String, SecureLinkReference> references) {
        Map<String, SecureLinkReference> supplied = references == null ? Map.of() : references;
        Map<String, SecureLinkRule> required = rules.forType(notificationType);

        for (Map.Entry<String, SecureLinkReference> entry : supplied.entrySet()) {
            SecureLinkReference reference = entry.getValue();
            if (reference == null || !entry.getKey().equals(reference.linkName())) {
                throw new SecureLinkException(Code.INVALID_REFERENCE, "secure link entry does not match its name");
            }
            if (!rules.isRegisteredResolver(reference.resolver())) {
                throw failure(Code.UNSUPPORTED_RESOLVER, reference.linkName(),
                        "resolver is not registered for any notification type");
            }
            SecureLinkRule rule = required.get(reference.linkName());
            if (rule == null) {
                throw failure(Code.LINK_SET_MISMATCH, reference.linkName(), "is not a link of " + notificationType);
            }
            if (!rule.resolver().equals(reference.resolver())) {
                throw failure(Code.RESOLVER_MISMATCH, reference.linkName(),
                        "must be resolved by " + rule.resolver() + " for " + notificationType);
            }
        }
        for (String linkName : required.keySet()) {
            if (!supplied.containsKey(linkName)) {
                throw failure(Code.LINK_SET_MISMATCH, linkName, "is required by " + notificationType);
            }
        }

        Map<String, ResolvedSecureLink> resolved = new HashMap<>();
        for (SecureLinkRule rule : required.values()) {
            SecureLinkReference reference = supplied.get(rule.linkName());
            String url = resolveUrl(tenantId, rule, reference);
            try {
                rule.urlPolicy().check(url);
            } catch (SecureLinkException rejected) {
                log.warn("Secure link {} via {} refused: {}", rule.linkName(), rule.resolver(), rejected.getCode());
                throw rejected;
            }
            resolved.put(rule.templateVariable(), new ResolvedSecureLink(rule.linkName(), rule.templateVariable(), url));
        }
        return Map.copyOf(resolved);
    }

    private String resolveUrl(String tenantId, SecureLinkRule rule, SecureLinkReference reference) {
        SecureLinkResolver resolver = resolvers.get(rule.resolver());
        if (resolver == null) {
            throw failure(Code.RESOLVER_UNAVAILABLE, rule.linkName(), "resolver " + rule.resolver() + " is not deployed");
        }
        String url;
        try {
            url = resolver.resolve(tenantId, reference.linkName(), reference.linkRef());
        } catch (SecureLinkException notAvailable) {
            if (notAvailable.getCode() == Code.LINK_NOT_AVAILABLE) {
                throw failure(Code.LINK_NOT_AVAILABLE, rule.linkName(),
                        "resolver " + rule.resolver() + " reports the link is no longer available");
            }
            throw failure(Code.LINK_NOT_RESOLVED, rule.linkName(),
                    "resolver " + rule.resolver() + " failed (" + notAvailable.getCode() + ")");
        } catch (RuntimeException exception) {
            // Only the type: a resolver's message could carry the URL or token.
            throw failure(Code.LINK_NOT_RESOLVED, rule.linkName(),
                    "resolver " + rule.resolver() + " failed (" + exception.getClass().getSimpleName() + ")");
        }
        if (url == null || url.isBlank()) {
            throw failure(Code.LINK_NOT_RESOLVED, rule.linkName(), "resolver " + rule.resolver() + " returned no link");
        }
        return url;
    }

    private static SecureLinkException failure(Code code, String linkName, String reason) {
        log.warn("Secure link {} not resolved: {}", linkName, code);
        return new SecureLinkException(code, "secure link '" + linkName + "' " + reason);
    }
}
