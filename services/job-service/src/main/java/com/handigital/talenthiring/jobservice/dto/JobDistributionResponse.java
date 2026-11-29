package com.handigital.talenthiring.jobservice.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.handigital.talenthiring.jobservice.entity.JobDistribution;

import java.time.Instant;

public class JobDistributionResponse {

    private String channel;
    private String status;

    @JsonProperty("external_url")
    private String externalUrl;

    @JsonProperty("published_at")
    private Instant publishedAt;

    public JobDistributionResponse() {
    }

    public JobDistributionResponse(String channel, String status, String externalUrl, Instant publishedAt) {
        this.channel = channel;
        this.status = status;
        this.externalUrl = externalUrl;
        this.publishedAt = publishedAt;
    }

    public static JobDistributionResponse from(JobDistribution dist) {
        return new JobDistributionResponse(
                dist.getChannel(),
                dist.getStatus(),
                dist.getExternalUrl(),
                dist.getPublishedAt()
        );
    }

    public String getChannel() {
        return channel;
    }

    public String getStatus() {
        return status;
    }

    public String getExternalUrl() {
        return externalUrl;
    }

    public Instant getPublishedAt() {
        return publishedAt;
    }
}
