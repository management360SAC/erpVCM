package com.vcm.crm.security;

import com.vcm.crm.entity.Usuario;
import com.vcm.crm.repository.UsuarioRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.AuthenticationCredentialsNotFoundException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.stereotype.Component;

/**
 * Resuelve la identidad del usuario autenticado a partir del token.
 *
 * Existe porque varios endpoints tomaban el {@code orgId} —y en un caso el
 * {@code userId}— de la propia petición (query param {@code orgId}, headers
 * {@code X-Org-Id} / {@code X-User-Id}), de modo que el cliente decidía a qué
 * organización pertenecía y a nombre de quién escribía. Otros sitios caían a la
 * constante 1 cuando no podían resolverlo.
 *
 * La organización y el usuario son atributos de la sesión, no datos de entrada:
 * se derivan siempre del JWT. Si no se pueden determinar, se lanza excepción en
 * vez de asumir la organización 1.
 */
@Component
@RequiredArgsConstructor
public class CurrentUser {

    private final UsuarioRepository usuarioRepository;

    /** Usuario autenticado. Lanza excepción si no hay sesión válida. */
    public Usuario require() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || !auth.isAuthenticated()) {
            throw new AuthenticationCredentialsNotFoundException("No hay usuario autenticado en el contexto.");
        }

        String username;
        Object principal = auth.getPrincipal();
        if (principal instanceof UserDetails) {
            username = ((UserDetails) principal).getUsername();
        } else {
            username = String.valueOf(principal);
        }

        if (username == null || username.trim().isEmpty() || "anonymousUser".equals(username)) {
            throw new AuthenticationCredentialsNotFoundException("No hay usuario autenticado en el contexto.");
        }

        return usuarioRepository.findByUsername(username)
                .orElseThrow(() -> new AuthenticationCredentialsNotFoundException(
                        "El usuario autenticado no existe: " + username));
    }

    /** Id de la organización del usuario autenticado. */
    public Integer orgId() {
        Integer orgId = require().getOrgId();
        if (orgId == null) {
            throw new AccessDeniedException("El usuario autenticado no tiene organización asignada.");
        }
        return orgId;
    }

    /** Igual que {@link #orgId()}, para las firmas que esperan Long. */
    public Long orgIdAsLong() {
        return orgId().longValue();
    }

    /** Id del usuario autenticado. */
    public Integer userId() {
        Integer id = require().getId();
        if (id == null) {
            throw new IllegalStateException("El usuario autenticado no tiene id.");
        }
        return id;
    }

    /** Igual que {@link #userId()}, para las firmas que esperan Long. */
    public Long userIdAsLong() {
        return userId().longValue();
    }
}
