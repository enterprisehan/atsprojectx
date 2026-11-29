package com.handigital.talenthiring.jobservice.service;

import com.handigital.talenthiring.jobservice.dto.engagement.EngagementRequest;
import com.handigital.talenthiring.jobservice.dto.engagement.EngagementResponse;
import com.handigital.talenthiring.jobservice.entity.EmploymentType;
import com.handigital.talenthiring.jobservice.entity.Job;
import com.handigital.talenthiring.jobservice.entity.JobEngagementItem;
import com.handigital.talenthiring.jobservice.entity.JobOption;
import com.handigital.talenthiring.jobservice.entity.JobOptionCategory;
import com.handigital.talenthiring.jobservice.exception.InvalidRequestParameterException;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;

/**
 * Freelancer engagement details of a job (V19), validated against the tenant's
 * configured options. Which details are required is decided by data, not code:
 * a category's {@code required_for_freelancer} flag and the selected options'
 * attributes ({@code requiresHoursPerWeek}, {@code requiresMilestones},
 * {@code allowedPricingModels}, {@code budgetUnit}).
 *
 * <p>Every other employment type keeps its workflow: engagement details are
 * refused for it, and removed when a job stops being FREELANCER.
 */
@Service
public class JobEngagementService {

    static final String ATTR_BUDGET_UNIT = "budgetUnit";
    static final String ATTR_REQUIRES_HOURS = "requiresHoursPerWeek";
    static final String ATTR_REQUIRES_MILESTONES = "requiresMilestones";
    static final String ATTR_ALLOWS_MILESTONES = "allowsMilestones";
    static final String ATTR_ALLOWED_PRICING_MODELS = "allowedPricingModels";

    private static final BigDecimal HUNDRED = new BigDecimal("100");

    private final JobOptionService optionService;

    public JobEngagementService(JobOptionService optionService) {
        this.optionService = optionService;
    }

    /** The engagement, resolved and validated, ready to write onto a job. */
    public record Resolved(JobOption pricingModel, JobOption paymentBasis, JobOption engagementType,
                           List<JobOption> availability, String budgetUnit, EngagementRequest request) {
    }

    /**
     * Validates {@code request} for a job of {@code type} in {@code tenantId}.
     * Returns null when the job carries no engagement (not FREELANCER).
     *
     * @param current the job being edited, or null on create (its current option
     *                values stay valid even if since deactivated)
     */
    public Resolved resolve(String tenantId, EmploymentType type, EngagementRequest request, Job current,
                            BigDecimal maxBudget) {
        if (type != EmploymentType.FREELANCER) {
            if (request != null) {
                throw new InvalidRequestParameterException(
                        "engagement details apply only to FREELANCER jobs; this job is " + type + ".");
            }
            return null;
        }
        if (request == null) {
            throw new InvalidRequestParameterException("engagement details are required for a FREELANCER job.");
        }
        optionService.provisionDefaults(tenantId);

        Map<String, JobOptionCategory> categories = new LinkedHashMap<>();
        optionService.categories().forEach(c -> categories.put(c.getCode(), c));

        JobOption pricingModel = single(tenantId, categories.get(JobOptionCategory.PRICING_MODEL),
                request.pricingModel(), current == null ? null : current.getPricingModel());
        JobOption paymentBasis = single(tenantId, categories.get(JobOptionCategory.PAYMENT_BASIS),
                request.paymentBasis(), current == null ? null : current.getPaymentBasis());
        JobOption engagementType = single(tenantId, categories.get(JobOptionCategory.ENGAGEMENT_TYPE),
                request.engagementType(), current == null ? null : current.getEngagementType());
        List<JobOption> availability = multiple(tenantId, categories.get(JobOptionCategory.AVAILABILITY),
                request.availabilityOrEmpty(), current == null ? List.of() : current.getAvailability());

        if (pricingModel == null) {
            // The schema always requires PRICING_MODEL; guard in case it is ever made optional.
            throw new InvalidRequestParameterException("pricingModel is required for a FREELANCER job.");
        }
        if (paymentBasis != null && paymentBasis.getAttributes().get(ATTR_ALLOWED_PRICING_MODELS)
                instanceof List<?> allowed && !allowed.isEmpty() && !allowed.contains(pricingModel.getCode())) {
            throw new InvalidRequestParameterException("Payment basis " + paymentBasis.getCode()
                    + " is not available with pricing model " + pricingModel.getCode() + ".");
        }
        if (pricingModel.booleanAttribute(ATTR_REQUIRES_HOURS) && request.expectedHoursPerWeek() == null) {
            throw new InvalidRequestParameterException("expectedHoursPerWeek is required for pricing model "
                    + pricingModel.getCode() + ".");
        }
        if (blank(request.projectOverview())) {
            throw new InvalidRequestParameterException("projectOverview is required for a FREELANCER job.");
        }
        if (request.deliverablesOrEmpty().isEmpty()) {
            throw new InvalidRequestParameterException("At least one deliverable is required for a FREELANCER job.");
        }
        validateTimeline(request);
        validateMilestones(request, pricingModel, maxBudget);

        String budgetUnit = pricingModel.stringAttribute(ATTR_BUDGET_UNIT);
        if (budgetUnit == null) {
            throw new IllegalStateException("Pricing model " + pricingModel.getCode() + " has no budgetUnit");
        }
        return new Resolved(pricingModel, paymentBasis, engagementType, availability, budgetUnit, request);
    }

    /** Writes a resolved engagement (null = none) onto {@code job}; the caller has already cleared and flushed. */
    public void write(Job job, Resolved resolved) {
        if (resolved == null) {
            job.clearEngagement();
            return;
        }
        EngagementRequest r = resolved.request();
        job.applyEngagement(resolved.pricingModel(), resolved.paymentBasis(), resolved.engagementType(),
                resolved.budgetUnit(), r.expectedHoursPerWeek() == null ? null : r.expectedHoursPerWeek().shortValue(),
                trimToNull(r.projectOverview()), trimToNull(r.projectScope()), r.expectedStartDate(),
                r.expectedEndDate(), Boolean.TRUE.equals(r.engagementOngoing()) ? Boolean.TRUE : Boolean.FALSE,
                trimToNull(r.timezoneOverlap()), trimToNull(r.availabilityNotes()));
        resolved.availability().forEach(job::addAvailability);
        int sequence = 1;
        for (String text : r.deliverablesOrEmpty()) {
            job.addEngagementItem(JobEngagementItem.Type.DELIVERABLE, sequence++, text.trim());
        }
        sequence = 1;
        for (String text : r.acceptanceCriteriaOrEmpty()) {
            job.addEngagementItem(JobEngagementItem.Type.ACCEPTANCE_CRITERION, sequence++, text.trim());
        }
        sequence = 1;
        for (EngagementRequest.Milestone m : r.milestonesOrEmpty()) {
            job.addMilestone(sequence++, m.description().trim(), m.targetDate(), m.amount(), m.percentage(),
                    trimToNull(m.paymentConditions()));
        }
    }

    // ------------------------------------------------------------- read side

    /** Staff view of the engagement; null when the job has none. */
    public EngagementResponse toResponse(Job job) {
        if (!job.hasEngagement()) {
            return null;
        }
        return new EngagementResponse(
                ref(job.getPricingModel()), ref(job.getPaymentBasis()), ref(job.getEngagementType()),
                job.getAvailability().stream().map(JobEngagementService::ref).toList(),
                new EngagementResponse.UnitRef(job.getBudgetUnit(), unitLabel(job.getBudgetUnit())),
                job.getExpectedHoursPerWeek() == null ? null : job.getExpectedHoursPerWeek().intValue(),
                job.getProjectOverview(), job.getProjectScope(),
                job.engagementItemTexts(JobEngagementItem.Type.DELIVERABLE),
                job.engagementItemTexts(JobEngagementItem.Type.ACCEPTANCE_CRITERION),
                job.getMilestones().stream()
                        .map(m -> new EngagementResponse.Milestone(m.getSequenceNo(), m.getDescription(),
                                m.getTargetDate(), m.getAmount(), m.getPercentage(), m.getPaymentConditions()))
                        .toList(),
                job.getExpectedStartDate(), job.getExpectedEndDate(), job.getEngagementOngoing(),
                job.getTimezoneOverlap(), job.getAvailabilityNotes());
    }

    /**
     * The engagement as plain JSON for job_versions: option codes AND labels as
     * they are at save time, so history is unaffected by later renames.
     */
    public Map<String, Object> snapshot(Job job) {
        EngagementResponse e = toResponse(job);
        if (e == null) {
            return null;
        }
        Map<String, Object> s = new LinkedHashMap<>();
        s.put("pricingModel", optionSnapshot(e.pricingModel()));
        s.put("paymentBasis", optionSnapshot(e.paymentBasis()));
        s.put("engagementType", optionSnapshot(e.engagementType()));
        s.put("availability", e.availability().stream().map(JobEngagementService::optionSnapshot).toList());
        s.put("budgetUnit", Map.of("code", e.budgetUnit().code(), "label", e.budgetUnit().label()));
        s.put("expectedHoursPerWeek", e.expectedHoursPerWeek());
        s.put("projectOverview", e.projectOverview());
        s.put("projectScope", e.projectScope());
        s.put("deliverables", e.deliverables());
        s.put("acceptanceCriteria", e.acceptanceCriteria());
        List<Map<String, Object>> milestones = new ArrayList<>();
        for (EngagementResponse.Milestone m : e.milestones()) {
            Map<String, Object> ms = new LinkedHashMap<>();
            ms.put("sequence", m.sequence());
            ms.put("description", m.description());
            ms.put("targetDate", m.targetDate() == null ? null : m.targetDate().toString());
            ms.put("amount", m.amount() == null ? null : m.amount().toPlainString());
            ms.put("percentage", m.percentage() == null ? null : m.percentage().toPlainString());
            ms.put("paymentConditions", m.paymentConditions());
            milestones.add(ms);
        }
        s.put("milestones", milestones);
        s.put("expectedStartDate", e.expectedStartDate() == null ? null : e.expectedStartDate().toString());
        s.put("expectedEndDate", e.expectedEndDate() == null ? null : e.expectedEndDate().toString());
        s.put("engagementOngoing", e.engagementOngoing());
        s.put("timezoneOverlap", e.timezoneOverlap());
        s.put("availabilityNotes", e.availabilityNotes());
        return s;
    }

    // --------------------------------------------------------------- helpers

    private JobOption single(String tenantId, JobOptionCategory category, String code, JobOption current) {
        if (category == null) {
            return null;
        }
        if (blank(code)) {
            if (category.isRequiredForFreelancer()) {
                throw new InvalidRequestParameterException(fieldName(category) + " is required for a FREELANCER job.");
            }
            return null;
        }
        return optionService.resolveForJob(tenantId, category.getCode(), code.trim(), current);
    }

    private List<JobOption> multiple(String tenantId, JobOptionCategory category, List<String> codes,
                                     List<JobOption> current) {
        if (category == null) {
            return List.of();
        }
        if (codes.isEmpty() && category.isRequiredForFreelancer()) {
            throw new InvalidRequestParameterException(fieldName(category) + " is required for a FREELANCER job.");
        }
        List<JobOption> resolved = new ArrayList<>();
        for (String code : new LinkedHashSet<>(codes)) {
            JobOption existing = current.stream().filter(o -> o.getCode().equals(code.trim())).findFirst().orElse(null);
            resolved.add(optionService.resolveForJob(tenantId, category.getCode(), code.trim(), existing));
        }
        return resolved;
    }

    private static void validateTimeline(EngagementRequest r) {
        if (r.expectedStartDate() == null) {
            throw new InvalidRequestParameterException("expectedStartDate is required for a FREELANCER job.");
        }
        boolean ongoing = Boolean.TRUE.equals(r.engagementOngoing());
        if (ongoing == (r.expectedEndDate() != null)) {
            throw new InvalidRequestParameterException(
                    "Give either expectedEndDate or engagementOngoing=true for a FREELANCER job, not both or neither.");
        }
        if (r.expectedEndDate() != null && r.expectedEndDate().isBefore(r.expectedStartDate())) {
            throw new InvalidRequestParameterException("expectedEndDate cannot be earlier than expectedStartDate.");
        }
    }

    private static void validateMilestones(EngagementRequest r, JobOption pricingModel, BigDecimal maxBudget) {
        List<EngagementRequest.Milestone> milestones = r.milestonesOrEmpty();
        boolean required = pricingModel.booleanAttribute(ATTR_REQUIRES_MILESTONES);
        if (required && milestones.isEmpty()) {
            throw new InvalidRequestParameterException("At least one milestone is required for pricing model "
                    + pricingModel.getCode() + ".");
        }
        // V20 (decision D4): milestones only for a model configured to require or allow them.
        if (!required && !pricingModel.booleanAttribute(ATTR_ALLOWS_MILESTONES) && !milestones.isEmpty()) {
            throw new InvalidRequestParameterException("Pricing model " + pricingModel.getCode()
                    + " does not use milestones; remove them or choose a model that does.");
        }
        if (milestones.isEmpty()) {
            return;
        }
        boolean anyAmount = false;
        boolean anyPercentage = false;
        BigDecimal totalAmount = BigDecimal.ZERO;
        BigDecimal totalPercentage = BigDecimal.ZERO;
        for (EngagementRequest.Milestone m : milestones) {
            if ((m.amount() == null) == (m.percentage() == null)) {
                throw new InvalidRequestParameterException("Each milestone needs either an amount or a percentage.");
            }
            if (m.amount() != null) {
                anyAmount = true;
                totalAmount = totalAmount.add(m.amount());
            } else {
                anyPercentage = true;
                totalPercentage = totalPercentage.add(m.percentage());
            }
            if (m.targetDate() != null && m.targetDate().isBefore(r.expectedStartDate())) {
                throw new InvalidRequestParameterException("Milestone '" + m.description()
                        + "' is due before the expected start date.");
            }
        }
        if (anyAmount && anyPercentage) {
            throw new InvalidRequestParameterException(
                    "Use amounts for every milestone or percentages for every milestone, not a mix.");
        }
        if (anyPercentage && totalPercentage.compareTo(HUNDRED) != 0) {
            throw new InvalidRequestParameterException("Milestone percentages must add up to 100 (they add up to "
                    + totalPercentage.stripTrailingZeros().toPlainString() + ").");
        }
        if (anyAmount && maxBudget != null && "PROJECT".equals(pricingModel.stringAttribute(ATTR_BUDGET_UNIT))
                && totalAmount.compareTo(maxBudget) > 0) {
            throw new InvalidRequestParameterException("Milestone amounts add up to "
                    + totalAmount.toPlainString() + ", more than the maximum budget " + maxBudget.toPlainString() + ".");
        }
    }

    private String unitLabel(String unit) {
        if (unit == null) {
            return null;
        }
        try {
            Object rule = optionService.category(JobOptionCategory.PRICING_MODEL).getAttributeSchema()
                    .get(ATTR_BUDGET_UNIT);
            if (rule instanceof Map<?, ?> r && r.get("values") instanceof List<?> values) {
                for (Object v : values) {
                    if (v instanceof Map<?, ?> vm && unit.equals(String.valueOf(vm.get("code")))) {
                        return String.valueOf(vm.get("label"));
                    }
                }
            }
        } catch (RuntimeException ignored) {
            // fall back to the code
        }
        return unit;
    }

    private static String fieldName(JobOptionCategory category) {
        return switch (category.getCode()) {
            case JobOptionCategory.PRICING_MODEL -> "pricingModel";
            case JobOptionCategory.PAYMENT_BASIS -> "paymentBasis";
            case JobOptionCategory.ENGAGEMENT_TYPE -> "engagementType";
            case JobOptionCategory.AVAILABILITY -> "availability";
            default -> category.getCode();
        };
    }

    private static EngagementResponse.OptionRef ref(JobOption option) {
        return option == null ? null
                : new EngagementResponse.OptionRef(option.getCode(), option.getLabel(), option.isActive(),
                option.getAttributes());
    }

    private static Map<String, Object> optionSnapshot(EngagementResponse.OptionRef ref) {
        if (ref == null) {
            return null;
        }
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("code", ref.code());
        m.put("label", ref.label());
        return m;
    }

    private static boolean blank(String value) {
        return value == null || value.isBlank();
    }

    private static String trimToNull(String value) {
        return blank(value) ? null : value.trim();
    }
}
