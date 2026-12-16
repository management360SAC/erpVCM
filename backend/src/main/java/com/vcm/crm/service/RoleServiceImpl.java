package com.vcm.crm.service;

import com.vcm.crm.dto.RoleDTO;
import com.vcm.crm.entity.Role;
import com.vcm.crm.repository.RoleRepository;
import com.vcm.crm.security.CurrentUser;
import org.springframework.stereotype.Service;

import javax.persistence.EntityNotFoundException;
import javax.transaction.Transactional;
import java.util.List;
import java.util.stream.Collectors;

@Service
public class RoleServiceImpl implements RoleService {

  private final RoleRepository repo;
  private final CurrentUser currentUser;

  public RoleServiceImpl(RoleRepository repo, CurrentUser currentUser) {
    this.repo = repo;
    this.currentUser = currentUser;
  }

  /** Rol por id, SOLO si pertenece a la organización de la sesión. */
  private Role findInOrg(Integer id) {
    Integer orgId = currentUser.orgId();
    return repo.findById(id)
        .filter(r -> orgId.equals(r.getOrgId()))
        .orElseThrow(() -> new EntityNotFoundException("Role not found: " + id));
  }

  /** El parámetro orgId que envíe el cliente se IGNORA: siempre se usa la org de la sesión. */
  @Override
  public List<RoleDTO> list(Integer ignoredOrgId) {
    List<Role> list = repo.findByOrgIdOrderByNameAsc(currentUser.orgId());
    return list.stream().map(this::toDto).collect(Collectors.toList());
  }

  @Override
  public RoleDTO get(Integer id) {
    return toDto(findInOrg(id));
  }

  @Override
  @Transactional
  public RoleDTO create(RoleDTO d) {
    if (d == null) throw new IllegalArgumentException("Body is required");
    Role e = new Role();
    copy(d, e);
    e.setOrgId(currentUser.orgId()); // nunca el orgId del body
    if (e.getIsActive() == null) e.setIsActive(true);
    return toDto(repo.save(e));
  }

  @Override
  @Transactional
  public RoleDTO update(Integer id, RoleDTO d) {
    if (d == null) throw new IllegalArgumentException("Body is required");
    Role e = findInOrg(id);
    copy(d, e);
    e.setOrgId(currentUser.orgId()); // no se permite mover un rol a otra organización
    return toDto(repo.save(e));
  }

  @Override
  @Transactional
  public void softDelete(Integer id) {
    Role e = findInOrg(id);
    e.setIsActive(false);
    repo.save(e);
  }

  /* ----------------- helpers ----------------- */

  private RoleDTO toDto(Role e) {
    RoleDTO d = new RoleDTO();
    d.setId(e.getId());
    d.setOrgId(e.getOrgId());
    d.setName(e.getName());
    d.setDescription(e.getDescription());
    d.setIsActive(e.getIsActive());
    return d;
  }

  private void copy(RoleDTO d, Role e) {
    if (d.getOrgId() != null) e.setOrgId(d.getOrgId());
    if (d.getName() != null) e.setName(d.getName());
    e.setDescription(d.getDescription()); // puede ser null
    if (d.getIsActive() != null) e.setIsActive(d.getIsActive());
  }
}
