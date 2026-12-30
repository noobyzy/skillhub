package com.iflytek.skillhub.search.postgres;

import com.iflytek.skillhub.search.SearchQuery;
import com.iflytek.skillhub.search.SkillCardFilters;
import jakarta.persistence.Query;

/** Shared by count, keyword, exact, vector, plan and version rechecks. Only fixed paths enter SQL. */
final class CardEligibility {
    private static final String CARD = "latest.parsed_metadata_json -> 'skillCard'";
    private static final String SYSTEMS = "(" + CARD + " #> '{platform,os}')";
    private static final String CAPABILITIES = "(" + CARD + " #> '{capability,special_capability}')";
    private static final String REQUIRED = "ARRAY['" + String.join("','", SkillCardFilters.SYSTEMS) + "']";

    private CardEligibility() {}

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
                sql.append("EXISTS (SELECT 1 FROM jsonb_array_elements(CASE WHEN jsonb_typeof(")
                        .append(CAPABILITIES).append(") = 'array' THEN ").append(CAPABILITIES)
                        .append(" ELSE CAST('[]' AS jsonb) END) AS cap(item) ")
                        .append("WHERE jsonb_typeof(cap.item) = 'string' AND cap.item #>> '{}' IN :cardCapabilities) ");
            }
            sql.append(") ");
        }
        if (filters.ootb() != null) sql.append("AND ").append(CARD).append(" #>> '{dependency,is_ootb}' = :cardOotb ");
        if (!filters.os().isEmpty()) {
            // Empty, malformed and unknown system lists qualify for neither branch.
            sql.append("AND jsonb_typeof(").append(SYSTEMS).append(") = 'array' AND ")
                    .append(SYSTEMS).append(" <@ to_jsonb(").append(REQUIRED).append(") AND jsonb_exists_any(")
                    .append(SYSTEMS).append(", ").append(REQUIRED).append(") AND ");
            // Keep both alternatives inside the common visibility, status and card constraints.
            boolean universal = filters.os().contains("universal");
            boolean limited = filters.os().contains("nonUniversal");
            String fullCoverage = "jsonb_exists_all(" + SYSTEMS + ", " + REQUIRED + ")";
            sql.append("(");
            if (universal) sql.append(fullCoverage);
            if (universal && limited) sql.append(" OR ");
            if (limited) {
                sql.append("(NOT ").append(fullCoverage);
                if (!filters.supportedOs().isEmpty()) {
                    sql.append(" AND jsonb_exists_all(").append(SYSTEMS)
                            .append(", string_to_array(:cardSupportedOs, ','))");
                }
                sql.append(")");
            }
            sql.append(") ");
        }
        if (!filters.domain().isEmpty()) sql.append("AND ").append(CARD)
                .append(" #>> '{capability,methodology,domain_specificity,score}' IN :cardDomain ");
        if (!filters.orientation().isEmpty()) sql.append("AND ").append(CARD)
                .append(" #>> '{capability,methodology,procedural_orientation,score}' IN :cardOrientation ");
        for (var key : filters.quality().keySet()) {
            sql.append("AND ").append(CARD).append(" #>> '{quality,").append(key)
                    .append(",level}' IN :grade_").append(key).append(" ");
        }
    }

    static void bind(Query statement, SearchQuery query) {
        var filters = query.cardFilters();
        if (query.labelSlugs() != null && !query.labelSlugs().isEmpty()) statement.setParameter("labelSlugs", query.labelSlugs());
        if (!filters.capabilities().isEmpty()) statement.setParameter("cardCapabilities", filters.capabilities());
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
