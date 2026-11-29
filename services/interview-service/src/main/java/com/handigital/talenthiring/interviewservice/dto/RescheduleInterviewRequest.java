package com.handigital.talenthiring.interviewservice.dto;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;

/**
 * Reschedule an existing interview request.
 * Dates and times are wall-clock values in Asia/Kolkata.
 */
public class RescheduleInterviewRequest {

    @NotNull(message = "startDate is required")
    private LocalDate startDate;

    @NotNull(message = "startTime is required")
    private LocalTime startTime;

    /** Optional; defaults to startDate. Only needed if spanning midnight. */
    private LocalDate endDate;

    @NotNull(message = "endTime is required")
    private LocalTime endTime;

    /** ONLINE or OFFLINE (optional; if omitted, keeps existing mode). */
    private String mode;

    @Size(max = 500, message = "location must be at most 500 characters")
    private String location;

    @Size(max = 2048, message = "joinUrl must be at most 2048 characters")
    @Pattern(regexp = "^https?://\\S+$", message = "joinUrl must be an http(s) URL")
    private String joinUrl;

    @Size(max = 5000, message = "instructions must be at most 5000 characters")
    private String instructions;

    @Size(max = 50, message = "at most 50 attendees are allowed")
    private List<String> attendees;

    @Size(max = 1000, message = "reason must be at most 1000 characters")
    private String reason;

    @Size(max = 255, message = "candidateEmail must be at most 255 characters")
    private String candidateEmail;

    @Size(max = 255, message = "candidateName must be at most 255 characters")
    private String candidateName;

    @Size(max = 255, message = "jobTitle must be at most 255 characters")
    private String jobTitle;

    @Size(max = 255, message = "recruiterEmail must be at most 255 characters")
    private String recruiterEmail;

    @Size(max = 255, message = "hiringManagerEmail must be at most 255 characters")
    private String hiringManagerEmail;

    public LocalDate getStartDate() {
        return startDate;
    }

    public void setStartDate(LocalDate startDate) {
        this.startDate = startDate;
    }

    public LocalTime getStartTime() {
        return startTime;
    }

    public void setStartTime(LocalTime startTime) {
        this.startTime = startTime;
    }

    public LocalDate getEndDate() {
        return endDate;
    }

    public void setEndDate(LocalDate endDate) {
        this.endDate = endDate;
    }

    public LocalTime getEndTime() {
        return endTime;
    }

    public void setEndTime(LocalTime endTime) {
        this.endTime = endTime;
    }

    public String getMode() {
        return mode;
    }

    public void setMode(String mode) {
        this.mode = mode;
    }

    public String getLocation() {
        return location;
    }

    public void setLocation(String location) {
        this.location = location;
    }

    public String getJoinUrl() {
        return joinUrl;
    }

    public void setJoinUrl(String joinUrl) {
        this.joinUrl = joinUrl;
    }

    public String getInstructions() {
        return instructions;
    }

    public void setInstructions(String instructions) {
        this.instructions = instructions;
    }

    public List<String> getAttendees() {
        return attendees;
    }

    public void setAttendees(List<String> attendees) {
        this.attendees = attendees;
    }

    public String getReason() {
        return reason;
    }

    public void setReason(String reason) {
        this.reason = reason;
    }

    public String getCandidateEmail() {
        return candidateEmail;
    }

    public void setCandidateEmail(String candidateEmail) {
        this.candidateEmail = candidateEmail;
    }

    public String getCandidateName() {
        return candidateName;
    }

    public void setCandidateName(String candidateName) {
        this.candidateName = candidateName;
    }

    public String getJobTitle() {
        return jobTitle;
    }

    public void setJobTitle(String jobTitle) {
        this.jobTitle = jobTitle;
    }

    public String getRecruiterEmail() {
        return recruiterEmail;
    }

    public void setRecruiterEmail(String recruiterEmail) {
        this.recruiterEmail = recruiterEmail;
    }

    public String getHiringManagerEmail() {
        return hiringManagerEmail;
    }

    public void setHiringManagerEmail(String hiringManagerEmail) {
        this.hiringManagerEmail = hiringManagerEmail;
    }
}
