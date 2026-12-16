// src/components/GlobalAlertNotifier.tsx
import { useCallback, useEffect, useRef, useState } from "react";
import {
  Box,
  Button,
  IconButton,
  Snackbar,
  Slide,
  Typography,
  Paper,
  Stack,
} from "@mui/material";
import type { SlideProps } from "@mui/material";
import CloseIcon from "@mui/icons-material/Close";
import NotificationsActiveIcon from "@mui/icons-material/NotificationsActive";
import { listAlerts, markAlertRead, type AlertItem } from "../apis/alertsApi";
import { getAccessToken, SESSION_EXPIRED_EVENT } from "../apis/http";
import { readSession } from "../apis/session";

const POLL_MS = 15000;

function SlideTransition(props: SlideProps) {
  return <Slide {...props} direction="left" />;
}

export default function GlobalAlertNotifier() {
  const [current, setCurrent] = useState<AlertItem | null>(null);
  const [open, setOpen] = useState(false);
  // Ref (no state): el intervalo vive entre renders y necesita ver siempre el set actual.
  const shownIds = useRef<Set<number>>(new Set());
  const intervalRef = useRef<ReturnType<typeof setInterval> | null>(null);

  // Lee el usuario activo de la sesión
  const getActiveUserId = () => {
    const raw = readSession("userId");
    if (!raw) return null;
    const n = Number(raw);
    return Number.isNaN(n) ? null : n;
  };

  // Carga la próxima alerta no leída que debe ejecutarse AHORA
  const loadNext = useCallback(async () => {
    // Sin sesión o con la pestaña oculta no se consulta nada.
    if (!getAccessToken() || document.hidden) return;
    try {
      const activeUserId = getActiveUserId();
      const page = await listAlerts({
        all: false,
        page: 0,
        size: 50,
        activo: true,
        leido: false,
        ...(activeUserId != null ? { userId: activeUserId } : {}),
      });
      if (page.content.length === 0) return;

      const now = new Date();
      const pendingAlerts = page.content.filter((alert) => {
        if (shownIds.current.has(alert.id)) return false; // no repetir en esta sesión
        if (alert.readAt) return false; // ya leída
        if (activeUserId && alert.userId && alert.userId !== activeUserId) return false; // de otro usuario
        if (!alert.proximaEjecucion) return true; // sin fecha: mostrar ya
        return new Date(alert.proximaEjecucion) <= now;
      });

      if (pendingAlerts.length > 0) {
        // Más antigua primero
        pendingAlerts.sort((a, b) => {
          const timeA = a.proximaEjecucion ? new Date(a.proximaEjecucion).getTime() : 0;
          const timeB = b.proximaEjecucion ? new Date(b.proximaEjecucion).getTime() : 0;
          return timeA - timeB;
        });
        const nextAlert = pendingAlerts[0];
        shownIds.current.add(nextAlert.id);
        setCurrent(nextAlert);
        setOpen(true);
      }
    } catch {
      // Fallo de red/permiso: se reintenta en el próximo ciclo, sin ruido en consola.
    }
  }, []);

  useEffect(() => {
    const stop = () => {
      if (intervalRef.current) {
        clearInterval(intervalRef.current);
        intervalRef.current = null;
      }
    };
    const start = () => {
      stop();
      if (document.hidden || !getAccessToken()) return;
      void loadNext();
      intervalRef.current = setInterval(() => void loadNext(), POLL_MS);
    };

    // Pausar con la pestaña oculta; al volver, consultar de inmediato.
    const onVisibility = () => (document.hidden ? stop() : start());
    // Detener al cerrar sesión (la expiración de http.ts emite este evento).
    const onSessionExpired = () => {
      stop();
      setOpen(false);
      setCurrent(null);
    };

    start();
    document.addEventListener("visibilitychange", onVisibility);
    window.addEventListener(SESSION_EXPIRED_EVENT, onSessionExpired);
    return () => {
      stop();
      document.removeEventListener("visibilitychange", onVisibility);
      window.removeEventListener(SESSION_EXPIRED_EVENT, onSessionExpired);
    };
  }, [loadNext]);

  const handleClose = async (_?: unknown, reason?: string) => {
    if (reason === "clickaway") return;

    setOpen(false);

    if (current) {
      try {
        await markAlertRead(current.id);
      } catch {
        /* se reintentará cuando vuelva a aparecer en el listado */
      }
    }

    setCurrent(null);
    setTimeout(() => void loadNext(), 1000);
  };

  if (!current) return null;

  return (
    <Snackbar
      open={open}
      onClose={handleClose}
      autoHideDuration={12000}
      anchorOrigin={{ vertical: "bottom", horizontal: "right" }}
      TransitionComponent={SlideTransition}
      sx={{
        zIndex: (theme) => theme.zIndex.snackbar + 1000,
      }}
    >
      <Paper
        elevation={8}
        sx={{
          p: 2.5,
          maxWidth: 380,
          borderRadius: 3,
          bgcolor: "background.paper",
          boxShadow: "0 8px 32px rgba(0,0,0,0.12)",
          border: "2px solid #0ea5e9",
        }}
      >
        <Stack direction="row" spacing={2} alignItems="flex-start">
          <Box
            sx={{
              width: 40,
              height: 40,
              borderRadius: "50%",
              bgcolor: "#0ea5e9",
              display: "flex",
              alignItems: "center",
              justifyContent: "center",
              flexShrink: 0,
              animation: "pulse 2s infinite",
              "@keyframes pulse": {
                "0%, 100%": { opacity: 1 },
                "50%": { opacity: 0.7 },
              },
            }}
          >
            <NotificationsActiveIcon sx={{ fontSize: 22, color: "#fff" }} />
          </Box>

          <Box sx={{ flex: 1, minWidth: 0 }}>
            <Typography
              variant="subtitle1"
              sx={{
                fontWeight: 700,
                mb: 0.5,
                wordBreak: "break-word",
                color: "#0ea5e9",
              }}
            >
              {current.titulo || current.title}
            </Typography>

            {(current.descripcion || current.message) && (
              <Typography
                variant="body2"
                sx={{
                  color: "text.primary",
                  mb: 1,
                  wordBreak: "break-word",
                  lineHeight: 1.5,
                }}
              >
                {current.descripcion || current.message}
              </Typography>
            )}

            <Typography
              variant="caption"
              sx={{
                color: "text.disabled",
                display: "block",
                mt: 1,
              }}
            >
              {current.canal || "Recordatorio en la app"}
            </Typography>
          </Box>

          <IconButton
            size="small"
            aria-label="Cerrar alerta"
            onClick={handleClose}
            sx={{
              color: "text.secondary",
              "&:hover": { color: "error.main" },
            }}
          >
            <CloseIcon fontSize="small" />
          </IconButton>
        </Stack>

        <Box sx={{ display: "flex", justifyContent: "flex-end", gap: 1, mt: 2 }}>
          <Button
            size="small"
            onClick={handleClose}
            variant="contained"
            sx={{
              bgcolor: "#0ea5e9",
              "&:hover": { bgcolor: "#0284c7" },
            }}
          >
            Entendido
          </Button>
        </Box>
      </Paper>
    </Snackbar>
  );
}
