package com.iflytek.skillhub.search.postgres;

import com.iflytek.skillhub.search.SearchQuery;
import com.iflytek.skillhub.search.SkillCardFilters;
import jakarta.persistence.Query;

/** Shared by count, keyword, exact, vector, plan and version rechecks. All filter values are bound. */
final class CardEligibility {
    private CardEligibility() {}

    static void join(StringBuilder sql, SearchQuery query) {
        // An explicit label can satisfy the capability union even if this version has no card.
        if (!SkillCardFilters.NONE.equals(query.cardFilters())) {
            sql.append("LEFT JOIN skill_card_filter cf ON cf.version_id = s.latest_version_id ");
        }
    }

    static void append(StringBuilder sql, SearchQuery query) {
        var filters = query.cardFilters();
        boolean labels = query.labelSlugs() != null && !query.labelSlugs().isEmpty();
        boolean capabilities = !filters.capabilities().isEmpty();
        if (labels || capabilities) {
            sql.append("AND (");
            if (labels) {
                sql.append("d.skill_id IN (SELECT sl.skill_id FROM skill_label sl ")
                        .append("JOIN label_definition ld ON ld.id = sl.label_id WHERE LOWER(ld.slug) IN :labelSlugs) ");
            }
            if (labels && capabilities) sql.append("OR ");
            if (capabilities) {
                for (int i = 0; i < filters.capabilities().size(); i++) {
                    if (i > 0) sql.append("OR ");
                    sql.append("cf.capabilities @> jsonb_build_array(CAST(:cap").append(i).append(" AS text)) ");
                }
            }
            sql.append(") ");
        }
        if (filters.ootb() != null) sql.append("AND cf.ootb = :cardOotb ");
        if (!filters.os().isEmpty()) {
            boolean universal = filters.os().contains("universal");
            boolean limited = filters.os().contains("nonUniversal");
            sql.append("AND (");
            if (universal) sql.append("cf.os_group = 'universal' ");
            if (universal && limited) sql.append("OR ");
            if (limited) {
                sql.append("(cf.os_group = 'nonUniversal'");
                if (!filters.supportedOs().isEmpty()) {
                    sql.append(" AND cf.systems @> string_to_array(:cardSupportedOs, ',')");
                }
                sql.append(")");
            }
            sql.append(") ");
        }
        if (!filters.domain().isEmpty()) sql.append("AND cf.domain_score IN :cardDomain ");
        if (!filters.orientation().isEmpty()) sql.append("AND cf.orientation_score IN :cardOrientation ");
        // SkillCardFilters validates the column suffix against its fixed dimension allowlist.
        for (var key : filters.quality().keySet()) {
            sql.append("AND cf.grade_").append(key).append(" IN :grade_").append(key).append(" ");
        }
    }

    static void bind(Query statement, SearchQuery query) {
        var filters = query.cardFilters();
        if (query.labelSlugs() != null && !query.labelSlugs().isEmpty()) statement.setParameter("labelSlugs", query.labelSlugs());
        for (int i = 0; i < filters.capabilities().size(); i++) {
            statement.setParameter("cap" + i, filters.capabilities().get(i));
        }
        if (filters.ootb() != null) statement.setParameter("cardOotb", filters.ootb());
        if (!filters.supportedOs().isEmpty()) {
            // Closed enum of comma-free identifiers. Bind once for every recall path and version check.
            statement.setParameter("cardSupportedOs", String.join(",", filters.supportedOs()));
        }
        if (!filters.domain().isEmpty()) statement.setParameter("cardDomain", filters.domain());
        if (!filters.orientation().isEmpty()) statement.setParameter("cardOrientation", filters.orientation());
        filters.quality().forEach((name, grades) -> statement.setParameter("grade_" + name, grades));
    }
}
