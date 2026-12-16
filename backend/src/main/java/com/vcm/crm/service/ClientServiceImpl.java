package com.vcm.crm.service;

import com.vcm.crm.dto.ClientDtos;
import com.vcm.crm.entity.Client;
import com.vcm.crm.repository.ClientRepository;
import com.vcm.crm.security.CurrentUser;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.NoSuchElementException;
import java.util.stream.Collectors;

/**
 * Clientes. Todas las operaciones están acotadas a la organización de la sesión: un id de otra
 * organización responde "no encontrado" (404) igual que uno inexistente.
 */
@Service
@RequiredArgsConstructor
public class ClientServiceImpl implements ClientService {

    private final ClientRepository repo;
    private final CurrentUser currentUser;

    @Override
    @Transactional(readOnly = true)
    public List<ClientDtos.ClientResponse> list() {
        return repo.findByOrgId(currentUser.orgId()).stream()
                .map(this::toResp)
                .collect(Collectors.toList());
    }

    @Override
    @Transactional(readOnly = true)
    public ClientDtos.ClientResponse get(Integer id) {
        return toResp(requireOwned(id));
    }

    @Override
    @Transactional
    public ClientDtos.ClientResponse create(ClientDtos.CreateClientRequest req) {
        // req.orgId se ignora: no se puede crear un cliente en otra organización.
        Integer orgId = currentUser.orgId();
        String legalName = req.getLegalName().trim();

        // Validación simple de duplicados por org + legalName
        if (repo.existsByOrgIdAndLegalNameIgnoreCase(orgId, legalName)) {
            throw new IllegalArgumentException("Ya existe un cliente con esa razón social en la organización.");
        }

        Client c = new Client();
        c.setOrgId(orgId);
        c.setLegalName(legalName);
        c.setTaxId(req.getTaxId());
        c.setEmail(req.getEmail());
        c.setPhone(req.getPhone());
        c = repo.save(c);
        return toResp(c);
    }

    @Override
    @Transactional
    public ClientDtos.ClientResponse update(Integer id, ClientDtos.UpdateClientRequest req) {
        Client c = requireOwned(id);

        if (req.getLegalName() != null) c.setLegalName(req.getLegalName().trim());
        if (req.getTaxId() != null) c.setTaxId(req.getTaxId());
        if (req.getEmail() != null) c.setEmail(req.getEmail());
        if (req.getPhone() != null) c.setPhone(req.getPhone());

        c = repo.save(c);
        return toResp(c);
    }

    @Override
    @Transactional
    public void delete(Integer id) {
        Client c = requireOwned(id);
        repo.delete(c);
    }

    private Client requireOwned(Integer id) {
        return repo.findByIdAndOrgId(id, currentUser.orgId())
                .orElseThrow(() -> new NoSuchElementException("Cliente no encontrado: " + id));
    }

    private ClientDtos.ClientResponse toResp(Client c) {
        ClientDtos.ClientResponse r = new ClientDtos.ClientResponse();
        r.setId(c.getId());
        r.setOrgId(c.getOrgId());
        r.setLegalName(c.getLegalName());
        r.setTaxId(c.getTaxId());
        r.setEmail(c.getEmail());
        r.setPhone(c.getPhone());
        return r;
    }
}
