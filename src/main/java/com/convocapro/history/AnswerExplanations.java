package com.convocapro.history;

import com.convocapro.exam.Question;
import org.springframework.boot.sql.init.dependency.DependsOnDatabaseInitialization;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.Map;

/** La coincidencia exacta invalida la explicación si se cambia el enunciado o la solución. */
@Component
@DependsOnDatabaseInitialization
class AnswerExplanations {
    private record Key(String question, String answer) {}
    record Note(String text, boolean reviewRecommended) {}

    private final Map<Key, Note> texts;

    AnswerExplanations(JdbcTemplate jdbc) {
        Map<Key, Note> index = new HashMap<>();
        jdbc.query("""
                SELECT question_text, answer_text, explanation, review_recommended
                FROM public.question_explanations
                """, (RowCallbackHandler) row -> {
            Key key = new Key(row.getString("question_text"), row.getString("answer_text"));
            Note note = new Note(row.getString("explanation"), row.getBoolean("review_recommended"));
            if (key.question().isBlank() || key.answer().isBlank() || note.text().isBlank()
                    || index.putIfAbsent(key, note) != null) {
                throw new IllegalStateException("Explicación vacía o repetida en el material de repaso.");
            }
        });
        texts = Map.copyOf(index);
    }

    // Se consulta al calificar. El historial lee la copia que quedó guardada con el intento.
    Note forQuestion(Question q) {
        String answer = switch (q.getCorrectAnswer()) {
            case "A", "a" -> q.getOptionA();
            case "B", "b" -> q.getOptionB();
            case "C", "c" -> q.getOptionC();
            case "D", "d" -> q.getOptionD();
            default -> null;
        };
        return answer == null ? null : texts.get(new Key(q.getQuestionText(), answer));
    }
}
