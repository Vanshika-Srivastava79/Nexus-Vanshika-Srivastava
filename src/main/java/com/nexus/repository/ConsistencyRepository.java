package com.nexus.repository;

import com.nexus.model.ConsistencyRecord;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.Optional;

@Repository
public interface ConsistencyRepository extends JpaRepository<ConsistencyRecord, String> {

    Optional<ConsistencyRecord> findByItemKey(String itemKey);
}
