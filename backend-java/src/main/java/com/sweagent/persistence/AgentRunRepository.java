package com.sweagent.persistence;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;

/**
 * Must be a top-level interface: Spring Data's repository scanner does not pick
 * up interfaces nested inside another class.
 */
@Repository
public interface AgentRunRepository extends JpaRepository<AgentRunEntity, String> {

    List<AgentRunEntity> findAllByOrderByCreatedAtDesc(Pageable pageable);

    /** Only this user's runs. Without this, every signed-in user sees everyone's. */
    List<AgentRunEntity> findByUserIdOrderByCreatedAtDesc(String userId, Pageable pageable);

    /**
     * This user's runs, plus any that have no owner at all.
     *
     * <p>Unowned rows are runs created before sign-in existed. On a single-user
     * local install they are the operator's own history, and hiding them makes
     * it look as though the data was lost. Only used when sign-in is NOT
     * enforced; a multi-user deployment must never mix them in.
     */
    @Query("select r from AgentRunEntity r where r.userId = :userId or r.userId is null "
            + "order by r.createdAt desc")
    List<AgentRunEntity> findOwnedOrUnowned(@Param("userId") String userId, Pageable pageable);
}
