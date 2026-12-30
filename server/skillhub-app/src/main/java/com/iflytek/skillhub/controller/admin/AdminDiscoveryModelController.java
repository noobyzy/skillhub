package com.iflytek.skillhub.controller.admin;

import com.iflytek.skillhub.auth.rbac.PlatformPrincipal;
import com.iflytek.skillhub.controller.BaseApiController;
import com.iflytek.skillhub.dto.ApiResponse;
import com.iflytek.skillhub.dto.ApiResponseFactory;
import com.iflytek.skillhub.dto.DiscoveryModelConfiguration;
import com.iflytek.skillhub.search.postgres.DiscoveryModelSettings;
import com.iflytek.skillhub.service.AuditRequestContext;
import com.iflytek.skillhub.service.DiscoveryModelAdminService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/admin/discovery-models")
@PreAuthorize("hasRole('SUPER_ADMIN')")
public class AdminDiscoveryModelController extends BaseApiController {
    private final DiscoveryModelAdminService service;

    public AdminDiscoveryModelController(DiscoveryModelAdminService service, ApiResponseFactory responses) {
        super(responses);
        this.service = service;
    }

    @GetMapping
    public ResponseEntity<ApiResponse<DiscoveryModelConfiguration>> read() {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(ok("response.success.read", service.read()));
    }

    @PutMapping("/{kind}")
    public ResponseEntity<ApiResponse<DiscoveryModelConfiguration>> update(
            @PathVariable DiscoveryModelSettings.Kind kind, @RequestBody DiscoveryModelConfiguration.Update input,
            @AuthenticationPrincipal PlatformPrincipal principal, HttpServletRequest request) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(ok("response.success.updated",
                service.update(kind, input, principal.userId(), AuditRequestContext.from(request))));
    }
}
