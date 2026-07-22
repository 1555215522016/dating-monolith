package com.dating.app.web;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * REST 层业务异常兜底。
 *
 * <p>背景：user / match / post 三个模块各有一个同名但无共同父类的 {@code BizException}，
 * 而 {@code /api/auth/**} 这类非 RPC 的 REST 接口没有自己的 try-catch，
 * 不接管的话会冒泡到 Spring Boot 默认 /error，统一变成 500 且丢失 code 与 message，
 * 前端无法区分「手机号格式错」和「服务挂了」。
 *
 * <p>这里按异常类的全限定名注册（三个 BizException 无法同时 import），
 * 再用反射取 {@code getCode()}，与 {@code RpcRouteRegistry.isBizError} 的做法保持一致。
 */
@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    @ExceptionHandler({
            com.dating.user.exception.BizException.class,
            com.dating.match.exception.BizException.class,
            com.dating.post.exception.BizException.class,
    })
    public ResponseEntity<Map<String, Object>> handleBiz(RuntimeException e) {
        int code = bizCode(e);
        HttpStatus status = toStatus(code);
        String message = e.getMessage() == null ? "" : e.getMessage();
        log.debug("biz error handled: code={} status={} message={}", code, status.value(), message);
        return ResponseEntity.status(status).body(body(code, message));
    }

    private static Map<String, Object> body(int code, String message) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("code", code);
        out.put("error", message);
        return out;
    }

    private static int bizCode(RuntimeException e) {
        try {
            Object v = e.getClass().getMethod("getCode").invoke(e);
            return v instanceof Integer i ? i : 500;
        } catch (ReflectiveOperationException ex) {
            return 500;
        }
    }

    /**
     * 业务码 → HTTP 状态。取值与各模块 ErrorCodes 对齐：
     * 400/401/403/409/429 通用；4030 = post FORBIDDEN；5000 = post INTERNAL_ERROR；
     * 其余（1xxxx user / 13xxx match / 4xxx post）是纯业务码，统一 400 交给前端读 code。
     */
    private static HttpStatus toStatus(int code) {
        return switch (code) {
            case 401 -> HttpStatus.UNAUTHORIZED;
            case 403, 4030 -> HttpStatus.FORBIDDEN;
            case 409 -> HttpStatus.CONFLICT;
            case 429 -> HttpStatus.TOO_MANY_REQUESTS;
            case 500, 5000 -> HttpStatus.INTERNAL_SERVER_ERROR;
            default -> HttpStatus.BAD_REQUEST;
        };
    }
}
