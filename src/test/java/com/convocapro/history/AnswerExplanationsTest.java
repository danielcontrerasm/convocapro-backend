package com.convocapro.history;

import com.convocapro.exam.Question;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class AnswerExplanationsTest {
    private JdbcTemplate sample() {
        var ds = new DriverManagerDataSource("jdbc:h2:mem:" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1", "sa", "");
        new ResourceDatabasePopulator(new ClassPathResource("schema.sql")).execute(ds);
        var jdbc = new JdbcTemplate(ds);
        jdbc.update("insert into question_explanations values ('2 + 1', '3', 'Suma de ejemplo', true)");
        return jdbc;
    }

    @Test
    void matchesTextWhenChoicesMoveButNeverReusesANoteForChangedContent() {
        var notes = new AnswerExplanations(sample());
        var q = new Question();
        q.setQuestionText("2 + 1");
        q.setCorrectAnswer("d");
        q.setOptionD("3");
        var note = notes.forQuestion(q);
        assertEquals("Suma de ejemplo", note.text());
        assertTrue(note.reviewRecommended());
        q.setOptionA("3");
        q.setCorrectAnswer("A");
        assertEquals(note, notes.forQuestion(q));
        q.setOptionA("4");
        assertNull(notes.forQuestion(q));
        q.setOptionA("3");
        q.setQuestionText("1 + 2");
        assertNull(notes.forQuestion(q));
    }

    @Test
    void failsOnDuplicateNotes() {
        var jdbc = sample();
        jdbc.update("insert into question_explanations select * from question_explanations");
        assertThrows(IllegalStateException.class, () -> new AnswerExplanations(jdbc));
    }
}
