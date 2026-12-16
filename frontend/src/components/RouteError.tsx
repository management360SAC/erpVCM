// src/components/RouteError.tsx
// errorElement del router: distingue un 404 real de un error de render/carga de chunk.
import { isRouteErrorResponse, useRouteError } from "react-router-dom";
import { Box, Button, Typography } from "@mui/material";

export function NotFoundView() {
  return (
    <Box sx={{ p: 4 }}>
      <Typography variant="h5" fontWeight={800}>
        404 • Página no encontrada
      </Typography>
      <Button href="/dashboard" sx={{ mt: 2 }} variant="contained">
        Ir al Dashboard
      </Button>
    </Box>
  );
}

export default function RouteError() {
  const error = useRouteError();

  if (isRouteErrorResponse(error) && error.status === 404) return <NotFoundView />;

  // El detalle técnico solo en desarrollo; al usuario, un mensaje genérico.
  if (import.meta.env.DEV) console.error("Route error:", error);

  return (
    <Box sx={{ p: 4 }} role="alert">
      <Typography variant="h5" fontWeight={800}>
        Algo salió mal
      </Typography>
      <Typography color="text.secondary" sx={{ mt: 1 }}>
        Ocurrió un error al mostrar esta pantalla. Si acaba de haber una actualización de la
        aplicación, recarga la página.
      </Typography>
      <Box sx={{ mt: 2, display: "flex", gap: 1 }}>
        <Button variant="contained" onClick={() => window.location.reload()}>
          Recargar
        </Button>
        <Button href="/dashboard">Ir al Dashboard</Button>
      </Box>
    </Box>
  );
}
