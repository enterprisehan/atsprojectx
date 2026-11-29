package com.handigital.talenthiring.apigateway.logging;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * Incoming browser telemetry payload conforming to Section 2.7 of the Phase 3 logging specification.
 * Unknown fields are stripped/ignored to adhere to strict allowlisting.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
@JsonInclude(JsonInclude.Include.NON_NULL)
public class FrontendLogEvent {

    private String timestamp;
    private String serviceName;
    private String level;
    private String loggerName;
    private String message;
    private String correlationId;
    private String errorType;
    private Integer httpStatus;
    private String httpMethod;
    private String apiEndpoint;
    private String pageUrl;
    private Long executionDurationMs;
    private String stackTrace;
    private String componentStack;
    private String browserInfo;
    private String clientReportedTenantId;
    private String clientReportedUserId;

    public FrontendLogEvent() {
    }

    public String getTimestamp() {
        return timestamp;
    }

    public void setTimestamp(String timestamp) {
        this.timestamp = timestamp;
    }

    public String getServiceName() {
        return serviceName;
    }

    public void setServiceName(String serviceName) {
        this.serviceName = serviceName;
    }

    public String getLevel() {
        return level;
    }

    public void setLevel(String level) {
        this.level = level;
    }

    public String getLoggerName() {
        return loggerName;
    }

    public void setLoggerName(String loggerName) {
        this.loggerName = loggerName;
    }

    public String getMessage() {
        return message;
    }

    public void setMessage(String message) {
        this.message = message;
    }

    public String getCorrelationId() {
        return correlationId;
    }

    public void setCorrelationId(String correlationId) {
        this.correlationId = correlationId;
    }

    public String getErrorType() {
        return errorType;
    }

    public void setErrorType(String errorType) {
        this.errorType = errorType;
    }

    public Integer getHttpStatus() {
        return httpStatus;
    }

    public void setHttpStatus(Integer httpStatus) {
        this.httpStatus = httpStatus;
    }

    public String getHttpMethod() {
        return httpMethod;
    }

    public void setHttpMethod(String httpMethod) {
        this.httpMethod = httpMethod;
    }

    public String getApiEndpoint() {
        return apiEndpoint;
    }

    public void setApiEndpoint(String apiEndpoint) {
        this.apiEndpoint = apiEndpoint;
    }

    public String getPageUrl() {
        return pageUrl;
    }

    public void setPageUrl(String pageUrl) {
        this.pageUrl = pageUrl;
    }

    public Long getExecutionDurationMs() {
        return executionDurationMs;
    }

    public void setExecutionDurationMs(Long executionDurationMs) {
        this.executionDurationMs = executionDurationMs;
    }

    public String getStackTrace() {
        return stackTrace;
    }

    public void setStackTrace(String stackTrace) {
        this.stackTrace = stackTrace;
    }

    public String getComponentStack() {
        return componentStack;
    }

    public void setComponentStack(String componentStack) {
        this.componentStack = componentStack;
    }

    public String getBrowserInfo() {
        return browserInfo;
    }

    public void setBrowserInfo(String browserInfo) {
        this.browserInfo = browserInfo;
    }

    public String getClientReportedTenantId() {
        return clientReportedTenantId;
    }

    public void setClientReportedTenantId(String clientReportedTenantId) {
        this.clientReportedTenantId = clientReportedTenantId;
    }

    public String getClientReportedUserId() {
        return clientReportedUserId;
    }

    public void setClientReportedUserId(String clientReportedUserId) {
        this.clientReportedUserId = clientReportedUserId;
    }
}

