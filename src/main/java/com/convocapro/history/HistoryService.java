package com.convocapro.history;

import com.convocapro.exam.ExamResultResponse;
import com.convocapro.exam.Question;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.persistence.EntityManager;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

@Service
public class HistoryService {
    public enum EndReason { LOGOUT, EXPIRED, DEACTIVATED, PASSWORD_CHANGED, USERNAME_CHANGED }
    record Category(String category, int correct, int total) {}
    record Attempt(Long id, Instant submittedAt, String examType, int score, int total,
                   double percentage, List<Category> categories) {}
    record Session(Long id, Instant startedAt, Instant endedAt, Instant expiresAt, String status) {}
    record Detail(Long id, List<Answer> answers) {}
    record Answer(Long questionId, String question, List<String> options, String selectedOption,
                  String correctAnswer, boolean correct,
                  @JsonInclude(JsonInclude.Include.NON_NULL) String explanation,
                  @JsonInclude(JsonInclude.Include.NON_DEFAULT) boolean reviewRecommended) {
        static Answer from(Question q, ExamResultResponse.QuestionReview review, AnswerExplanations explanations) {
            var note = explanations.forQuestion(q);
            return new Answer(q.getId(), q.getQuestionText(),
                    List.of(q.getOptionA(), q.getOptionB(), q.getOptionC(), q.getOptionD()),
                    review.selectedOption().toUpperCase(Locale.ROOT),
                    review.correctAnswer().toUpperCase(Locale.ROOT), review.correct(),
                    note == null ? null : note.text(), note != null && note.reviewRecommended());
        }
    }

    private final UserSessionRepository sessions;
    private final ExamAttemptRepository attempts;
    private final ObjectMapper json;
    private final EntityManager entities;
    private final AnswerExplanations explanations;

    public HistoryService(UserSessionRepository sessions, ExamAttemptRepository attempts,
                          ObjectMapper json, EntityManager entities, AnswerExplanations explanations) {
        this.sessions = sessions;
        this.attempts = attempts;
        this.json = json;
        this.entities = entities;
        this.explanations = explanations;
    }

    // El llamador mantiene bloqueada la cuenta en la misma transacción.
    @Transactional(propagation = Propagation.MANDATORY)
    public void openSession(Long userId, Instant expiresAt) {
        // AuthService ya comprobó que no hay otra sesión vigente. Cerrar la
        // vencida antes del INSERT para respetar el índice de sesión única.
        closeSession(userId, EndReason.EXPIRED);
        sessions.flush();
        sessions.save(new UserSession(userId, Instant.now(), expiresAt));
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void closeSession(Long userId, EndReason reason) {
        sessions.findByUserIdAndEndedAtIsNull(userId).ifPresent(row -> {
            Instant now = Instant.now();
            boolean expired = reason == EndReason.EXPIRED || !now.isBefore(row.expiresAt);
            row.endedAt = expired ? row.expiresAt : now;
            row.endReason = expired ? EndReason.EXPIRED.name() : reason.name();
        });
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void recordAttempt(Long userId, String type, ExamResultResponse result, Map<Long, Question> questions) {
        List<Category> categories = result.categories().entrySet().stream()
                .filter(entry -> entry.getValue().total() > 0)
                .map(entry -> new Category(entry.getKey(), entry.getValue().correct(), entry.getValue().total()))
                .toList();
        // La revisión conserva la explicación disponible al calificar el intento.
        List<Answer> answers = result.review().stream()
                .map(review -> Answer.from(questions.get(review.questionId()), review, explanations))
                .toList();
        ExamAttempt row = new ExamAttempt();
        row.userId = userId;
        row.submittedAt = Instant.now();
        row.examType = type;
        row.score = result.score();
        row.total = result.total();
        row.percentage = result.percentage();
        try {
            row.categoriesJson = json.writeValueAsString(categories);
            String answersJson = json.writeValueAsString(answers);
            attempts.save(row);
            entities.persist(new ExamAttemptDetail(row.id, answersJson));
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("No se pudo guardar el resultado del examen.", ex);
        }
    }

    Optional<Detail> detail(Long userId, Long attemptId) {
        return attempts.answersForUser(userId, attemptId).map(data -> {
            try {
                return new Detail(attemptId, json.readValue(data, new TypeReference<List<Answer>>() {}));
            } catch (JsonProcessingException ex) {
                throw new IllegalStateException("No se pudieron leer las respuestas del examen.", ex);
            }
        });
    }

    Page<Attempt> attempts(Long userId, Pageable page) {
        return attempts.findByUserIdOrderBySubmittedAtDescIdDesc(userId, page).map(row -> {
            try {
                return new Attempt(row.id, row.submittedAt, row.examType, row.score, row.total, row.percentage,
                        json.readValue(row.categoriesJson, new TypeReference<List<Category>>() {}));
            } catch (JsonProcessingException ex) {
                throw new IllegalStateException("No se pudieron leer las categorías del examen.", ex);
            }
        });
    }

    Page<Session> sessions(Long userId, Pageable page) {
        Instant now = Instant.now();
        return sessions.findHistory(userId, page).map(row -> {
            // El vencimiento no requiere una tarea programada ni escrituras en una consulta.
            if (row.endedAt == null && !now.isBefore(row.expiresAt)) {
                return new Session(row.id, row.startedAt, row.expiresAt, row.expiresAt, EndReason.EXPIRED.name());
            }
            return new Session(row.id, row.startedAt, row.endedAt, row.expiresAt,
                    row.endedAt == null ? "ACTIVE" : row.endReason);
        });
    }
}
