package com.iflytek.skillhub.search.postgres;

import jakarta.persistence.Query;
import java.util.ArrayList;
import java.util.List;
import java.util.StringJoiner;

/**
 * PostgreSQL plan recall. Each statement applies the live eligibility predicate once, then
 * ranks each step and the overview independently. No cross-request result or permission cache.
 * Only bounded channel numbers enter the SQL; texts, vectors and quotas are bound parameters.
 */
final class PlanRecall {
    record Input(String text, String terms) {}

    private PlanRecall() {}

    static int quota(int index, int count, int topK) {
        return Math.min(topK, index == count - 1 ? 30 : 15);
    }

    static String lexicalSql(String eligible, List<Input> inputs) {
        boolean fullText = inputs.stream().anyMatch(input -> input.terms() != null);
        var channels = new StringJoiner(" UNION ALL ");
        for (int i = 0; i < inputs.size(); i++) {
            String task = ":task" + i;
            String exact = "(slug_key = " + task + " OR qualified_key = " + task + ")";
            String condition = exact + " OR title_key = " + task;
            String score = "0.0";
            if (inputs.get(i).terms() != null) {
                String terms = "to_tsquery('simple', :terms" + i + ")";
                condition += " OR search_vector @@ " + terms;
                score = "ts_rank_cd(search_vector, " + terms + ")";
            }
            channels.add(branch(i, exact, score, " WHERE " + condition));
        }
        // Keep @@ outside the title/slug OR so the GIN index can preselect matches.
        // Exact, title and full-text hits all pass through the same eligibility check.
        String anyTerm = fullText ? " OR skill_id IN (SELECT hit.skill_id FROM skill_search_document hit "
                + "WHERE hit.search_vector @@ to_tsquery('simple', :anyTerms))" : "";
        return "WITH pool AS MATERIALIZED (SELECT * FROM (SELECT latest.id AS version_id, s.id AS skill_id, "
                + "lower(s.slug) AS slug_key, lower(concat(n.slug, '/', s.slug)) AS qualified_key, "
                + "lower(d.title) AS title_key, d.search_vector AS search_vector " + eligible
                + ") accessible WHERE slug_key IN :texts OR qualified_key IN :texts OR title_key IN :texts"
                + anyTerm + ") " + ordered(channels);
    }

    static void bindWords(Query statement, List<Input> inputs) {
        statement.setParameter("texts", inputs.stream().map(Input::text).distinct().toList());
        var anyTerms = new StringJoiner(" | ");
        for (int i = 0; i < inputs.size(); i++) {
            var input = inputs.get(i);
            statement.setParameter("task" + i, input.text());
            if (input.terms() != null) {
                statement.setParameter("terms" + i, input.terms());
                anyTerms.add("(" + input.terms() + ")");
            }
        }
        if (anyTerms.length() > 0) statement.setParameter("anyTerms", anyTerms.toString());
    }

    static String vectorSql(String eligible, String inputHash, int count) {
        var scores = new StringBuilder();
        var channels = new StringJoiner(" UNION ALL ");
        for (int i = 0; i < count; i++) {
            scores.append(", -(e.embedding <=> CAST(:embedding").append(i).append(" AS vector)) AS score").append(i);
            channels.add(branch(i, "false", "score" + i, ""));
        }
        // Materialize scalar scores only. Avoid copying 512-dimensional vectors into the CTE.
        return "WITH pool AS MATERIALIZED (SELECT latest.id AS version_id, s.id AS skill_id" + scores + " "
                + eligible.replace("WHERE 1=1", "JOIN skill_discovery_embedding e ON e.skill_id=s.id "
                        + "AND e.version_id=latest.id WHERE 1=1")
                + " AND e.generation=:generation AND e.input_hash=" + inputHash + ") " + ordered(channels);
    }

    private static String branch(int i, String exact, String score, String filter) {
        return "(SELECT version_id, " + exact + " AS exact_match, skill_id, " + i + " AS channel, "
                + score + " AS weight FROM pool" + filter
                + " ORDER BY exact_match DESC, weight DESC, skill_id LIMIT :quota" + i + ")";
    }

    private static String ordered(StringJoiner channels) {
        return "SELECT version_id, exact_match, skill_id, channel FROM (" + channels
                + ") ranked ORDER BY channel, exact_match DESC, weight DESC, skill_id";
    }

    @SuppressWarnings("unchecked")
    static List<List<Object[]>> collect(Query statement, int count, int topK) {
        var channels = new ArrayList<List<Object[]>>(count);
        for (int i = 0; i < count; i++) {
            statement.setParameter("quota" + i, quota(i, count, topK));
            channels.add(new ArrayList<>());
        }
        List<Object[]> rows = statement.getResultList();
        for (Object[] row : rows) {
            channels.get(((Number) row[3]).intValue()).add(new Object[]{row[0], row[1], row[2]});
        }
        return channels;
    }
}
