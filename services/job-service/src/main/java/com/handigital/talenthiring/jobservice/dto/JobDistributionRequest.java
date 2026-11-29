package com.handigital.talenthiring.jobservice.dto;

import java.util.List;

public class JobDistributionRequest {

    private List<String> channels;

    public JobDistributionRequest() {
    }

    public JobDistributionRequest(List<String> channels) {
        this.channels = channels;
    }

    public List<String> getChannels() {
        return channels;
    }

    public void setChannels(List<String> channels) {
        this.channels = channels;
    }
}
