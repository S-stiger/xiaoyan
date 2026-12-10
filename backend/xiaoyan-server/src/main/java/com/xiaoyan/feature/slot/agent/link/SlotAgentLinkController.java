package com.xiaoyan.feature.slot.agent.link;

import com.xiaoyan.feature.slot.agent.entity.SlotAgentKey;
import com.xiaoyan.feature.slot.agent.mapper.SlotAgentMapper;
import com.xiaoyan.infra.web.PublicUrl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import javax.servlet.http.HttpServletRequest;
import java.time.LocalDateTime;

/** 托管链接落地页：HTML / txt / json 三态。 */
@RestController
public class SlotAgentLinkController {

    private final SlotAgentLinkService links;
    private final SlotAgentMapper keys;

    public SlotAgentLinkController(SlotAgentLinkService links, SlotAgentMapper keys) {
        this.links = links;
        this.keys = keys;
    }

    @GetMapping(path = "/s/{token}", produces = MediaType.TEXT_HTML_VALUE)
    public ResponseEntity<String> page(@PathVariable String token,
                                       @RequestParam(value = "format", required = false) String format,
                                       HttpServletRequest request) {
        SlotAgentKey key = links.resolve(token);
        if (key == null) return noCache(links.revokedPage(), MediaType.TEXT_HTML_VALUE);
        key.setLastUsedAt(LocalDateTime.now());
        keys.updateById(key);

        String config = links.configJson(token, PublicUrl.base(request));
        if ("json".equalsIgnoreCase(format)) {
            return noCache(config, MediaType.APPLICATION_JSON_VALUE);
        }
        if ("txt".equalsIgnoreCase(format)) {
            return noCache(links.textPage(token, key.getLossHint(), config), MediaType.TEXT_PLAIN_VALUE);
        }
        return noCache(links.htmlPage(token, key.getLossHint(), config), MediaType.TEXT_HTML_VALUE);
    }

    private static ResponseEntity<String> noCache(String body, String type) {
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(type))
                .header("Cache-Control", "no-store")
                .header("X-Robots-Tag", "noindex, nofollow")
                .header("Referrer-Policy", "no-referrer")
                .body(body);
    }
}
