package com.handigital.talenthiring.jobservice.dto;

/**
 * Common success-response envelope for Job Service's JSON endpoints.
 * Error responses are unaffected by this type — this covers only the
 * success ("status": "success") shape. Mirrors Candidate Service's
 * {@code ApiResponse<T>}.
 */
public record ApiResponse<T>(String status, String message, T data) {

    public static <T> ApiResponse<T> ok(T data) {
        return new ApiResponse<>("success", null, data);
    }

    public static <T> ApiResponse<T> ok(String message, T data) {
        return new ApiResponse<>("success", message, data);
    }
}
