package com.handigital.talenthiring.candidateservice.repository;

import com.handigital.talenthiring.candidateservice.entity.DeletedCandidate;
import org.springframework.data.jpa.repository.JpaRepository;

public interface DeletedCandidateRepository
        extends JpaRepository<DeletedCandidate, Integer> {
}