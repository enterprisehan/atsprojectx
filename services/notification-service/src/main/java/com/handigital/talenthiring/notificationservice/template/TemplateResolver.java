package com.handigital.talenthiring.notificationservice.template;

import com.handigital.talenthiring.notificationservice.template.TemplateException.Code;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;

/**
 * Picks the one template to render, deterministically.
 *
 * Owners are tried tenant first, then platform; within an owner, locales are
 * tried most specific first: the requested tag ("en-IN"), its language
 * ("en"), then the configured default locale. The first (owner, locale) slot
 * that has an answer wins:
 *
 *   no version requested → that slot's default version (active by
 *     construction); a slot without one is skipped.
 *   explicit version     → exactly that version: an active one is returned,
 *     an inactive one is refused (TEMPLATE_INACTIVE). A slot without that
 *     version is skipped. Never another version — if no slot has it, the
 *     answer is TEMPLATE_NOT_FOUND even when other versions exist.
 */
public class TemplateResolver {

    private final TemplateCatalog catalog;
    private final String defaultLocale;

    public TemplateResolver(TemplateCatalog catalog, String defaultLocale) {
        String normalized = TemplateValidator.normalizeLocale(defaultLocale);
        if (normalized == null) {
            throw new IllegalStateException("notification.templates.default-locale must be a BCP 47 language tag");
        }
        this.catalog = catalog;
        this.defaultLocale = normalized;
    }

    /**
     * @param tenantId the caller's tenant, or null for platform templates only
     * @param version  an exact version, or null for the default version
     */
    public TemplateDefinition resolve(String tenantId, String key, String locale, Integer version) {
        if (key == null || !TemplateValidator.KEY.matcher(key).matches()) {
            throw new TemplateException(Code.INVALID_REQUEST, "template key is not valid");
        }
        if (version != null && version < 1) {
            throw new TemplateException(Code.INVALID_REQUEST, "template version must be positive");
        }
        List<String> locales = localeChain(locale);

        List<String> owners = new ArrayList<>();
        if (tenantId != null) {
            owners.add(tenantId);
        }
        owners.add(null);

        for (String owner : owners) {
            for (String candidateLocale : locales) {
                List<TemplateDefinition> slot = catalog.find(owner, key, candidateLocale);
                Optional<TemplateDefinition> match = version == null
                        ? slot.stream().filter(TemplateDefinition::defaultVersion).findFirst()
                        : slot.stream().filter(t -> t.version() == version).findFirst();
                if (match.isPresent()) {
                    TemplateDefinition template = match.get();
                    if (!template.active()) {
                        throw new TemplateException(Code.TEMPLATE_INACTIVE, template.describe() + " is inactive");
                    }
                    return template;
                }
            }
        }
        throw new TemplateException(Code.TEMPLATE_NOT_FOUND, "no template " + key
                + (version == null ? " default version" : " v" + version) + " for locale " + locales.getFirst());
    }

    /** Requested tag, its language, then the default locale — deduplicated, most specific first. */
    List<String> localeChain(String requested) {
        LinkedHashSet<String> chain = new LinkedHashSet<>();
        if (requested != null) {
            String normalized = TemplateValidator.normalizeLocale(requested);
            if (normalized == null) {
                throw new TemplateException(Code.INVALID_REQUEST, "locale is not a BCP 47 language tag");
            }
            String[] subtags = normalized.split("-");
            for (int length = subtags.length; length >= 1; length--) {
                chain.add(String.join("-", Arrays.copyOf(subtags, length)));
            }
        }
        chain.add(defaultLocale);
        return List.copyOf(chain);
    }
}
