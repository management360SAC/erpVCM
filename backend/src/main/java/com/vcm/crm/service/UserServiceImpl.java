// backend/src/main/java/com/vcm/crm/service/UserServiceImpl.java
package com.vcm.crm.service;

import com.vcm.crm.dto.UserDtos.CreateUserRequest;
import com.vcm.crm.dto.UserDtos.UpdateUserRequest;
import com.vcm.crm.dto.UserDtos.UserResponse;
import com.vcm.crm.entity.Usuario;
import com.vcm.crm.repository.UsuarioRepository;
import com.vcm.crm.security.CurrentUser;
import lombok.RequiredArgsConstructor;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

import javax.persistence.EntityNotFoundException;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class UserServiceImpl implements UserService {

  private final UsuarioRepository usuarioRepository;
  private final PasswordEncoder passwordEncoder;
  private final CurrentUser currentUser;

  private static final int MIN_PASSWORD_LENGTH = 8;

  /** Roles existentes en el sistema (db/mysql-init + roles que ofrece el frontend). */
  private static final Set<String> ALLOWED_ROLES = Collections.unmodifiableSet(new HashSet<>(Arrays.asList(
      "ADMIN", "MANAGER", "OPERADOR", "USER", "COMERCIAL", "OPERACIONES", "DIRECCION")));

  /** Carga un usuario SOLO si pertenece a la organización de la sesión; si no, "no encontrado". */
  private Usuario findInOrg(Integer id) {
    Integer orgId = currentUser.orgId();
    return usuarioRepository.findById(id)
        .filter(u -> orgId.equals(u.getOrgId()))
        .orElseThrow(() -> new EntityNotFoundException("Usuario no encontrado"));
  }

  private static String normalizeRole(String role) {
    String r = role.trim().toUpperCase();
    if (!ALLOWED_ROLES.contains(r)) {
      throw new IllegalArgumentException("Rol inválido: " + role);
    }
    return r;
  }

  private static void validatePassword(String password) {
    if (password == null || password.length() < MIN_PASSWORD_LENGTH) {
      throw new IllegalArgumentException(
          "La contraseña debe tener al menos " + MIN_PASSWORD_LENGTH + " caracteres");
    }
  }

  @Override
  public List<UserResponse> list() {
    Integer orgId = currentUser.orgId();
    // UsuarioRepository no tiene findByOrgId (fuera de este scope); se filtra en memoria.
    return usuarioRepository.findAll()
        .stream()
        .filter(u -> orgId.equals(u.getOrgId()))
        .map(this::toResponse)
        .collect(Collectors.toList());
  }

  @Override
  public UserResponse get(Integer id) {
    return toResponse(findInOrg(id));
  }

  @Override
  public UserResponse create(CreateUserRequest req) {
    validatePassword(req.getPassword());
    String role = (req.getRole() == null || req.getRole().trim().isEmpty())
        ? "USER" : normalizeRole(req.getRole());
    if (usuarioRepository.existsByUsername(req.getUsername())) {
      throw new IllegalStateException("El nombre de usuario ya existe");
    }

    Usuario u = new Usuario();
    u.setOrgId(currentUser.orgId()); // nunca el orgId del body
    u.setUsername(req.getUsername());
    u.setNombre(req.getName());
    u.setEmail(req.getEmail());
    u.setPassword(passwordEncoder.encode(req.getPassword()));
    u.setRol(role);
    u.setIsActive(req.getActive() != null ? req.getActive() : Boolean.TRUE);

    // extras
    u.setDireccion(req.getDireccion());
    u.setCelular(req.getCelular());
    u.setDni(req.getDni());
    u.setCargo(req.getCargo());
    u.setSexo(req.getSexo());                // 👈 aquí se guarda "M"/"F"
    u.setFechaDeAlta(req.getFechaDeAlta());

    u = usuarioRepository.save(u);
    return toResponse(u);
  }

  @Override
  public UserResponse update(Integer id, UpdateUserRequest req) {
    Usuario u = findInOrg(id);

    if (req.getName()        != null) u.setNombre(req.getName());
    if (req.getEmail()       != null) u.setEmail(req.getEmail());
    if (req.getRole() != null && !req.getRole().trim().isEmpty()) {
      // Solo se valida contra la whitelist si el rol cambia (no rompe usuarios con roles heredados).
      boolean sameRole = u.getRol() != null && u.getRol().trim().equalsIgnoreCase(req.getRole().trim());
      if (!sameRole) u.setRol(normalizeRole(req.getRole()));
    }
    if (req.getActive()      != null) u.setIsActive(req.getActive());
    if (req.getDireccion()   != null) u.setDireccion(req.getDireccion());
    if (req.getCelular()     != null) u.setCelular(req.getCelular());
    if (req.getDni()         != null) u.setDni(req.getDni());
    if (req.getCargo()       != null) u.setCargo(req.getCargo());
    if (req.getSexo()        != null) u.setSexo(req.getSexo());          // 👈 aquí se actualiza
    if (req.getFechaDeAlta() != null) u.setFechaDeAlta(req.getFechaDeAlta());

    u = usuarioRepository.save(u);
    return toResponse(u);
  }

  @Override
  public void delete(Integer id) {
    usuarioRepository.delete(findInOrg(id));
  }

  @Override
  public void resetPasswordByUsername(String username, String newPassword) {
    validatePassword(newPassword);
    Integer orgId = currentUser.orgId();
    Usuario u = usuarioRepository.findByUsername(username)
        .filter(x -> orgId.equals(x.getOrgId()))
        .orElseThrow(() -> new EntityNotFoundException("Usuario no encontrado"));
    u.setPassword(passwordEncoder.encode(newPassword));
    usuarioRepository.save(u);
  }

  // ================== Mapper ==================
  private UserResponse toResponse(Usuario u) {
    UserResponse r = new UserResponse();
    r.setId(u.getId());                 // Integer -> Integer, sin Math.toIntExact
    r.setOrgId(u.getOrgId());
    r.setUsername(u.getUsername());
    r.setName(u.getNombre());
    r.setEmail(u.getEmail());
    r.setRole(u.getRol());
    r.setActive(u.getIsActive());

    r.setDireccion(u.getDireccion());
    r.setCelular(u.getCelular());
    r.setDni(u.getDni());
    r.setCargo(u.getCargo());
    r.setSexo(u.getSexo());            
    r.setFechaDeAlta(u.getFechaDeAlta());

    return r;
  }
}
