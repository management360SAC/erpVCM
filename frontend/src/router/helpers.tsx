// src/router/helpers.tsx
import { Suspense } from "react";
import { generatePath, Navigate, Outlet, useLocation, useParams } from "react-router-dom";
import { Box, CircularProgress } from "@mui/material";

/** Raíz: Suspense para los chunks por ruta. Su errorElement (en el router) cubre errores de render. */
export function Root() {
  return (
    <Suspense
      fallback={
        <Box sx={{ display: "grid", placeItems: "center", minHeight: "60vh" }}>
          <CircularProgress aria-label="Cargando" />
        </Box>
      }
    >
      <Outlet />
    </Suspense>
  );
}

/** Alias → ruta canónica, conservando query/hash. Los segmentos :filter/:subfilter que ninguna página lee se descartan. */
export function Redirect({ to }: { to: string }) {
  const { search, hash } = useLocation();
  return <Navigate to={{ pathname: to, search, hash }} replace />;
}

/** Alias con parámetros (p. ej. /catalogo/servicios/:id → /servicios/:id). */
export function RedirectWithParams({ to }: { to: string }) {
  const params = useParams();
  const { search, hash } = useLocation();
  return <Navigate to={{ pathname: generatePath(to, params), search, hash }} replace />;
}

