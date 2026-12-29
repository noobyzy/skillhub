package com.iflytek.skillhub.controller.portal;

import com.iflytek.skillhub.auth.rbac.PlatformPrincipal;
import com.iflytek.skillhub.controller.BaseApiController;
import com.iflytek.skillhub.dto.*;
import com.iflytek.skillhub.service.AuditRequestContext;
import com.iflytek.skillhub.service.SkillEditorService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.io.IOException;

@RestController
@RequestMapping("/api/web/skill-editor/{skillId}/{baseId}")
public class SkillEditorController extends BaseApiController {
    private final SkillEditorService editor;

    public SkillEditorController(ApiResponseFactory responses, SkillEditorService editor) {
        super(responses);
        this.editor = editor;
    }

    @GetMapping
    public ApiResponse<SkillEditManifest> skillEditorManifest(@AuthenticationPrincipal PlatformPrincipal actor,
            @PathVariable Long skillId, @PathVariable Long baseId) throws IOException {
        return ok("response.success.read", editor.manifest(actor, skillId, baseId));
    }

    @GetMapping("/file")
    public ApiResponse<String> skillEditorFile(@AuthenticationPrincipal PlatformPrincipal actor,
            @PathVariable Long skillId, @PathVariable Long baseId, @RequestParam String path) throws IOException {
        return ok("response.success.read", editor.file(actor, skillId, baseId, path));
    }

    @PostMapping
    public ApiResponse<SkillEditResult> submitSkillEdit(@AuthenticationPrincipal PlatformPrincipal actor,
            @PathVariable Long skillId, @PathVariable Long baseId, @RequestBody SkillEditRequest changes,
            HttpServletRequest request) throws IOException {
        return ok("response.success.published", editor.submit(actor, skillId, baseId,
                changes, AuditRequestContext.from(request)));
    }
}
