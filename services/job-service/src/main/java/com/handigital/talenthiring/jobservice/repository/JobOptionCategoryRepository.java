package com.handigital.talenthiring.jobservice.repository;

import com.handigital.talenthiring.jobservice.entity.JobOptionCategory;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

/** System-defined, read-only (seeded by V19). */
public interface JobOptionCategoryRepository extends JpaRepository<JobOptionCategory, String> {

    List<JobOptionCategory> findAllByOrderBySortOrderAsc();
}
