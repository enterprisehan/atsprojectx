package com.handigital.talenthiring.notificationservice.template;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Templates packaged with the service: one JSON file per (owner, key,
 * version, locale), loaded and validated once at startup. Any invalid file —
 * malformed JSON, an unknown field, a broken rule, a duplicate or a second
 * default — fails startup. Errors name the file and rule, never its content.
 *
 * File format (all fields explicit; tenantId null or absent = platform):
 * <pre>
 * { "tenantId": null, "key": "SOME_KEY", "version": 1, "locale": "en",
 *   "active": true, "defaultVersion": true, "variables": ["name"],
 *   "subject": "...", "textBody": "...", "htmlBody": "..." }
 * </pre>
 * Read-only: nothing at runtime can add or change a template.
 */
public class ClasspathTemplateCatalog implements TemplateCatalog {

    private static final Logger log = LoggerFactory.getLogger(ClasspathTemplateCatalog.class);

    /** The file shape; anything else in a file is an unknown property and rejected. */
    record TemplateFile(String tenantId, String key, Integer version, String locale, Boolean active,
                        Boolean defaultVersion, List<String> variables, String subject, String textBody,
                        String htmlBody) {
    }

    private record Slot(String tenantId, String key, String locale) {
    }

    private final Map<Slot, List<TemplateDefinition>> templates;
    private final int size;

    public ClasspathTemplateCatalog(String locationPattern) {
        JsonMapper mapper = JsonMapper.builder()
                .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
                .enable(DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES)
                .build();

        Map<Slot, List<TemplateDefinition>> loaded = new HashMap<>();
        Set<String> identities = new HashSet<>();
        int count = 0;
        for (Resource resource : resources(locationPattern)) {
            String file = resource.getFilename();
            TemplateDefinition template = read(mapper, resource, file);
            TemplateValidator.validate(template);

            String identity = template.tenantId() + "|" + template.key() + "|" + template.version() + "|" + template.locale();
            if (!identities.add(identity)) {
                throw TemplateSyntax.invalid(template.describe(), "is defined more than once");
            }
            List<TemplateDefinition> slot = loaded.computeIfAbsent(
                    new Slot(template.tenantId(), template.key(), template.locale()), s -> new ArrayList<>());
            if (template.defaultVersion() && slot.stream().anyMatch(TemplateDefinition::defaultVersion)) {
                throw TemplateSyntax.invalid(template.describe(), "is a second default version for its key and locale");
            }
            slot.add(template);
            count++;
        }
        loaded.values().forEach(list -> list.sort(Comparator.comparingInt(TemplateDefinition::version)));
        loaded.replaceAll((slot, list) -> List.copyOf(list));
        this.templates = Map.copyOf(loaded);
        this.size = count;
        log.info("Loaded {} notification template(s)", count);
    }

    @Override
    public List<TemplateDefinition> find(String tenantId, String key, String locale) {
        return templates.getOrDefault(new Slot(tenantId, key, locale), List.of());
    }

    public int size() {
        return size;
    }

    private static Resource[] resources(String locationPattern) {
        try {
            Resource[] resources = new PathMatchingResourcePatternResolver().getResources(locationPattern);
            Arrays.sort(resources, Comparator.comparing(ClasspathTemplateCatalog::uri));
            return resources;
        } catch (IOException exception) {
            throw new TemplateException(TemplateException.Code.INVALID_TEMPLATE,
                    "template location could not be read");
        }
    }

    private static TemplateDefinition read(JsonMapper mapper, Resource resource, String file) {
        TemplateFile parsed;
        try (InputStream in = resource.getInputStream()) {
            parsed = mapper.readValue(in, TemplateFile.class);
        } catch (IOException | JacksonException exception) {
            // The parser's message can quote file content: report the file name only.
            throw TemplateSyntax.invalid("template file " + file, "is not a valid template file");
        }
        if (parsed == null || parsed.version() == null || parsed.active() == null || parsed.defaultVersion() == null) {
            throw TemplateSyntax.invalid("template file " + file, "must set version, active and defaultVersion");
        }
        return new TemplateDefinition(parsed.tenantId(), parsed.key(), parsed.version(), parsed.locale(),
                parsed.active(), parsed.defaultVersion(),
                parsed.variables() == null ? Set.of() : new HashSet<>(parsed.variables()),
                parsed.subject(), parsed.textBody(), parsed.htmlBody());
    }

    private static String uri(Resource resource) {
        try {
            return resource.getURI().toString();
        } catch (IOException exception) {
            return String.valueOf(resource.getFilename());
        }
    }
}
