package com.nexus.repository;

import com.nexus.model.Release;
import com.nexus.model.ReleaseStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface ReleaseRepository extends JpaRepository<Release, String> {

    List<Release> findByStatus(ReleaseStatus status);

    Optional<Release> findFirstByOrderByCreatedAtDesc();

    List<Release> findAllByOrderByCreatedAtDesc();
}
