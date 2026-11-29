package com.handigital.talenthiring.candidateservice.dto.search;

import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

@Component
public class CandidateSearchCriteriaParser {

    public record ExperienceRange(
            Double min,
            Double max,
            boolean minExclusive
    ) {
    }

    public CandidateSearchCriteria parse(
            String q,
            String recruiter,
            String client,
            String ids,
            String experienceBand,
            Double experienceMin,
            Double experienceMax,
            int page,
            int size
    ) {
        if (page < 0) {
            throw new IllegalArgumentException(
                    "Page must be greater than or equal to 0"
            );
        }

        if (size <= 0) {
            throw new IllegalArgumentException(
                    "Size must be greater than 0"
            );
        }

        ExperienceRange range = resolveExperienceRange(
                experienceBand,
                experienceMin,
                experienceMax
        );

        Collection<Integer> candidateIds = parseCandidateIds(ids);

        return new CandidateSearchCriteria(
                q,
                recruiter,
                client,
                candidateIds,
                experienceBand,
                range.min(),
                range.max(),
                range.minExclusive(),
                page,
                size
        );
    }

    public ExperienceRange resolveExperienceRange(
            String experienceBand,
            Double experienceMin,
            Double experienceMax
    ) {
        if (experienceBand != null && !experienceBand.isBlank()) {

            String band = experienceBand.trim().toLowerCase();

            ExperienceRange range = switch (band) {
                case "fresher" -> new ExperienceRange(0.0, 2.0, false);
                case "2-5" -> new ExperienceRange(2.0, 5.0, true);
                case "5-8" -> new ExperienceRange(5.0, 8.0, true);
                case "8-12" -> new ExperienceRange(8.0, 12.0, true);
                case "12-plus" -> new ExperienceRange(12.0, null, true);
                default -> null;
            };

            if (range != null) {
                Double effectiveMin = experienceMin != null ? experienceMin : range.min();
                boolean effectiveMinExclusive = experienceMin != null ? false : range.minExclusive();
                Double effectiveMax = experienceMax != null ? experienceMax : range.max();

                validateExperienceRange(effectiveMin, effectiveMax);

                return new ExperienceRange(
                        effectiveMin,
                        effectiveMax,
                        effectiveMinExclusive
                );
            }
        }

        validateExperienceRange(experienceMin, experienceMax);

        return new ExperienceRange(
                experienceMin,
                experienceMax,
                false
        );
    }

    public void validateExperienceRange(Double min, Double max) {
        if (min != null && max != null && min > max) {
            throw new IllegalArgumentException(
                    "Experience minimum cannot be greater than maximum"
            );
        }
    }

    public Collection<Integer> parseCandidateIds(String ids) {
        if (ids == null || ids.isBlank()) {
            return null;
        }

        List<Integer> result = new ArrayList<>();

        for (String value : ids.split(",")) {
            String trimmed = value.trim();

            if (trimmed.isEmpty()) {
                continue;
            }

            try {
                result.add(Integer.valueOf(trimmed));
            } catch (NumberFormatException exception) {
                throw new IllegalArgumentException(
                        "Invalid candidate id: " + trimmed
                );
            }
        }

        return result;
    }
}
