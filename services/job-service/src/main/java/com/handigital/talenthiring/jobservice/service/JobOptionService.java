package com.handigital.talenthiring.jobservice.service;

import com.handigital.talenthiring.jobservice.dto.option.JobOptionDtos.CategoryResponse;
import com.handigital.talenthiring.jobservice.dto.option.JobOptionDtos.CreateOptionRequest;
import com.handigital.talenthiring.jobservice.dto.option.JobOptionDtos.OptionResponse;
import com.handigital.talenthiring.jobservice.dto.option.JobOptionDtos.UpdateOptionRequest;
import com.handigital.talenthiring.jobservice.dto.option.JobOptionDtos.UsageResponse;
import com.handigital.talenthiring.jobservice.entity.JobOption;
import com.handigital.talenthiring.jobservice.entity.JobOptionCategory;
import com.handigital.talenthiring.jobservice.exception.InvalidRequestParameterException;
import com.handigital.talenthiring.jobservice.exception.JobOptionConflictException;
import com.handigital.talenthiring.jobservice.exception.JobOptionNotFoundException;
import com.handigital.talenthiring.jobservice.repository.JobOptionCategoryRepository;
import com.handigital.talenthiring.jobservice.repository.JobOptionRepository;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * The tenant's configurable business options for requirements (V19): read,
 * create, edit, activate / deactivate. Admin / Management manage them without
 * code changes; jobs reference them by id and APIs by immutable code.
 *
 * <p>Safety rules:
 * <ul>
 *   <li>Options are never deleted (also enforced by a database trigger).</li>
 *   <li>Attributes are validated against the category's {@code attribute_schema}.</li>
 *   <li>An attribute marked {@code immutableWhenReferenced} cannot change once a job
 *       uses the option (it would silently reinterpret saved jobs).</li>
 *   <li>Changing a {@code behavioural} attribute of an option in use needs an explicit
 *       acknowledgement; saved jobs are not revalidated or modified.</li>
 *   <li>A category required for freelancer jobs keeps at least one active option.</li>
 *   <li>A boolean attribute marked {@code exclusive} (V20: the notice-period defaults)
 *       is true on at most one option per tenant and category.</li>
 * </ul>
 */
@Service
public class JobOptionService {

    private static final Pattern CODE = Pattern.compile("^[A-Z][A-Z0-9_]{1,49}$");

    /**
     * A currency option's code IS the currency sent with budgets, offers and rate
     * cards, which the backends accept as any 3-letter code (decision D1).
     */
    private static final Pattern CURRENCY_CODE = Pattern.compile("^[A-Z]{3}$");
    static final String CURRENCY = "CURRENCY";

    /** The option is referenced by these jobs (open = ACTIVE or HOLD). */
    private static final String USAGE_SQL = """
            select count(*) as total, count(*) filter (where j.status in ('ACTIVE', 'HOLD')) as open
            from jobs j
            where j.tenant_id = ?
              and (j.pricing_model_option_id = ? or j.payment_basis_option_id = ? or j.engagement_type_option_id = ?
                   or exists (select 1 from job_availability_selections s where s.job_id = j.id and s.option_id = ?))
            """;

    /** Copies the default templates for every category the tenant has no option in yet. Idempotent. */
    private static final String PROVISION_SQL = """
            insert into job_options (id, tenant_id, category_code, code, label, description, sort_order,
                                     system_default, attributes)
            select gen_random_uuid(), ?, t.category_code, t.code, t.label, t.description, t.sort_order, true,
                   t.attributes
            from job_option_templates t
            where not exists (select 1 from job_options o
                              where o.tenant_id = ? and o.category_code = t.category_code)
            on conflict (tenant_id, category_code, code) do nothing
            """;

    private final JobOptionRepository optionRepository;
    private final JobOptionCategoryRepository categoryRepository;
    private final JdbcTemplate jdbcTemplate;

    public JobOptionService(JobOptionRepository optionRepository, JobOptionCategoryRepository categoryRepository,
                            JdbcTemplate jdbcTemplate) {
        this.optionRepository = optionRepository;
        this.categoryRepository = categoryRepository;
        this.jdbcTemplate = jdbcTemplate;
    }

    // ------------------------------------------------------------ provisioning

    /**
     * Gives a tenant the default options for any category it has none in (P2:
     * tenants created after V19). Safe to call concurrently and repeatedly.
     */
    @Transactional
    public void provisionDefaults(String tenantId) {
        requireTenant(tenantId);
        jdbcTemplate.update(PROVISION_SQL, tenantId, tenantId);
    }

    // ------------------------------------------------------------------- reads

    @Transactional(readOnly = true)
    public List<CategoryResponse> listCategories() {
        return categoryRepository.findAllByOrderBySortOrderAsc().stream()
                .map(c -> new CategoryResponse(c.getCode(), c.getLabel(), c.getDescription(), c.getSelection(),
                        c.isRequiredForFreelancer(), c.getSortOrder(), c.getAttributeSchema()))
                .toList();
    }

    /** Options grouped by category, in display order. Unknown category codes are a 400. */
    @Transactional(readOnly = true)
    public Map<String, List<OptionResponse>> listOptions(String tenantId, Collection<String> categories,
                                                         boolean includeInactive) {
        List<String> wanted = categories == null || categories.isEmpty()
                ? categoryRepository.findAllByOrderBySortOrderAsc().stream().map(JobOptionCategory::getCode).toList()
                : categories.stream().map(String::trim).filter(s -> !s.isEmpty()).distinct().toList();
        for (String code : wanted) {
            category(code);
        }
        Map<String, List<OptionResponse>> grouped = new LinkedHashMap<>();
        wanted.forEach(code -> grouped.put(code, new ArrayList<>()));
        optionRepository.findByTenantIdAndCategoryCodeInOrderByCategoryCodeAscSortOrderAscCodeAsc(tenantId, wanted)
                .stream()
                .filter(o -> includeInactive || o.isActive())
                .forEach(o -> grouped.get(o.getCategoryCode()).add(toResponse(o)));
        return grouped;
    }

    @Transactional(readOnly = true)
    public UsageResponse usage(String tenantId, String categoryCode, String code) {
        JobOption option = option(tenantId, categoryCode, code);
        long[] counts = usageCounts(option);
        return new UsageResponse(categoryCode, code, counts[1], counts[0]);
    }

    // ------------------------------------------------------------------ writes

    @Transactional
    public OptionResponse create(String tenantId, String categoryCode, CreateOptionRequest request,
                                 Integer userId) {
        provisionDefaults(tenantId);
        JobOptionCategory category = category(categoryCode);
        if (request.code() == null || !CODE.matcher(request.code()).matches()) {
            throw new InvalidRequestParameterException("code must be an upper-case letter followed by 1-49 "
                    + "upper-case letters, digits or underscores");
        }
        if (CURRENCY.equals(categoryCode) && !CURRENCY_CODE.matcher(request.code()).matches()) {
            throw new InvalidRequestParameterException("A currency code must be 3 upper-case letters (ISO 4217), e.g. AED");
        }
        if (optionRepository.existsByTenantIdAndCategoryCodeAndCode(tenantId, categoryCode, request.code())) {
            throw new JobOptionConflictException(JobOptionConflictException.DUPLICATE_CODE,
                    "Code " + request.code() + " already exists in " + categoryCode
                            + ". Codes are permanent; reactivate or edit the existing option.", List.of());
        }
        Map<String, Object> attributes = validateAttributes(tenantId, category, request.attributes());
        requireExclusive(tenantId, category, request.code(), attributes);
        JobOption option = new JobOption(tenantId, categoryCode, request.code(), request.label().trim(),
                blankToNull(request.description()), request.sortOrder() == null ? 0 : request.sortOrder(),
                attributes, userId);
        return toResponse(optionRepository.saveAndFlush(option));
    }

    @Transactional
    public OptionResponse update(String tenantId, String categoryCode, String code, UpdateOptionRequest request,
                                 Integer userId) {
        JobOptionCategory category = category(categoryCode);
        JobOption option = option(tenantId, categoryCode, code);
        if (option.getVersion() != request.version()) {
            throw new JobOptionConflictException(JobOptionConflictException.STALE_VERSION,
                    "Option " + code + " was changed by someone else (version " + option.getVersion()
                            + ", you sent " + request.version() + "). Reload it and try again.", List.of());
        }
        Map<String, Object> attributes = validateAttributes(tenantId, category, request.attributes());
        requireExclusive(tenantId, category, code, attributes);
        List<String> changedImmutable = changedKeys(category, option.getAttributes(), attributes,
                "immutableWhenReferenced");
        List<String> changedBehavioural = changedKeys(category, option.getAttributes(), attributes, "behavioural");
        if (!changedImmutable.isEmpty() || !changedBehavioural.isEmpty()) {
            long[] counts = usageCounts(option);
            List<String> impact = List.of("totalJobs=" + counts[0], "openJobs=" + counts[1]);
            if (counts[0] > 0 && !changedImmutable.isEmpty()) {
                throw new JobOptionConflictException(JobOptionConflictException.UNSAFE_CHANGE,
                        "Cannot change " + String.join(", ", changedImmutable) + " of " + code + ": " + counts[0]
                                + " job(s) use it and would silently change meaning. Create a new option and "
                                + "deactivate this one instead.", impact);
            }
            if (counts[0] > 0 && !changedBehavioural.isEmpty() && !Boolean.TRUE.equals(request.acknowledgeImpact())) {
                throw new JobOptionConflictException(JobOptionConflictException.IMPACT_ACKNOWLEDGEMENT_REQUIRED,
                        "Changing " + String.join(", ", changedBehavioural) + " of " + code + " affects "
                                + counts[0] + " job(s) (" + counts[1] + " open) the next time they are edited. "
                                + "Saved jobs are not changed. Send acknowledgeImpact=true to proceed.", impact);
            }
        }
        option.edit(request.label().trim(), blankToNull(request.description()),
                request.sortOrder() == null ? option.getSortOrder() : request.sortOrder(), attributes, userId);
        return toResponse(optionRepository.saveAndFlush(option));
    }

    @Transactional
    public OptionResponse setActive(String tenantId, String categoryCode, String code, boolean active,
                                    Integer userId) {
        JobOptionCategory category = category(categoryCode);
        JobOption option = option(tenantId, categoryCode, code);
        if (option.isActive() == active) {
            return toResponse(option);
        }
        if (!active && category.isRequiredForFreelancer()
                && optionRepository.countByTenantIdAndCategoryCodeAndActiveTrue(tenantId, categoryCode) <= 1) {
            throw new JobOptionConflictException(JobOptionConflictException.LAST_ACTIVE_OPTION,
                    categoryCode + " is required on every freelancer job, so its last active option cannot be "
                            + "deactivated. Add or activate another option first.", List.of());
        }
        option.setActive(active, userId);
        return toResponse(optionRepository.saveAndFlush(option));
    }

    // --------------------------------------------------- lookups for job writes

    /**
     * The tenant's option {@code code} in {@code categoryCode}, for a job being
     * saved. It must be active, unless it is the value the job already has
     * (an unchanged inactive value stays valid on edit).
     */
    public JobOption resolveForJob(String tenantId, String categoryCode, String code, JobOption currentValue) {
        JobOption option = optionRepository.findByTenantIdAndCategoryCodeAndCode(tenantId, categoryCode, code)
                .orElseThrow(() -> new InvalidRequestParameterException(
                        "Unknown " + categoryCode + " option: " + code));
        if (!option.isActive() && (currentValue == null || !currentValue.getId().equals(option.getId()))) {
            throw new InvalidRequestParameterException(categoryCode + " option " + code + " is inactive");
        }
        return option;
    }

    public JobOptionCategory category(String code) {
        return categoryRepository.findById(code == null ? "" : code)
                .orElseThrow(() -> new JobOptionNotFoundException("Unknown option category: " + code));
    }

    public List<JobOptionCategory> categories() {
        return categoryRepository.findAllByOrderBySortOrderAsc();
    }

    // --------------------------------------------------------------- helpers

    private JobOption option(String tenantId, String categoryCode, String code) {
        return optionRepository.findByTenantIdAndCategoryCodeAndCode(tenantId, categoryCode, code)
                .orElseThrow(() -> new JobOptionNotFoundException(
                        "Option " + code + " was not found in " + categoryCode + "."));
    }

    private long[] usageCounts(JobOption option) {
        return jdbcTemplate.queryForObject(USAGE_SQL, (rs, n) -> new long[]{rs.getLong("total"), rs.getLong("open")},
                option.getTenantId(), option.getId(), option.getId(), option.getId(), option.getId());
    }

    /**
     * Validates {@code attributes} against the category's attribute schema:
     * unknown keys, wrong types, values outside an enum, missing required keys
     * and option codes that do not exist in the tenant are all a 400.
     */
    /**
     * A boolean attribute marked {@code "exclusive": true} in the category schema
     * may be true on at most one option per tenant and category. Inactive options
     * count too, so reactivating one can never produce two. Setting it on a second
     * option is a 409 naming the option that holds it: clear it there first, then
     * set it here. Checks for one tenant and category are serialised by a
     * transaction-scoped advisory lock, and V20's partial unique indexes back this
     * up in the database. Other tenants are never consulted.
     */
    private void requireExclusive(String tenantId, JobOptionCategory category, String code,
                                  Map<String, Object> attributes) {
        List<String> claimed = new ArrayList<>();
        category.getAttributeSchema().forEach((key, rule) -> {
            if (rule instanceof Map<?, ?> r && Boolean.TRUE.equals(r.get("exclusive"))
                    && Boolean.TRUE.equals(attributes.get(key))) {
                claimed.add(key);
            }
        });
        if (claimed.isEmpty()) {
            return;
        }
        jdbcTemplate.queryForObject("select 1 from pg_advisory_xact_lock(hashtext(?))", Integer.class,
                "job_options_exclusive:" + tenantId + ":" + category.getCode());
        List<JobOption> others = optionRepository
                .findByTenantIdAndCategoryCodeInOrderByCategoryCodeAscSortOrderAscCodeAsc(tenantId,
                        List.of(category.getCode()))
                .stream().filter(o -> !o.getCode().equals(code)).toList();
        for (String key : claimed) {
            for (JobOption other : others) {
                if (Boolean.TRUE.equals(other.getAttributes().get(key))) {
                    Object label = category.getAttributeSchema().get(key) instanceof Map<?, ?> r ? r.get("label") : key;
                    throw new JobOptionConflictException(JobOptionConflictException.EXCLUSIVE_ATTRIBUTE_TAKEN,
                            "Only one " + category.getLabel() + " option can be \"" + label + "\"; "
                                    + other.getCode() + (other.isActive() ? "" : " (inactive)")
                                    + " already is. Clear it on " + other.getCode() + " first, then set it here.",
                            List.of("attribute=" + key, "heldBy=" + other.getCode()));
                }
            }
        }
    }

    @SuppressWarnings("unchecked")
    Map<String, Object> validateAttributes(String tenantId, JobOptionCategory category, Map<String, Object> input) {
        Map<String, Object> schema = category.getAttributeSchema();
        Map<String, Object> attributes = input == null ? new LinkedHashMap<>() : new LinkedHashMap<>(input);
        attributes.values().removeIf(Objects::isNull);
        for (String key : attributes.keySet()) {
            if (!schema.containsKey(key)) {
                throw new InvalidRequestParameterException("Unknown attribute " + key + " for " + category.getCode()
                        + ". Allowed: " + String.join(", ", schema.keySet()));
            }
        }
        for (Map.Entry<String, Object> entry : schema.entrySet()) {
            String key = entry.getKey();
            Map<String, Object> rule = entry.getValue() instanceof Map<?, ?> m ? (Map<String, Object>) m : Map.of();
            Object value = attributes.get(key);
            if (value == null) {
                if (Boolean.TRUE.equals(rule.get("required"))) {
                    throw new InvalidRequestParameterException("Attribute " + key + " is required for "
                            + category.getCode());
                }
                continue;
            }
            String type = String.valueOf(rule.get("type"));
            switch (type) {
                case "boolean" -> {
                    if (!(value instanceof Boolean)) {
                        throw new InvalidRequestParameterException("Attribute " + key + " must be true or false");
                    }
                }
                case "enum" -> {
                    Set<String> allowed = new java.util.LinkedHashSet<>();
                    if (rule.get("values") instanceof List<?> values) {
                        for (Object v : values) {
                            if (v instanceof Map<?, ?> vm && vm.get("code") != null) {
                                allowed.add(vm.get("code").toString());
                            }
                        }
                    }
                    if (!(value instanceof String s) || !allowed.contains(s)) {
                        throw new InvalidRequestParameterException("Attribute " + key + " must be one of "
                                + String.join(", ", allowed));
                    }
                }
                case "text" -> {
                    int max = rule.get("maxLength") instanceof Number n ? n.intValue() : 200;
                    if (!(value instanceof String text) || text.isBlank() || text.length() > max) {
                        throw new InvalidRequestParameterException("Attribute " + key + " must be text of 1-" + max
                                + " characters");
                    }
                    attributes.put(key, text.trim());
                }
                case "externalCode" -> {
                    if (!(value instanceof String s) || !CODE.matcher(s).matches()) {
                        throw new InvalidRequestParameterException("Attribute " + key
                                + " must be an upper-case code (e.g. HOURLY)");
                    }
                }
                case "optionCodes" -> {
                    if (!(value instanceof List<?> list)
                            || list.stream().anyMatch(v -> !(v instanceof String s) || !CODE.matcher(s).matches())) {
                        throw new InvalidRequestParameterException("Attribute " + key + " must be a list of codes");
                    }
                    List<String> codes = list.stream().map(Object::toString).distinct().toList();
                    String target = String.valueOf(rule.get("category"));
                    Set<String> known = new java.util.HashSet<>(optionRepository
                            .findByTenantIdAndCategoryCodeAndCodeIn(tenantId, target, codes).stream()
                            .map(JobOption::getCode).toList());
                    List<String> unknown = codes.stream().filter(c -> !known.contains(c)).toList();
                    if (!unknown.isEmpty()) {
                        throw new InvalidRequestParameterException("Attribute " + key + " names unknown " + target
                                + " option(s): " + String.join(", ", unknown));
                    }
                    attributes.put(key, codes);
                }
                default -> throw new IllegalStateException("Unsupported attribute type " + type + " in schema of "
                        + category.getCode());
            }
        }
        return attributes;
    }

    @SuppressWarnings("unchecked")
    private static List<String> changedKeys(JobOptionCategory category, Map<String, Object> before,
                                            Map<String, Object> after, String flag) {
        List<String> changed = new ArrayList<>();
        for (Map.Entry<String, Object> entry : category.getAttributeSchema().entrySet()) {
            Map<String, Object> rule = entry.getValue() instanceof Map<?, ?> m ? (Map<String, Object>) m : Map.of();
            if (Boolean.TRUE.equals(rule.get(flag))
                    && !Objects.equals(normalise(before.get(entry.getKey())), normalise(after.get(entry.getKey())))) {
                changed.add(entry.getKey());
            }
        }
        return changed;
    }

    /** false and absent mean the same for booleans; lists compare as sets. */
    private static Object normalise(Object value) {
        if (Boolean.FALSE.equals(value)) {
            return null;
        }
        if (value instanceof List<?> list) {
            return list.isEmpty() ? null : new java.util.TreeSet<>(list.stream().map(Object::toString).toList());
        }
        return value;
    }

    static OptionResponse toResponse(JobOption o) {
        return new OptionResponse(o.getCategoryCode(), o.getCode(), o.getLabel(), o.getDescription(),
                o.getSortOrder(), o.isActive(), o.isSystemDefault(), o.getAttributes(), o.getVersion(),
                o.getUpdatedAt());
    }

    private static void requireTenant(String tenantId) {
        if (tenantId == null || tenantId.isBlank()) {
            throw new IllegalStateException("No tenant on the request");
        }
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }
}
