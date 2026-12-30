package com.convocapro.history;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;

import java.util.List;

record HistoryPage<T>(List<T> items, int page, int size, long total) {
    private static final int SIZE = 10;

    HistoryPage(Page<T> results) {
        this(results.getContent(), results.getNumber(), results.getSize(), results.getTotalElements());
    }

    static PageRequest request(int page) {
        if (page < 0 || page > Integer.MAX_VALUE / SIZE) {
            throw new IllegalArgumentException("La página solicitada está fuera de rango.");
        }
        return PageRequest.of(page, SIZE);
    }
}
