package com.handigital.talenthiring.applicationservice.dto;

import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.ValidatorFactory;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LogisticsSubmitRequestTest {

    private static ValidatorFactory validatorFactory;
    private static Validator validator;

    @BeforeAll
    static void setUp() {
        validatorFactory = Validation.buildDefaultValidatorFactory();
        validator = validatorFactory.getValidator();
    }

    @AfterAll
    static void tearDown() {
        validatorFactory.close();
    }

    @Test
    void validFullTimeOfficeRequest_shouldPassValidation() {

        LogisticsSubmitRequest request = validRequest();

        request.setEngagementType("full_time");
        request.setWorkMode("office");

        Set<ConstraintViolation<LogisticsSubmitRequest>> violations =
                validator.validate(request);

        assertTrue(violations.isEmpty());
    }

    @Test
    void validFreelanceWfhRequest_shouldPassValidation() {

        LogisticsSubmitRequest request = validRequest();

        request.setEngagementType("freelance");
        request.setWorkMode("wfh");

        Set<ConstraintViolation<LogisticsSubmitRequest>> violations =
                validator.validate(request);

        assertTrue(violations.isEmpty());
    }

    @Test
    void missingRequiredFields_shouldFailValidation() {

        LogisticsSubmitRequest request =
                new LogisticsSubmitRequest();

        Set<ConstraintViolation<LogisticsSubmitRequest>> violations =
                validator.validate(request);

        assertEquals(5, violations.size());
    }

    @Test
    void availabilityHoursBelowOne_shouldFailValidation() {

        LogisticsSubmitRequest request = validRequest();

        request.setAvailabilityHoursPerWeek(0);

        Set<ConstraintViolation<LogisticsSubmitRequest>> violations =
                validator.validate(request);

        assertTrue(
                violations.stream()
                        .anyMatch(v ->
                                v.getMessage().contains(
                                        "availability_hours_per_week"
                                )
                        )
        );
    }

    @Test
    void availabilityHoursAbove168_shouldFailValidation() {

        LogisticsSubmitRequest request = validRequest();

        request.setAvailabilityHoursPerWeek(169);

        Set<ConstraintViolation<LogisticsSubmitRequest>> violations =
                validator.validate(request);

        assertTrue(
                violations.stream()
                        .anyMatch(v ->
                                v.getMessage().contains(
                                        "availability_hours_per_week"
                                )
                        )
        );
    }

    @Test
    void wifiBandwidthZero_shouldFailValidation() {

        LogisticsSubmitRequest request = validRequest();

        request.setWifiBandwidthMbps(0);

        Set<ConstraintViolation<LogisticsSubmitRequest>> violations =
                validator.validate(request);

        assertTrue(
                violations.stream()
                        .anyMatch(v ->
                                v.getMessage().contains(
                                        "wifi_bandwidth_mbps"
                                )
                        )
        );
    }

    @Test
    void laptopRamZero_shouldFailValidation() {

        LogisticsSubmitRequest request = validRequest();

        request.setLaptopRamGb(0);

        Set<ConstraintViolation<LogisticsSubmitRequest>> violations =
                validator.validate(request);

        assertTrue(
                violations.stream()
                        .anyMatch(v ->
                                v.getMessage().contains(
                                        "laptop_ram_gb"
                                )
                        )
        );
    }

    @Test
    void laptopOsLongerThan60Characters_shouldFailValidation() {

        LogisticsSubmitRequest request = validRequest();

        request.setLaptopOs("A".repeat(61));

        Set<ConstraintViolation<LogisticsSubmitRequest>> violations =
                validator.validate(request);

        assertTrue(
                violations.stream()
                        .anyMatch(v ->
                                v.getMessage().contains(
                                        "laptop_os"
                                )
                        )
        );
    }

    @Test
    void freelanceWfhWithoutRemoteReadiness_shouldFailValidation() {

        LogisticsSubmitRequest request = validRequest();

        request.setEngagementType("freelance");
        request.setWorkMode("wfh");

        request.setWifiBandwidthMbps(null);
        request.setPowerBackupAvailable(null);
        request.setDedicatedWorkspace(null);
        request.setLaptopRamGb(null);
        request.setLaptopOs(null);

        Set<ConstraintViolation<LogisticsSubmitRequest>> violations =
                validator.validate(request);

        assertTrue(
                violations.stream()
                        .anyMatch(v ->
                                v.getMessage().contains(
                                        "Remote readiness details"
                                )
                        )
        );
    }

    @Test
    void freelanceHybridWithoutRemoteReadiness_shouldFailValidation() {

        LogisticsSubmitRequest request = validRequest();

        request.setEngagementType("freelance");
        request.setWorkMode("hybrid");

        request.setWifiBandwidthMbps(null);
        request.setPowerBackupAvailable(null);
        request.setDedicatedWorkspace(null);
        request.setLaptopRamGb(null);
        request.setLaptopOs(null);

        Set<ConstraintViolation<LogisticsSubmitRequest>> violations =
                validator.validate(request);

        assertTrue(
                violations.stream()
                        .anyMatch(v ->
                                v.getMessage().contains(
                                        "Remote readiness details"
                                )
                        )
        );
    }

    @Test
    void freelanceOfficeWithoutRemoteReadiness_shouldPassValidation() {

        LogisticsSubmitRequest request = validRequest();

        request.setEngagementType("freelance");
        request.setWorkMode("office");

        request.setWifiBandwidthMbps(null);
        request.setPowerBackupAvailable(null);
        request.setDedicatedWorkspace(null);
        request.setLaptopRamGb(null);
        request.setLaptopOs(null);

        Set<ConstraintViolation<LogisticsSubmitRequest>> violations =
                validator.validate(request);

        assertTrue(violations.isEmpty());
    }

    @Test
    void fullTimeWfhWithoutRemoteReadiness_shouldPassValidation() {

        LogisticsSubmitRequest request = validRequest();

        request.setEngagementType("full_time");
        request.setWorkMode("wfh");

        request.setWifiBandwidthMbps(null);
        request.setPowerBackupAvailable(null);
        request.setDedicatedWorkspace(null);
        request.setLaptopRamGb(null);
        request.setLaptopOs(null);

        Set<ConstraintViolation<LogisticsSubmitRequest>> violations =
                validator.validate(request);

        assertTrue(violations.isEmpty());
    }

    private LogisticsSubmitRequest validRequest() {

        LogisticsSubmitRequest request =
                new LogisticsSubmitRequest();

        request.setHasLaptop(true);
        request.setEngagementType("freelance");
        request.setAvailabilityHoursPerWeek(40);
        request.setWorkMode("wfh");
        request.setConnectivityConfirmed(true);
        request.setNotes("Available for remote work.");

        request.setWifiBandwidthMbps(100);
        request.setPowerBackupAvailable(true);
        request.setDedicatedWorkspace(true);
        request.setLaptopRamGb(16);
        request.setLaptopOs("Windows 11");

        return request;
    }
}