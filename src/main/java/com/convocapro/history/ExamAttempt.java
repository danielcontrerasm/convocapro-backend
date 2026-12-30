package com.convocapro.history;

import jakarta.persistence.*;
import java.time.Instant;

@Entity
@Table(name = "exam_attempts")
class ExamAttempt {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    Long id;
    @Column(nullable = false)
    Long userId;
    @Column(nullable = false)
    Instant submittedAt;
    @Column(nullable = false)
    String examType;
    @Column(nullable = false)
    int score;
    @Column(nullable = false)
    int total;
    @Column(nullable = false)
    double percentage;
    @Column(nullable = false, columnDefinition = "text")
    String categoriesJson;

    protected ExamAttempt() {}
}
