package com.dating.app.presence;

import com.dating.common.auth.AuthAttributes;
import com.dating.common.presence.PresenceService;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/presence")
public class PresenceController {

    private final PresenceService presence;

    public PresenceController(PresenceService presence) {
        this.presence = presence;
    }

    @PostMapping("/heartbeat")
    public ResponseEntity<Void> heartbeat(@RequestAttribute(AuthAttributes.USER_ID) long userId) {
        presence.heartbeat(userId);
        return ResponseEntity.noContent().build();
    }
}
