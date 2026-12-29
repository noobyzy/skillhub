package com.iflytek.skillhub.controller.portal;

import com.iflytek.skillhub.controller.BaseApiController;
import com.iflytek.skillhub.dto.ApiResponse;
import com.iflytek.skillhub.dto.ApiResponseFactory;
import com.iflytek.skillhub.repository.CapabilityCatalog;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import java.util.Map;

@RestController
public class CapabilityController extends BaseApiController {
    private final CapabilityCatalog catalog;

    public CapabilityController(ApiResponseFactory responses, CapabilityCatalog catalog) {
        super(responses);
        this.catalog = catalog;
    }

    @GetMapping("/api/web/labels/capabilities")
    public ApiResponse<Map<String,String>> categories() {
        return ok("response.success.read", catalog.categories());
    }
}
