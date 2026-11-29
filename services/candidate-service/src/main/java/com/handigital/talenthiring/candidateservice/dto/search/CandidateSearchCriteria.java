package com.handigital.talenthiring.candidateservice.dto.search;

import java.util.Collection;

/**
 * Encapsulates search and filter criteria for candidate queries and exports.
 */
public record CandidateSearchCriteria(
        String q,
        String recruiter,
        String client,
        Collection<Integer> ids,
        String experienceBand,
        Double experienceMin,
        Double experienceMax,
        boolean experienceMinExclusive,
        int page,
        int size
) {
    public static Builder builder() {
        return new Builder();
    }

    public static class Builder {
        private String q;
        private String recruiter;
        private String client;
        private Collection<Integer> ids;
        private String experienceBand;
        private Double experienceMin;
        private Double experienceMax;
        private boolean experienceMinExclusive;
        private int page = 0;
        private int size = 20;

        public Builder q(String q) {
            this.q = q;
            return this;
        }

        public Builder recruiter(String recruiter) {
            this.recruiter = recruiter;
            return this;
        }

        public Builder client(String client) {
            this.client = client;
            return this;
        }

        public Builder ids(Collection<Integer> ids) {
            this.ids = ids;
            return this;
        }

        public Builder experienceBand(String experienceBand) {
            this.experienceBand = experienceBand;
            return this;
        }

        public Builder experienceMin(Double experienceMin) {
            this.experienceMin = experienceMin;
            return this;
        }

        public Builder experienceMax(Double experienceMax) {
            this.experienceMax = experienceMax;
            return this;
        }

        public Builder experienceMinExclusive(boolean experienceMinExclusive) {
            this.experienceMinExclusive = experienceMinExclusive;
            return this;
        }

        public Builder page(int page) {
            this.page = page;
            return this;
        }

        public Builder size(int size) {
            this.size = size;
            return this;
        }

        public CandidateSearchCriteria build() {
            return new CandidateSearchCriteria(
                    q,
                    recruiter,
                    client,
                    ids,
                    experienceBand,
                    experienceMin,
                    experienceMax,
                    experienceMinExclusive,
                    page,
                    size
            );
        }
    }
}
