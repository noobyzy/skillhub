package com.iflytek.skillhub.repository;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import java.util.LinkedHashMap;
import java.util.Map;

/** The filter taxonomy and the database label projection must use the same mapping. */
@Repository
public class CapabilityCatalog {
    private final JdbcTemplate jdbc;

    public CapabilityCatalog(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    public Map<String,String> categories() {
        return jdbc.query("""
                SELECT c.name, c.category FROM skill_capability c
                JOIN label_definition d ON d.slug=c.category
                ORDER BY d.sort_order, c.name
                """, rows -> {
            Map<String,String> categories = new LinkedHashMap<>();
            while (rows.next()) categories.put(rows.getString(1), rows.getString(2));
            return categories;
        });
    }
}
