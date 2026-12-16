// src/components/RequireRole.tsx
// Guard de ruta por rol. Es solo UX: el backend sigue siendo quien autoriza.
import { Outlet } from "react-router-dom";
import { Box, Typography } from "@mui/material";
import { getCurrentRole, hasAnyRole } from "../utils/auth";

type Props = { roles: readonly string[] };

export default function RequireRole({ roles }: Props) {
  const role = getCurrentRole();
  if (!hasAnyRole(roles, role)) {
    return (
      <Box sx={{ p: 4 }} role="alert">
        <Typography variant="h5" fontWeight={800}>
          403 • Sin permiso
        </Typography>
        <Typography color="text.secondary" sx={{ mt: 1 }}>
          {role
            ? "Tu rol no tiene acceso a esta sección."
            : "No se pudo determinar tu rol. Cierra sesión y vuelve a ingresar."}
        </Typography>
        <a href="/dashboard">Ir al Dashboard</a>
      </Box>
    );
  }
  return <Outlet />;
}
