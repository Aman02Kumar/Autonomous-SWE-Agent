package com.sweagent.persistence;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface CodeEmbeddingRepository extends JpaRepository<CodeEmbeddingEntity, Long> {

    List<CodeEmbeddingEntity> findByWorkspacePath(String workspacePath);

    @Modifying
    @Query("delete from CodeEmbeddingEntity e where e.workspacePath = :workspacePath")
    void deleteByWorkspacePath(@Param("workspacePath") String workspacePath);
}
