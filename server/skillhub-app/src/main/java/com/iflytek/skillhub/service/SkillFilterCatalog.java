package com.iflytek.skillhub.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.iflytek.skillhub.domain.label.LabelDefinition;
import com.iflytek.skillhub.domain.label.LabelDefinitionService;
import com.iflytek.skillhub.dto.SkillSearchFilters;
import com.iflytek.skillhub.repository.CapabilityCatalog;
import org.springframework.stereotype.Service;

@Service
public class SkillFilterCatalog {
    private final LabelDefinitionService labels;
    private final CapabilityCatalog capabilities;
    private final ObjectMapper mapper;

    public SkillFilterCatalog(LabelDefinitionService labels, CapabilityCatalog capabilities, ObjectMapper mapper) {
        this.labels = labels;
        this.capabilities = capabilities;
        this.mapper = mapper;
    }

    public SkillSearchFilters parseQuery(String json) {
        try {
            var filters = SkillSearchFilters.parse(mapper.reader().with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                    .readTree(json));
            validate(filters);
            return filters;
        } catch (JsonProcessingException e) {
            throw SkillSearchFilters.invalid("filters");
        }
    }

    public void validate(SkillSearchFilters filters) {
        if (!filters.labels().isEmpty() && !labels.listVisibleFilters().stream().map(LabelDefinition::getSlug)
                .toList().containsAll(filters.labels())) throw SkillSearchFilters.invalid("filters.labels");
        if (!filters.capabilities().isEmpty() && !capabilities.categories().keySet().containsAll(filters.capabilities())) {
            throw SkillSearchFilters.invalid("filters.capabilities");
        }
    }
}
