package com.sweagent.persistence;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface CheckpointRepository extends JpaRepository<AgentCheckpointEntity, Long> {

    List<AgentCheckpointEntity> findByRunIdOrderBySequenceAsc(String runId);

    @Modifying
    @Query("delete from AgentCheckpointEntity c where c.runId = :runId")
    void deleteByRunId(@Param("runId") String runId);
}
