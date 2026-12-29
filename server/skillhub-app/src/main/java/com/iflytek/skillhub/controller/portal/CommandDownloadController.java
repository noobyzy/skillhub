package com.iflytek.skillhub.controller.portal;

import com.iflytek.skillhub.controller.BaseApiController;
import com.iflytek.skillhub.domain.namespace.NamespaceRole;
import com.iflytek.skillhub.dto.*;
import com.iflytek.skillhub.ratelimit.RateLimit;
import com.iflytek.skillhub.service.AuditRequestContext;
import com.iflytek.skillhub.service.CommandDownloadService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.core.io.InputStreamResource;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import java.io.IOException;
import java.util.Map;
import java.util.Set;

@RestController
@RequestMapping("/api/web")
public class CommandDownloadController extends BaseApiController {
    private final CommandDownloadService downloads;

    public CommandDownloadController(ApiResponseFactory responses, CommandDownloadService downloads) {
        super(responses);
        this.downloads = downloads;
    }

    @GetMapping("/skills/{namespace}/{slug}/versions/{version}/command")
    @RateLimit(category = "download", authenticated = 120, anonymous = 30)
    public ResponseEntity<ApiResponse<CommandDownloadResponse>> command(
            @PathVariable String namespace, @PathVariable String slug, @PathVariable String version,
            @RequestParam Long skillId, @RequestAttribute(required=false) String userId,
            @RequestAttribute(required=false) Map<Long,NamespaceRole> userNsRoles,
            @RequestAttribute(required=false) Set<String> platformRoles,
            @RequestHeader("X-SkillHub-Command") String requested, HttpServletRequest request) throws IOException {
        var info = downloads.issue(namespace, slug, version, skillId, userId,
                userNsRoles == null ? Map.of() : userNsRoles, platformRoles == null ? Set.of() : platformRoles,
                request.isSecure(), AuditRequestContext.from(request));
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(ok("response.success.read", info));
    }

    @GetMapping(value="/command-download", produces="application/zip")
    @RateLimit(category = "download", authenticated = 120, anonymous = 30)
    public ResponseEntity<InputStreamResource> download(@RequestHeader("X-SkillHub-Ticket") String ticket,
                                                       HttpServletRequest request) throws IOException {
        var result = downloads.consume(ticket, request.isSecure(), AuditRequestContext.from(request));
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .contentLength(result.contentLength()).contentType(MediaType.parseMediaType("application/zip"))
                .body(new InputStreamResource(result.openContent()));
    }
}
