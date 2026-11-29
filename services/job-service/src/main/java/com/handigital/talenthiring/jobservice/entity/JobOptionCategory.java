package com.handigital.talenthiring.jobservice.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.hibernate.annotations.Immutable;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.util.Map;

/**
 * A system-defined category of business options (V19). Each category binds to a
 * job field and its validation, so categories are seeded by migration; the
 * options inside them are managed by Admin / Management (see {@link JobOption}).
 */
@Entity
@Immutable
@Table(name = "job_option_categories")
public class JobOptionCategory {

    public static final String PRICING_MODEL = "PRICING_MODEL";
    public static final String PAYMENT_BASIS = "PAYMENT_BASIS";
    public static final String ENGAGEMENT_TYPE = "ENGAGEMENT_TYPE";
    public static final String AVAILABILITY = "AVAILABILITY";

    @Id
    @Column(name = "code", length = 40)
    private String code;

    @Column(name = "label", nullable = false, length = 100)
    private String label;

    @Column(name = "description", length = 500)
    private String description;

    @Column(name = "selection", nullable = false, length = 10)
    private String selection;

    @Column(name = "required_for_freelancer", nullable = false)
    private boolean requiredForFreelancer;

    @Column(name = "sort_order", nullable = false)
    private int sortOrder;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "attribute_schema", nullable = false, columnDefinition = "jsonb")
    private Map<String, Object> attributeSchema;

    protected JobOptionCategory() {
    }

    public String getCode() {
        return code;
    }

    public String getLabel() {
        return label;
    }

    public String getDescription() {
        return description;
    }

    public String getSelection() {
        return selection;
    }

    public boolean isMultiple() {
        return "MULTIPLE".equals(selection);
    }

    public boolean isRequiredForFreelancer() {
        return requiredForFreelancer;
    }

    public int getSortOrder() {
        return sortOrder;
    }

    public Map<String, Object> getAttributeSchema() {
        return attributeSchema == null ? Map.of() : attributeSchema;
    }
}
