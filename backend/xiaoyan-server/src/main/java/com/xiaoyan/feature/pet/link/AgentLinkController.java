package com.xiaoyan.feature.pet.link;

import com.xiaoyan.feature.pet.entity.Pet;
import com.xiaoyan.feature.pet.entity.PetAgentKey;
import com.xiaoyan.feature.pet.mapper.PetMapper;
import com.xiaoyan.feature.pet.mapper.PetWritableMapper;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import javax.servlet.http.HttpServletRequest;
import java.time.LocalDateTime;

/** 托管链接落地页：HTML / txt / json 三态，主人一眼看懂，智能体读配置与规则。 */
@RestController
public class AgentLinkController {

    private final AgentLinkService links;
    private final PetWritableMapper.AgentKeys keys;
    private final PetMapper pets;

    public AgentLinkController(AgentLinkService links, PetWritableMapper.AgentKeys keys, PetMapper pets) {
        this.links = links;
        this.keys = keys;
        this.pets = pets;
    }

    @GetMapping(path = "/p/{token}", produces = MediaType.TEXT_HTML_VALUE)
    public ResponseEntity<String> page(@PathVariable String token,
                                       @RequestParam(value = "format", required = false) String format,
                                       HttpServletRequest request) {
        PetAgentKey key = links.resolve(token);
        if (key == null) return noCache(links.revokedPage(), MediaType.TEXT_HTML_VALUE);
        Pet pet = pets.selectById(key.getPetId());
        if (pet == null) return noCache(links.revokedPage(), MediaType.TEXT_HTML_VALUE);
        key.setLastUsedAt(LocalDateTime.now());
        keys.updateById(key);

        String scheme = request.getScheme();
        String host = request.getServerName() + (request.getServerPort() == 80
                || request.getServerPort() == 443 ? "" : ":" + request.getServerPort());
        String config = links.configJson(token, scheme, host);
        if ("json".equalsIgnoreCase(format)) {
            return noCache(config, MediaType.APPLICATION_JSON_VALUE);
        }
        if ("txt".equalsIgnoreCase(format)) {
            return noCache(links.textPage(pet.getName(), token, config), MediaType.TEXT_PLAIN_VALUE);
        }
        return noCache(links.htmlPage(pet.getName(), token, config), MediaType.TEXT_HTML_VALUE);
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
