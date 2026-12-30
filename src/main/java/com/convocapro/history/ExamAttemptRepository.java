package com.convocapro.history;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.Optional;

interface ExamAttemptRepository extends JpaRepository<ExamAttempt, Long> {
    Page<ExamAttempt> findByUserIdOrderBySubmittedAtDescIdDesc(Long userId, Pageable page);

    // Un intento anterior al registro de respuestas conserva el resumen.
    @Query("""
            select coalesce(d.answersJson, '[]')
            from ExamAttempt a left join ExamAttemptDetail d on d.attemptId = a.id
            where a.userId = ?1 and a.id = ?2
            """)
    Optional<String> answersForUser(Long userId, Long attemptId);
}
