package com.sweagent.persistence;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface RepositoryRepository extends JpaRepository<RepositoryEntity, String> {

    Optional<RepositoryEntity> findByFullName(String fullName);

    List<RepositoryEntity> findAllByOrderByCreatedAtDesc();
}
