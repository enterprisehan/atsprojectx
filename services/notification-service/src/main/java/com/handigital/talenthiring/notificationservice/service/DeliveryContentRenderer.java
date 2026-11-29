package com.handigital.talenthiring.notificationservice.service;

import com.handigital.talenthiring.notificationservice.provider.DeliveryRequest;
import com.handigital.talenthiring.notificationservice.securelink.ResolvedSecureLink;
import com.handigital.talenthiring.notificationservice.securelink.SecureLinkReference;
import com.handigital.talenthiring.notificationservice.securelink.SecureLinkRules;
import com.handigital.talenthiring.notificationservice.securelink.SecureLinkService;
import com.handigital.talenthiring.notificationservice.securelink.StoredSecureLinks;
import com.handigital.talenthiring.notificationservice.template.RenderedContent;
import com.handigital.talenthiring.notificationservice.template.TemplateDefinition;
import com.handigital.talenthiring.notificationservice.template.TemplateException;
import com.handigital.talenthiring.notificationservice.template.TemplateRenderer;
import com.handigital.talenthiring.notificationservice.template.TemplateResolver;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

import java.util.HashMap;
import java.util.Map;

/**
 * Builds the message for one delivery, just before the provider is called:
 * resolves the notification's template, resolves its secure links through
 * SecureLinkService (the owning service is asked for the transient link only
 * now), and renders. Nothing it produces is stored, cached or logged — the
 * rendered content and any resolved link live only for this one provider call.
 *
 * A type with neither a template nor a secure-link rule (infrastructure test
 * types) keeps the pre-template behaviour: no content, and its stored data is
 * not interpreted. Every other problem is
 * thrown as a TemplateException or SecureLinkException, whose messages are
 * safe to store on the delivery attempt.
 */
@Component
public class DeliveryContentRenderer {

    private final TemplateResolver templateResolver;
    private final TemplateRenderer templateRenderer;
    private final SecureLinkService secureLinkService;
    private final SecureLinkRules secureLinkRules;
    private final JsonMapper jsonMapper;

    public DeliveryContentRenderer(TemplateResolver templateResolver, TemplateRenderer templateRenderer,
                                   SecureLinkService secureLinkService, SecureLinkRules secureLinkRules,
                                   JsonMapper jsonMapper) {
        this.templateResolver = templateResolver;
        this.templateRenderer = templateRenderer;
        this.secureLinkService = secureLinkService;
        this.secureLinkRules = secureLinkRules;
        this.jsonMapper = jsonMapper;
    }

    /**
     * @return the rendered content, or null when the type has neither a template nor a secure-link rule
     */
    public DeliveryRequest.Content render(String tenantId, String notificationType, Integer templateVersion,
                                          Map<String, Object> variables, String storedSecureLinks) {
        boolean requiresLinks = !secureLinkRules.forType(notificationType).isEmpty();

        TemplateDefinition template;
        try {
            template = templateResolver.resolve(tenantId, notificationType, null, templateVersion);
        } catch (TemplateException missing) {
            if (missing.getCode() == TemplateException.Code.TEMPLATE_NOT_FOUND && !requiresLinks) {
                return null;
            }
            throw missing;
        }

        Map<String, SecureLinkReference> references = StoredSecureLinks.parse(jsonMapper, storedSecureLinks);

        Map<String, ResolvedSecureLink> links =
                secureLinkService.resolveForTemplate(tenantId, notificationType, references);
        Map<String, Object> values = new HashMap<>(variables == null ? Map.of() : variables);
        for (String name : links.keySet()) {
            if (values.containsKey(name)) {
                // A stored variable may never stand in for (or shadow) a secure link.
                throw new TemplateException(TemplateException.Code.INVALID_VARIABLE_VALUE,
                        template.describe() + ": variable '" + name + "' is reserved for a secure link");
            }
        }
        values.putAll(links);

        RenderedContent rendered = templateRenderer.render(template, values);
        return new DeliveryRequest.Content(rendered.subject(), rendered.textBody());
    }
}
