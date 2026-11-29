package com.handigital.talenthiring.applicationservice.dto;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public class JdConfirmationRequest {

    @NotNull(message = "agree is required")
    private Boolean agree;

    /** Required when {@code agree} is false — enforced in the service layer,
     * matching Python's "comments required to decline" rule. */
    @Size(max = 2000, message = "comments must not exceed 2000 characters")
    private String comments;

    public Boolean getAgree() {
        return agree;
    }

    public void setAgree(Boolean agree) {
        this.agree = agree;
    }

    public String getComments() {
        return comments;
    }

    public void setComments(String comments) {
        this.comments = comments;
    }
}
