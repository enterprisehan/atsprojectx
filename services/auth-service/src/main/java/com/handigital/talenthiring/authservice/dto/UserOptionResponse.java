package com.handigital.talenthiring.authservice.dto;

/** One entry in a recruiter/hiring-manager assignment picker. */
public record UserOptionResponse(Integer id, String name, String username, String email, Boolean active, String department) {
}

