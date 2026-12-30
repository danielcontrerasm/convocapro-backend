package com.convocapro.history;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

@Entity
@Table(name = "exam_attempt_details")
class ExamAttemptDetail {
    @Id
    Long attemptId;
    @Column(nullable = false, columnDefinition = "text")
    String answersJson;

    protected ExamAttemptDetail() {}

    ExamAttemptDetail(Long attemptId, String answersJson) {
        this.attemptId = attemptId;
        this.answersJson = answersJson;
    }
}
