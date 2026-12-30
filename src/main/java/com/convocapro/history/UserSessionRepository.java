package com.convocapro.history;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.Optional;

interface UserSessionRepository extends JpaRepository<UserSession, Long> {
    Optional<UserSession> findByUserIdAndEndedAtIsNull(Long userId);

    @Query("select s from UserSession s where s.userId = ?1 order by s.startedAt desc nulls last, s.id desc")
    Page<UserSession> findHistory(Long userId, Pageable page);
}
