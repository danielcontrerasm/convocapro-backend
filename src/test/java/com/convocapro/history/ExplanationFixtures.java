package com.convocapro.history;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@TestConfiguration(proxyBeanMethods = false)
public class ExplanationFixtures {
    public static final String QUESTION = "¿Cuál es el primer número de la lista?";
    public static final String EXPLANATION = "La lista empieza con Uno, que aparece en la opción A.";

    @Bean
    @Primary
    AnswerExplanations fixtureExplanations() {
        var fixture = mock(AnswerExplanations.class);
        when(fixture.forQuestion(argThat(q -> q != null && QUESTION.equals(q.getQuestionText()))))
                .thenReturn(new AnswerExplanations.Note(EXPLANATION, false));
        return fixture;
    }
}
