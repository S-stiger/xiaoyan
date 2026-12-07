package com.xiaoyan.feature.divination;

import com.xiaoyan.feature.auth.AuthContext;
import com.xiaoyan.common.ApiResponse;
import com.xiaoyan.feature.divination.dto.RecordRequest;
import com.xiaoyan.feature.divination.dto.RecordVO;
import com.xiaoyan.feature.divination.service.CastingRecordService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import javax.validation.Valid;
import java.util.List;

@RestController
@RequestMapping("/api/divination")
public class CastingRecordController {

    private final CastingRecordService service;

    public CastingRecordController(CastingRecordService service) {
        this.service = service;
    }

    /** 静默上报：失败不影响前端缓存与当前流程。 */
    @PostMapping("/records")
    public ApiResponse<Long> save(@Valid @RequestBody RecordRequest request) {
        return ApiResponse.ok(service.save(AuthContext.currentUserId(), request));
    }

    @GetMapping("/records")
    public ApiResponse<List<RecordVO>> list(@RequestParam(defaultValue = "100") int limit) {
        return ApiResponse.ok(service.list(AuthContext.currentUserId(), limit));
    }
}
