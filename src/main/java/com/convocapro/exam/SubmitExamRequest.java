package com.convocapro.exam;

import java.util.List;

// El contador esperado es opcional para los clientes anteriores.
public record SubmitExamRequest(Long userId, List<AnswerRequest> answers, Integer expectedRetriesUsed) {}
