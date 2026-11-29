package com.handigital.talenthiring.notificationservice.template;

import java.util.List;

/**
 * Where template definitions come from. The resolver depends on this
 * interface only, so the classpath catalog of this phase can later be joined
 * or replaced by a database-backed one (tenant overrides managed at runtime)
 * without changing resolution or rendering.
 *
 * Every definition a catalog returns has passed TemplateValidator, and the
 * catalog guarantees uniqueness of (owner, key, version, locale) and at most
 * one default version per (owner, key, locale).
 */
public interface TemplateCatalog {

    /**
     * All versions — active or not — of this template for exactly this owner
     * (tenantId, or null for the platform) and exactly this locale.
     */
    List<TemplateDefinition> find(String tenantId, String key, String locale);
}
