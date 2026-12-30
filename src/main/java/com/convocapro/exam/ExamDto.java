package com.convocapro.exam;

import com.convocapro.user.ProfileType;

public record ExamDto(
        String title,
        String examType,
        String badge,
        String description,
        int questions,
        boolean active,
        ProfileType profileCode
) {}
