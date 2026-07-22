package com.dating.app.rpc;

import com.google.protobuf.Message;
import com.google.protobuf.util.JsonFormat;
import io.grpc.StatusRuntimeException;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

@RestController
@RequestMapping("/api/rpc")
public class RpcController {

    private final RpcRouteRegistry registry;

    public RpcController(RpcRouteRegistry registry) {
        this.registry = registry;
    }

    @PostMapping(value = "/{service}/{method}", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<String> call(@PathVariable String service,
                                       @PathVariable String method,
                                       @RequestAttribute(com.dating.common.auth.AuthAttributes.USER_ID) long userId,
                                       @RequestBody(required = false) String body) {
        RpcRouteRegistry.Route route = registry.find(service, method);
        if (route == null) {
            return error(HttpStatus.NOT_FOUND, Map.of("error", "unknown rpc " + service + "." + method));
        }
        try {
            Message request = RpcRouteRegistry.parseRequest(route, body, userId);
            Object response = registry.invoke(route, request, userId);
            if (response == null) {
                return error(HttpStatus.INTERNAL_SERVER_ERROR, Map.of("error", "no response"));
            }
            return ResponseEntity.ok(JsonFormat.printer().omittingInsignificantWhitespace()
                    .print((Message) response));
        } catch (RpcRouteRegistry.JsonFormatException e) {
            return error(HttpStatus.BAD_REQUEST, Map.of("error", e.getMessage()));
        } catch (StatusRuntimeException e) {
            return error(HttpStatus.BAD_REQUEST, Map.of("error", e.getStatus().getDescription() == null
                    ? e.getStatus().getCode().name() : e.getStatus().getDescription()));
        } catch (RuntimeException e) {
            return bizOrServerError(e);
        } catch (com.google.protobuf.InvalidProtocolBufferException e) {
            return error(HttpStatus.INTERNAL_SERVER_ERROR, Map.of("error", "serialize failed"));
        }
    }

    private ResponseEntity<String> bizOrServerError(RuntimeException e) {
        Integer code = bizCode(e);
        if (code != null) {
            return error(HttpStatus.BAD_REQUEST, Map.of("code", code, "error", String.valueOf(e.getMessage())));
        }
        return error(HttpStatus.INTERNAL_SERVER_ERROR, Map.of("error", "internal error"));
    }

    private static Integer bizCode(RuntimeException e) {
        if (!RpcRouteRegistry.isBizError(e)) {
            return null;
        }
        try {
            Object v = e.getClass().getMethod("getCode").invoke(e);
            return v instanceof Integer i ? i : null;
        } catch (ReflectiveOperationException ex) {
            return null;
        }
    }

    private static ResponseEntity<String> error(HttpStatus status, Map<String, Object> body) {
        String json = body.entrySet().stream()
                .map(en -> "\"" + en.getKey() + "\":" + (en.getValue() instanceof Number
                        ? en.getValue() : "\"" + escape(String.valueOf(en.getValue())) + "\""))
                .reduce((a, b) -> a + "," + b).orElse("");
        return ResponseEntity.status(status).contentType(MediaType.APPLICATION_JSON)
                .body("{" + json + "}");
    }

    private static String escape(String s) {
        return s.replace("\\", "\\\\").replace("\"", "\\\"");
    }
}
