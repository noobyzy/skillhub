package com.iflytek.skillhub.config;

import com.iflytek.skillhub.search.SkillCardFilters;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.media.ArraySchema;
import io.swagger.v3.oas.models.media.ComposedSchema;
import io.swagger.v3.oas.models.media.Schema;
import io.swagger.v3.oas.models.media.StringSchema;
import io.swagger.v3.oas.models.servers.Server;
import org.springdoc.core.customizers.OpenApiCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.List;

/**
 * OpenAPI metadata configuration for generated API documentation.
 */
@Configuration
public class OpenApiConfig {

    @Bean
    public OpenAPI skillhubOpenAPI() {
        return new OpenAPI()
                .info(new Info()
                        .title("SkillHub API")
                        .description("Skills Registry Platform")
                        .version("0.1.0-beta.7"))
                .servers(List.of(
                        new Server().url("http://localhost:8080").description("Local development")
                ));
    }

    /** Requests accept the legacy scalar too. A result still has one coverage classification. */
    @Bean
    public OpenApiCustomizer searchCoverageSchema() {
        return api -> {
            if (api.getComponents() == null || api.getComponents().getSchemas() == null) return;
            var filters = api.getComponents().getSchemas().get("SkillSearchFilters");
            if (filters == null || filters.getProperties() == null) return;
            var values = new ArraySchema();
            values.setItems(new StringSchema()._enum(SkillCardFilters.COVERAGES));
            values.setMinItems(1);
            var legacy = new StringSchema()._enum(SkillCardFilters.COVERAGES).description("Legacy single selection");
            var coverage = new ComposedSchema();
            coverage.addOneOfItem(values);
            coverage.addOneOfItem(legacy);
            coverage.setDescription("Select either or both ranges. Omit for no restriction, including unclassified versions. Order and duplicates are ignored.");
            coverage.setExample(SkillCardFilters.COVERAGES);
            filters.addProperty("os", coverage);
        };
    }

    @Bean
    public OpenApiCustomizer scimGroupPatchValueSchema() {
        return api -> {
            if (api.getComponents() == null || api.getComponents().getSchemas() == null) {
                return;
            }
            var operation = api.getComponents().getSchemas().get("ScimGroupPatchOperation");
            if (operation != null) {
                var value = new ComposedSchema();
                value.setDescription("Display name, member array, or attributes when path is omitted");
                value.setNullable(true);
                value.addOneOfItem(new StringSchema());
                value.addOneOfItem(new ArraySchema().items(
                        new Schema<>().$ref("#/components/schemas/ScimGroupMemberRequest")));
                value.addOneOfItem(new Schema<>().$ref("#/components/schemas/ScimGroupPatchFields"));
                operation.addProperty("value", value);
            }
        };
    }
}
