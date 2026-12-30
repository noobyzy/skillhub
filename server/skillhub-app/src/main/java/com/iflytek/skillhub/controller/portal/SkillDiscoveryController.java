package com.iflytek.skillhub.controller.portal;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.ObjectWriter;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.iflytek.skillhub.controller.BaseApiController;
import com.iflytek.skillhub.domain.shared.exception.LocalizedDomainException;
import com.iflytek.skillhub.domain.namespace.NamespaceRole;
import com.iflytek.skillhub.dto.ApiResponse;
import com.iflytek.skillhub.dto.ApiResponseFactory;
import com.iflytek.skillhub.dto.SkillDiscoveryRequest;
import com.iflytek.skillhub.dto.SkillDiscoveryResponse;
import com.iflytek.skillhub.ratelimit.RateLimit;
import com.iflytek.skillhub.service.SkillDiscoveryAppService;
import io.swagger.v3.oas.annotations.Parameter;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.Locale;
import java.util.Map;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

@RestController
@ConditionalOnProperty(name = "skillhub.discovery.enabled", havingValue = "true")
public class SkillDiscoveryController extends BaseApiController {
    private final SkillDiscoveryAppService discovery;

    private final ObjectWriter writer;
    private final ApiResponseFactory responses;

    public SkillDiscoveryController(SkillDiscoveryAppService discovery, ApiResponseFactory responses, ObjectMapper mapper) {
        super(responses);
        this.discovery = discovery;
        this.writer = mapper.writer().without(SerializationFeature.INDENT_OUTPUT);
        this.responses = responses;
    }

    @PostMapping("/api/v1/skills/discover")
    @RateLimit(category = "search", authenticated = 60, anonymous = 0)
    public ApiResponse<SkillDiscoveryResponse> discover(
            @io.swagger.v3.oas.annotations.parameters.RequestBody(required = true,
                    content = @io.swagger.v3.oas.annotations.media.Content(mediaType = "application/json",
                            schema = @io.swagger.v3.oas.annotations.media.Schema(implementation = SkillDiscoveryRequest.class)))
            @RequestBody com.fasterxml.jackson.databind.JsonNode body,
            @RequestAttribute("userId") String userId,
            @RequestAttribute(value = "userNsRoles", required = false) Map<Long, NamespaceRole> roles,
            @Parameter(description = "Set to true for the first auto page to stream NDJSON progress lines followed by one API envelope")
            @RequestHeader(value = "X-Discovery-Progress", required = false) String progress,
            Locale requestLocale, HttpServletResponse response) {
        var request = SkillDiscoveryRequest.parse(body);
        if (!"true".equals(progress) || !"auto".equals(request.mode()) || request.cursor() != null) {
            return ok("response.success.read", discovery.discover(request, userId, roles, requestLocale));
        }

        // Keep the authenticated request thread and the same search quota. Until the first
        // phase starts, permission and validation errors follow normal HTTP error handling.
        try {
            var result = discovery.discover(request, userId, roles, requestLocale, phase -> writeLine(response, phase));
            writeLine(response, ok("response.success.read", result));
        } catch (UncheckedIOException disconnected) {
            // No more work or writes after a failed flush to this reader.
            if (!response.isCommitted()) throw disconnected;
        } catch (RuntimeException failure) {
            if (!response.isCommitted()) throw failure;
            // HTTP headers were sent with the first event. Signal failure in the final envelope.
            int code = failure instanceof LocalizedDomainException domain ? domain.statusCode() : 500;
            writeLine(response, responses.error(code, "error.discovery.unavailable"));
        }
        return null;
    }

    private void writeLine(HttpServletResponse response, Object value) {
        try {
            byte[] line = writer.writeValueAsBytes(value);
            if (!response.isCommitted()) {
                response.setContentType("application/x-ndjson");
                response.setHeader("Cache-Control", "no-store, no-transform");
                response.setHeader("X-Accel-Buffering", "no");
            }
            var out = response.getOutputStream();
            out.write(line);
            out.write('\n');
            response.flushBuffer();
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
    }
}
