package com.dating.user.auth;

import com.dating.common.auth.JwtService;
import com.dating.user.exception.BizException;
import com.dating.user.exception.ErrorCodes;
import com.dating.user.mapper.UserCredentialMapper;
import com.dating.user.service.UserIdentityService;
import com.dating.user.service.dto.ResolveOrCreateResult;
import com.google.i18n.phonenumbers.NumberParseException;
import com.google.i18n.phonenumbers.PhoneNumberUtil;
import com.google.i18n.phonenumbers.Phonenumber;
import org.springframework.http.ResponseEntity;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

@RestController
@RequestMapping("/api/auth")
public class AuthController {

    private static final PhoneNumberUtil PHONE_UTIL = PhoneNumberUtil.getInstance();
    private static final String DEFAULT_REGION = "US";

    private final UserIdentityService identityService;
    private final UserCredentialMapper credentialMapper;
    private final JwtService jwtService;
    private final BCryptPasswordEncoder encoder = new BCryptPasswordEncoder();

    public AuthController(UserIdentityService identityService,
                          UserCredentialMapper credentialMapper,
                          JwtService jwtService) {
        this.identityService = identityService;
        this.credentialMapper = credentialMapper;
        this.jwtService = jwtService;
    }

    public record AuthRequest(String phone, String password) {
    }

    @PostMapping("/register")
    public ResponseEntity<Map<String, Object>> register(@RequestBody AuthRequest req) {
        requireCredentials(req);
        String e164 = normalizePhone(req.phone());
        ResolveOrCreateResult r = identityService.resolveByPhone(e164, (short) 0);
        if (credentialMapper.countByUserId(r.userId()) > 0) {
            throw new BizException(ErrorCodes.CONFLICT, "phone already registered");
        }
        credentialMapper.insert(r.userId(), e164, encoder.encode(req.password()));
        return ResponseEntity.ok(Map.of("userId", r.userId(), "token", jwtService.issue(r.userId())));
    }

    @PostMapping("/login")
    public ResponseEntity<Map<String, Object>> login(@RequestBody AuthRequest req) {
        requireCredentials(req);
        String e164 = normalizePhone(req.phone());
        UserCredentialMapper.CredentialRow row = credentialMapper.findByPhone(e164);
        if (row == null || !encoder.matches(req.password(), row.getPasswordHash())) {
            throw new BizException(ErrorCodes.UNAUTHENTICATED, "invalid phone or password");
        }
        return ResponseEntity.ok(Map.of("userId", row.getUserId(), "token", jwtService.issue(row.getUserId())));
    }

    private static void requireCredentials(AuthRequest req) {
        if (req == null || req.phone() == null || req.phone().isBlank()
                || req.password() == null || req.password().length() < 6) {
            throw new BizException(ErrorCodes.INVALID_ARGUMENT, "phone required, password min 6 chars");
        }
    }

    private static String normalizePhone(String raw) {
        try {
            Phonenumber.PhoneNumber pn = PHONE_UTIL.parse(raw, DEFAULT_REGION);
            if (!PHONE_UTIL.isValidNumber(pn)) {
                throw new BizException(ErrorCodes.INVALID_ARGUMENT, "phone invalid");
            }
            return PHONE_UTIL.format(pn, PhoneNumberUtil.PhoneNumberFormat.E164);
        } catch (NumberParseException e) {
            throw new BizException(ErrorCodes.INVALID_ARGUMENT, "phone invalid");
        }
    }
}
