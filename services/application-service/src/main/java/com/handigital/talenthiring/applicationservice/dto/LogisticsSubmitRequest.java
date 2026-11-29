package com.handigital.talenthiring.applicationservice.dto;

import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public class LogisticsSubmitRequest {

    @NotNull(message = "has_laptop is required")
    private Boolean hasLaptop;

    @NotBlank(message = "engagement_type is required")
    private String engagementType;

    @NotNull(message = "availability_hours_per_week is required")
    @Min(value = 1, message = "availability_hours_per_week must be at least 1")
    @Max(value = 168, message = "availability_hours_per_week must not exceed 168")
    private Integer availabilityHoursPerWeek;

    @NotBlank(message = "work_mode is required")
    private String workMode;

    @NotNull(message = "connectivity_confirmed is required")
    private Boolean connectivityConfirmed;

    @Size(max = 2000, message = "notes must not exceed 2000 characters")
    private String notes;

    @Min(value = 1, message = "wifi_bandwidth_mbps must be greater than 0")
    private Integer wifiBandwidthMbps;

    private Boolean powerBackupAvailable;

    private Boolean dedicatedWorkspace;

    @Min(value = 1, message = "laptop_ram_gb must be greater than 0")
    private Integer laptopRamGb;

    @Size(max = 60, message = "laptop_os must not exceed 60 characters")
    private String laptopOs;

    public LogisticsSubmitRequest() {
    }

    public Boolean getHasLaptop() {
        return hasLaptop;
    }

    public void setHasLaptop(Boolean hasLaptop) {
        this.hasLaptop = hasLaptop;
    }

    public String getEngagementType() {
        return engagementType;
    }

    public void setEngagementType(String engagementType) {
        this.engagementType = engagementType;
    }

    public Integer getAvailabilityHoursPerWeek() {
        return availabilityHoursPerWeek;
    }

    public void setAvailabilityHoursPerWeek(Integer availabilityHoursPerWeek) {
        this.availabilityHoursPerWeek = availabilityHoursPerWeek;
    }

    public String getWorkMode() {
        return workMode;
    }

    public void setWorkMode(String workMode) {
        this.workMode = workMode;
    }

    public Boolean getConnectivityConfirmed() {
        return connectivityConfirmed;
    }

    public void setConnectivityConfirmed(Boolean connectivityConfirmed) {
        this.connectivityConfirmed = connectivityConfirmed;
    }

    public String getNotes() {
        return notes;
    }

    public void setNotes(String notes) {
        this.notes = notes;
    }

    public Integer getWifiBandwidthMbps() {
        return wifiBandwidthMbps;
    }

    public void setWifiBandwidthMbps(Integer wifiBandwidthMbps) {
        this.wifiBandwidthMbps = wifiBandwidthMbps;
    }

    public Boolean getPowerBackupAvailable() {
        return powerBackupAvailable;
    }

    public void setPowerBackupAvailable(Boolean powerBackupAvailable) {
        this.powerBackupAvailable = powerBackupAvailable;
    }

    public Boolean getDedicatedWorkspace() {
        return dedicatedWorkspace;
    }

    public void setDedicatedWorkspace(Boolean dedicatedWorkspace) {
        this.dedicatedWorkspace = dedicatedWorkspace;
    }

    public Integer getLaptopRamGb() {
        return laptopRamGb;
    }

    public void setLaptopRamGb(Integer laptopRamGb) {
        this.laptopRamGb = laptopRamGb;
    }

    public String getLaptopOs() {
        return laptopOs;
    }

    public void setLaptopOs(String laptopOs) {
        this.laptopOs = laptopOs;
    }

    /*
     * Python behavior:
     *
     * For freelance + WFH/hybrid, remote-readiness fields are required.
     *
     * Required fields:
     * - wifi_bandwidth_mbps
     * - power_backup_available
     * - dedicated_workspace
     * - laptop_ram_gb
     * - laptop_os
     */
    @AssertTrue(message = "Remote readiness details are required for freelance WFH or hybrid work")
    public boolean isRemoteReadinessComplete() {

        if (engagementType == null || workMode == null) {
            return true;
        }

        boolean freelance =
                "freelance".equalsIgnoreCase(engagementType.trim());

        boolean remoteMode =
                "wfh".equalsIgnoreCase(workMode.trim())
                        || "hybrid".equalsIgnoreCase(workMode.trim());

        if (!freelance || !remoteMode) {
            return true;
        }

        return wifiBandwidthMbps != null
                && powerBackupAvailable != null
                && dedicatedWorkspace != null
                && laptopRamGb != null
                && laptopOs != null
                && !laptopOs.isBlank();
    }
}