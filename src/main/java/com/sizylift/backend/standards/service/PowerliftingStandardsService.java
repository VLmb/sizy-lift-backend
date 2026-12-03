package com.sizylift.backend.standards.service;

import com.sizylift.backend.standards.dto.PowerliftingStandards;
import com.sizylift.backend.standards.repository.PowerliftingStandardsRepository;
import org.springframework.stereotype.Service;

@Service
public class PowerliftingStandardsService {

    private final PowerliftingStandardsRepository repository;

    public PowerliftingStandardsService(PowerliftingStandardsRepository repository) {
        this.repository = repository;
    }

    public PowerliftingStandards standards() {
        return repository.standards();
    }

    /** Версия справочника — валидатор кеша: клиенты перекачивают файл только после новой редакции. */
    public String etag() {
        return "\"" + repository.standards().version() + "\"";
    }
}
