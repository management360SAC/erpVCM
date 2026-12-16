package com.vcm.crm.controller;

import com.vcm.crm.entity.Usuario;
import com.vcm.crm.repository.UsuarioRepository;
import com.vcm.crm.security.JwtUtil;
import com.vcm.crm.security.SlidingWindowRateLimiter;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jws;
import lombok.Data;
import javax.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.core.userdetails.UserDetails;

@RestController
@RequestMapping("/api/auth")
@RequiredArgsConstructor
public class AuthController {

    private static final Logger log = LoggerFactory.getLogger(AuthController.class);

    private static final String GENERIC_LOGIN_ERROR = "Credenciales inválidas";

    /** 5 intentos fallidos por (usuario + IP) en 15 minutos => 429. */
    private static final SlidingWindowRateLimiter LOGIN_FAILURES =
            new SlidingWindowRateLimiter(5, 15 * 60 * 1000L);

    private final AuthenticationManager authManager;
    private final JwtUtil jwtUtil;
    private final UsuarioRepository usuarioRepository;

    @PostMapping("/login")
    public ResponseEntity<?> login(@RequestBody LoginRequest req, HttpServletRequest http) {
        String username = req != null ? req.getUsername() : null;
        String password = req != null ? req.getPassword() : null;

        // Clave = usuario + IP remota. Se usa getRemoteAddr() (no X-Forwarded-For, que el
        // cliente puede falsificar para esquivar el límite). Detrás de un proxy inverso
        // sin forward-headers configurados, la IP es la del proxy y el límite pasa a ser
        // efectivamente por usuario.
        String key = (username == null ? "" : username.trim().toLowerCase()) + "|" + http.getRemoteAddr();

        if (LOGIN_FAILURES.isBlocked(key)) {
            log.warn("Login bloqueado por demasiados intentos fallidos (ip={})", http.getRemoteAddr());
            return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
                    .header("Retry-After", String.valueOf(LOGIN_FAILURES.retryAfterSeconds(key)))
                    .body(new ErrorResponse("Demasiados intentos fallidos. Intenta de nuevo más tarde."));
        }

        if (username == null || username.trim().isEmpty() || password == null || password.isEmpty()) {
            LOGIN_FAILURES.record(key);
            return unauthorized();
        }

        try {
            Authentication auth = authManager.authenticate(
                new UsernamePasswordAuthenticationToken(username, password)
            );

            UserDetails ud = (UserDetails) auth.getPrincipal();

            Usuario u = usuarioRepository.findByUsername(ud.getUsername()).orElse(null);
            if (u == null) {
                LOGIN_FAILURES.record(key);
                return unauthorized();
            }

            LOGIN_FAILURES.reset(key);

            LoginResponse resp = new LoginResponse();
            resp.setAccessToken(jwtUtil.generateAccessToken(ud.getUsername(), u.getRol()));
            resp.setRefreshToken(jwtUtil.generateRefreshToken(ud.getUsername()));
            resp.setUsername(ud.getUsername());
            resp.setUserId(u.getId());

            return ResponseEntity.ok(resp);

        } catch (AuthenticationException e) {
            // Credenciales erróneas, usuario inexistente/deshabilitado, etc.: mismo mensaje
            // para todos los casos (no revelar si el usuario existe).
            LOGIN_FAILURES.record(key);
            log.info("Login fallido (ip={})", http.getRemoteAddr());
            return unauthorized();
        } catch (Exception e) {
            log.error("Error inesperado durante el login", e);
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                    .body(new ErrorResponse("Error interno del servidor"));
        }
    }

    private ResponseEntity<?> unauthorized() {
        return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(new ErrorResponse(GENERIC_LOGIN_ERROR));
    }

    @PostMapping("/refresh")
    public ResponseEntity<?> refresh(@RequestBody RefreshRequest req) {
        String refreshToken = req.getRefreshToken();
        if (refreshToken == null || refreshToken.trim().isEmpty()) {
            return ResponseEntity.badRequest().body(new ErrorResponse("refreshToken es requerido"));
        }

        Jws<Claims> jws;
        try {
            jws = jwtUtil.parse(refreshToken);
        } catch (JwtException | IllegalArgumentException e) {
            return ResponseEntity.status(401).body(new ErrorResponse("Refresh token inválido o expirado"));
        }

        String type = jws.getBody().get("type", String.class);
        if (!"refresh".equals(type)) {
            return ResponseEntity.status(401).body(new ErrorResponse("El token enviado no es un refresh token"));
        }

        String username = jws.getBody().getSubject();
        Usuario u = username == null ? null : usuarioRepository.findByUsername(username).orElse(null);
        if (u == null || Boolean.FALSE.equals(u.getIsActive())) {
            return ResponseEntity.status(401).body(new ErrorResponse("Usuario no encontrado o inactivo"));
        }

        LoginResponse resp = new LoginResponse();
        resp.setAccessToken(jwtUtil.generateAccessToken(username, u.getRol()));
        // El mismo refresh token sigue vigente hasta su propia expiración (7 días);
        // no se rota en cada uso para mantener esto simple.
        resp.setRefreshToken(refreshToken);
        resp.setUsername(username);
        resp.setUserId(u.getId());

        return ResponseEntity.ok(resp);
    }

    @Data
    public static class RefreshRequest {
        private String refreshToken;
    }

    @Data
    public static class ErrorResponse {
        private final String message;
        public String getError() { return message; } // compat: algunas pantallas leen "error"
    }

    @Data
    public static class LoginRequest {
        private String username;
        private String password;
    }

    @Data
    public static class LoginResponse {
        private String accessToken;
        private String refreshToken;
        private String username;
        private Integer userId;
    }
}