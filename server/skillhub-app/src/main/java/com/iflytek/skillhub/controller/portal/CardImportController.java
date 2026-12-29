package com.iflytek.skillhub.controller.portal;

import com.iflytek.skillhub.auth.rbac.PlatformPrincipal;
import com.iflytek.skillhub.controller.BaseApiController;
import com.iflytek.skillhub.domain.skill.SkillVisibility;
import com.iflytek.skillhub.dto.*;
import com.iflytek.skillhub.service.*;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/web/card-imports/{batch}")
public class CardImportController extends BaseApiController {
    private final CardImportStaging staging;
    private final CardImportService imports;

    public CardImportController(ApiResponseFactory responses, CardImportStaging staging, CardImportService imports) {
        super(responses);
        this.staging = staging;
        this.imports = imports;
    }

    @GetMapping("/chunks/{kind}")
    public ApiResponse<Long> offset(@AuthenticationPrincipal PlatformPrincipal principal,
            @PathVariable UUID batch, @PathVariable String kind) throws IOException {
        return ok("response.success.read", staging.offset(CardImportService.requireAdmin(principal), batch, kind));
    }

    @PostMapping(value="/chunks/{kind}", consumes="multipart/form-data")
    public ApiResponse<Long> append(@AuthenticationPrincipal PlatformPrincipal principal, @PathVariable UUID batch,
            @PathVariable String kind, @RequestParam long offset, @RequestParam String sha256,
            @RequestParam MultipartFile file) throws IOException {
        return ok("response.success.read", staging.append(CardImportService.requireAdmin(principal),
                batch, kind, offset, sha256, file));
    }

    @PostMapping("/preview")
    public ApiResponse<List<CardImportRow>> preview(@AuthenticationPrincipal PlatformPrincipal principal,
            @PathVariable UUID batch, @RequestParam String namespace) throws IOException {
        var items = staging.prepare(CardImportService.requireAdmin(principal), batch);
        return ok("response.success.read", imports.preview(principal, namespace, items));
    }

    @PostMapping("/items/{index}")
    public ApiResponse<CardImportRow> apply(@AuthenticationPrincipal PlatformPrincipal principal,
            @PathVariable UUID batch, @PathVariable int index, @RequestParam String namespace,
            @RequestParam(defaultValue="NAMESPACE_ONLY") SkillVisibility visibility,
            @RequestParam(defaultValue="false") boolean confirmWarnings, HttpServletRequest request) throws IOException {
        var item = staging.item(CardImportService.requireAdmin(principal), batch, index);
        return ok("response.success.published", imports.apply(principal, namespace, index, item, visibility,
                confirmWarnings, AuditRequestContext.from(request)));
    }

    @DeleteMapping
    public ApiResponse<Boolean> discard(@AuthenticationPrincipal PlatformPrincipal principal, @PathVariable UUID batch)
            throws IOException {
        staging.discard(CardImportService.requireAdmin(principal), batch);
        return ok("response.success.read", true);
    }
}
