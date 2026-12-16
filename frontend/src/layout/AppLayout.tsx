// src/layout/AppLayout.tsx
import type { ReactNode, JSX } from "react";
import { useMemo, useState } from "react";
import { useNavigate, NavLink } from "react-router-dom";
import {
  AppBar,
  Avatar,
  Box,
  Collapse,
  Container,
  Divider,
  Drawer as MuiDrawer,
  FormControl,
  IconButton,
  InputLabel,
  List,
  ListItem,
  ListItemButton,
  ListItemIcon,
  ListItemText,
  ListSubheader,
  MenuItem,
  Select,
  Toolbar,
  Typography,
} from "@mui/material";
import { styled } from "@mui/material/styles";
import type { Theme } from "@mui/material/styles";

// 🔔 Notificador global de alertas (nuevo)
import GlobalAlertNotifier from "../components/GlobalAlertNotifier";

// ====== Íconos ======
import MenuIcon from "@mui/icons-material/Menu";
import SpaceDashboardOutlinedIcon from "@mui/icons-material/SpaceDashboardOutlined";

// Gestión
import PeopleAltOutlinedIcon from "@mui/icons-material/PeopleAltOutlined";
import LocalShippingOutlinedIcon from "@mui/icons-material/LocalShippingOutlined";
import HomeRepairServiceOutlinedIcon from "@mui/icons-material/HomeRepairServiceOutlined";
import WorkOutlineIcon from "@mui/icons-material/WorkOutline";
import RequestQuoteOutlinedIcon from "@mui/icons-material/RequestQuoteOutlined";

// Pipeline
import TimelineOutlinedIcon from "@mui/icons-material/TimelineOutlined";
import TrendingUpOutlinedIcon from "@mui/icons-material/TrendingUpOutlined";
import NotificationsNoneOutlinedIcon from "@mui/icons-material/NotificationsNoneOutlined";

// Cotizaciones
import NoteAddOutlinedIcon from "@mui/icons-material/NoteAddOutlined";

// Operaciones/Postventa
import FolderOpenOutlinedIcon from "@mui/icons-material/FolderOpenOutlined";
import TrackChangesOutlinedIcon from "@mui/icons-material/TrackChangesOutlined";
import SentimentSatisfiedAltOutlinedIcon from "@mui/icons-material/SentimentSatisfiedAltOutlined";

// Reportes
import AssessmentOutlinedIcon from "@mui/icons-material/AssessmentOutlined";
import ShowChartOutlinedIcon from "@mui/icons-material/ShowChartOutlined";
import MonetizationOnOutlinedIcon from "@mui/icons-material/MonetizationOnOutlined";
import DashboardOutlinedIcon from "@mui/icons-material/DashboardOutlined";
import PaymentsOutlinedIcon from "@mui/icons-material/PaymentsOutlined";
import GroupOutlinedIcon from "@mui/icons-material/GroupOutlined";
import AccountTreeOutlinedIcon from "@mui/icons-material/AccountTreeOutlined";
import ManageSearchOutlinedIcon from "@mui/icons-material/ManageSearchOutlined";

// Marketing
import MarkEmailUnreadOutlinedIcon from "@mui/icons-material/MarkEmailUnreadOutlined";
import CampaignOutlinedIcon from "@mui/icons-material/CampaignOutlined";
import WebAssetOutlinedIcon from "@mui/icons-material/WebAssetOutlined";
import LocalOfferOutlinedIcon from "@mui/icons-material/LocalOfferOutlined";

// Asistente IA
import SmartToyOutlinedIcon from "@mui/icons-material/SmartToyOutlined";

// Integraciones/Usuarios
import AdminPanelSettingsOutlinedIcon from "@mui/icons-material/AdminPanelSettingsOutlined";
import PeopleIcon from "@mui/icons-material/People";
import PowerSettingsNewIcon from "@mui/icons-material/PowerSettingsNew";
import ExpandMoreIcon from "@mui/icons-material/ExpandMore";

// Menú de usuario (avatar superior derecha)
import UserMenu from "../components/UserMenu";
import { clearSession, readSession } from "../apis/session";
import { getCurrentRole, hasAnyRole, roleLabel, ROLES_ADMIN, ROLES_ADMIN_MANAGER } from "../utils/auth";

// ==== Layout tokens ====
const drawerWidthOpen = 260;
const drawerWidthClosed = 68;

// Colores basados en el logo VCM
const VCM_ORANGE = "#f57c00";
const VCM_BG_SOFT = "#fff7ed";

const openedMixin = (theme: Theme) => ({
  width: drawerWidthOpen,
  transition: theme.transitions.create("width", {
    easing: theme.transitions.easing.sharp,
    duration: theme.transitions.duration.enteringScreen,
  }),
  overflowX: "hidden",
});

const closedMixin = (theme: Theme) => ({
  transition: theme.transitions.create("width", {
    easing: theme.transitions.easing.sharp,
    duration: theme.transitions.duration.leavingScreen,
  }),
  overflowX: "hidden",
  width: drawerWidthClosed,
});

const Drawer = styled(MuiDrawer, {
  shouldForwardProp: (prop) => prop !== "open",
})(({ theme, open }) => ({
  width: open ? drawerWidthOpen : drawerWidthClosed,
  flexShrink: 0,
  whiteSpace: "nowrap",
  boxSizing: "border-box",
  "& .MuiDrawer-paper": {
    borderRight: "1px solid #f1c9a5",
    backgroundColor: "#fffaf5",
    boxShadow: "2px 0 16px rgba(245,124,0,0.08)",
    // overflowX lo aporta openedMixin/closedMixin en el spread de abajo;
    // declararlo acá quedaba sobrescrito con el mismo valor.
    top: 0,
    height: "100%",
    ...(open ? openedMixin(theme) : closedMixin(theme)),
  },
}));

const DrawerSpacer = styled("div")(({ theme }) => ({ ...theme.mixins.toolbar }));

// `roles`: si se define, el ítem solo se muestra a esos roles (el backend sigue siendo quien autoriza).
type NavItem = { text: string; path: string; icon: JSX.Element; roles?: readonly string[] };
type NavGroup = { key: string; title: string; icon: JSX.Element; items: NavItem[]; roles?: readonly string[] };

function Group({
  title,
  icon,
  items,
  isOpen,
  onToggle,
  mini,
}: {
  title: string;
  icon: JSX.Element;
  items: NavItem[];
  isOpen: boolean;
  onToggle: () => void;
  mini: boolean;
}) {
  return (
    <>
      {/* Cabecera del grupo */}
      <ListItem disablePadding sx={{ display: "block" }}>
        <ListItemButton
          onClick={onToggle}
          sx={{
            px: 1.5,
            minHeight: 42,
            justifyContent: mini ? "center" : "flex-start",
            borderRadius: 2,
            mx: 0.5,
            transition: "background-color 0.2s ease, color 0.2s ease",
            cursor: "pointer",
            ...(isOpen && !mini && {
              bgcolor: "rgba(245,124,0,0.07)",
              "& .MuiListItemIcon-root": { color: VCM_ORANGE },
            }),
            "&:hover": {
              bgcolor: "rgba(245,124,0,0.1)",
              "& .MuiListItemIcon-root": { color: VCM_ORANGE },
            },
          }}
        >
          <ListItemIcon
            sx={{
              minWidth: 32,
              mr: mini ? 0 : 1,
              color: isOpen ? VCM_ORANGE : "#6b7280",
              transition: "color 0.2s ease",
            }}
          >
            {icon}
          </ListItemIcon>
          {!mini && (
            <ListItemText
              primary={title}
              primaryTypographyProps={{
                fontWeight: 700,
                fontSize: "0.82rem",
                color: "#1f2937",
                noWrap: true,
              }}
            />
          )}
          {!mini && (
            <ExpandMoreIcon
              sx={{
                color: "#9ca3af",
                fontSize: 16,
                flexShrink: 0,
                transform: isOpen ? "rotate(180deg)" : "rotate(0deg)",
                transition: "transform 0.25s ease-in-out",
              }}
            />
          )}
        </ListItemButton>
      </ListItem>

      {/* Ítems del grupo */}
      <Collapse in={isOpen} timeout="auto" unmountOnExit>
        <List disablePadding dense>
          {items.map((it) => (
            <ListItem key={it.text} disablePadding sx={{ display: "block" }}>
              <ListItemButton
                component={NavLink}
                to={it.path}
                sx={{
                  pl: mini ? 1 : 3.5,
                  pr: 1,
                  minHeight: 36,
                  justifyContent: mini ? "center" : "flex-start",
                  borderRadius: 2,
                  mx: 0.5,
                  transition: "background-color 0.2s ease, box-shadow 0.2s ease",
                  cursor: "pointer",
                  color: "#374151",
                  "& .MuiListItemIcon-root": {
                    color: "#9ca3af",
                    transition: "color 0.2s ease",
                  },
                  "&:hover": {
                    bgcolor: "rgba(245,124,0,0.08)",
                    color: "#1f2937",
                    "& .MuiListItemIcon-root": { color: VCM_ORANGE },
                  },
                  "&.active": {
                    bgcolor: "rgba(245,124,0,0.12)",
                    color: VCM_ORANGE,
                    boxShadow: `inset 3px 0 0 ${VCM_ORANGE}`,
                    "& .MuiListItemIcon-root": { color: VCM_ORANGE },
                    "& .MuiListItemText-primary": { fontWeight: 700, color: VCM_ORANGE },
                  },
                }}
              >
                <ListItemIcon sx={{ minWidth: 30, mr: mini ? 0 : 0.75 }}>
                  {it.icon}
                </ListItemIcon>
                {!mini && (
                  <ListItemText
                    primary={it.text}
                    primaryTypographyProps={{
                      fontSize: "0.8rem",
                      noWrap: true,
                    }}
                  />
                )}
              </ListItemButton>
            </ListItem>
          ))}
        </List>
      </Collapse>
    </>
  );
}

type Props = {
  children: ReactNode;
  title?: string;
  showFilters?: boolean;
};

export default function AppLayout({ children, title, showFilters }: Props) {
  const navigate = useNavigate();
  const username = useMemo(
    () => (readSession("username") ?? "usuario").toUpperCase(),
    []
  );
  const role = useMemo(() => getCurrentRole(), []);
  const [year, setYear] = useState<number>(new Date().getFullYear());
  const [month, setMonth] = useState<number>(new Date().getMonth() + 1);

  const [sideOpen, setSideOpen] = useState(true);
  const [mobileOpen, setMobileOpen] = useState(false);
  const mini = !sideOpen;

  const onLogout = () => {
    clearSession();
    navigate("/login", { replace: true });
  };

  const todosLosGrupos: NavGroup[] = [
    {
      key: "inicio",
      title: "Inicio",
      icon: <SpaceDashboardOutlinedIcon />,
      items: [
        {
          text: "Dashboard",
          icon: <SpaceDashboardOutlinedIcon />,
          path: "/dashboard",
        },
      ],
    },
    {
      key: "gestion",
      title: "Gestión",
      icon: <WorkOutlineIcon />,
      items: [
        { text: "Clientes", icon: <PeopleAltOutlinedIcon />, path: "/clientes" },
        {
          text: "Servicios",
          icon: <HomeRepairServiceOutlinedIcon />,
          path: "/servicios",
        },
        {
          text: "Servicios Contratados",
          icon: <HomeRepairServiceOutlinedIcon />,
          path: "/servicios/contratados",
        },
        {
          text: "Pagos",
          icon: <LocalShippingOutlinedIcon />,
          path: "/servicios/pagos",
        },
      ],
    },
    {
      key: "pipeline",
      title: "Pipeline Comercial",
      icon: <TimelineOutlinedIcon />,
      items: [
        {
          text: "Embudo de Ventas",
          icon: <TimelineOutlinedIcon />,
          path: "/pipeline/embudoVentas",
        },
        {
          text: "Leads",
          icon: <TrendingUpOutlinedIcon />,
          path: "/pipeline/leads",
        },
        {
          text: "Alertas y Recordatorios",
          icon: <NotificationsNoneOutlinedIcon />,
          path: "/pipeline/alertas-recordatorios",
        },
      ],
    },
    {
      key: "cotizaciones",
      title: "Cotizaciones",
      icon: <RequestQuoteOutlinedIcon />,
      items: [
        {
          text: "Nueva Cotización",
          icon: <NoteAddOutlinedIcon />,
          path: "/cotizaciones/nueva",
        },
        {
          text: "Historial",
          icon: <RequestQuoteOutlinedIcon />,
          path: "/cotizaciones",
        },
      ],
    },
    {
      key: "operaciones",
      title: "Operaciones & Postventa",
      icon: <FolderOpenOutlinedIcon />,
      items: [
        {
          text: "Seguimiento de Servicio",
          icon: <TrackChangesOutlinedIcon />,
          path: "/operaciones/seguimiento",
        },
        {
          text: "Encuestas / NPS",
          icon: <SentimentSatisfiedAltOutlinedIcon />,
          path: "/operaciones/nps",
        },
      ],
    },
    {
      key: "reportes",
      title: "Reportes & Analítica",
      icon: <AssessmentOutlinedIcon />,
      items: [
        {
          text: "Dashboard Analítica",
          icon: <DashboardOutlinedIcon />,
          path: "/reportes/dashboard",
        },
        {
          text: "KPIs y Tableros",
          icon: <AssessmentOutlinedIcon />,
          path: "/reportes/kpis",
        },
        {
          text: "Proyecciones",
          icon: <ShowChartOutlinedIcon />,
          path: "/reportes/proyecciones",
        },
        {
          text: "Rentabilidad",
          icon: <MonetizationOnOutlinedIcon />,
          path: "/reportes/rentabilidad",
        },
        {
          text: "Reporte Pagos",
          icon: <PaymentsOutlinedIcon />,
          path: "/reportes/pagos",
        },
        {
          text: "Reporte Clientes",
          icon: <GroupOutlinedIcon />,
          path: "/reportes/clientes",
        },
        {
          text: "Pipeline / Deals",
          icon: <AccountTreeOutlinedIcon />,
          path: "/reportes/pipeline",
        },
        {
          text: "Auditoría",
          icon: <ManageSearchOutlinedIcon />,
          path: "/reportes/auditoria",
          roles: ROLES_ADMIN,
        },
      ],
    },
    {
      key: "marketing",
      title: "Marketing & Escalabilidad",
      icon: <CampaignOutlinedIcon />,
      items: [
        {
          text: "Campañas Email",
          icon: <MarkEmailUnreadOutlinedIcon />,
          path: "/marketing/email",
        },
        {
          text: "Integración Ads/Redes",
          icon: <CampaignOutlinedIcon />,
          path: "/marketing/ads",
          roles: ROLES_ADMIN_MANAGER,
        },
        {
          text: "Landing / Formularios",
          icon: <WebAssetOutlinedIcon />,
          path: "/marketing/landing",
        },
        {
          text: "Fuentes de Lead",
          icon: <LocalOfferOutlinedIcon />,
          path: "/marketing/fuentes",
        },
      ],
    },
    {
      key: "asistente-ia",
      title: "Asistente IA",
      icon: <SmartToyOutlinedIcon />,
      items: [
        {
          text: "Asistente IA",
          icon: <SmartToyOutlinedIcon />,
          path: "/asistente-ia",
        },
      ],
    },
    {
      key: "seguridad",
      title: "Integraciones & Usuarios",
      icon: <AdminPanelSettingsOutlinedIcon />,
      roles: ROLES_ADMIN,
      items: [
        {
          text: "Usuarios",
          icon: <PeopleIcon />,
          path: "/seguridad/usuarios",
        },
        {
          text: "Roles",
          icon: <AdminPanelSettingsOutlinedIcon />,
          path: "/seguridad/roles",
        },
      ],
    },
  ];

  // Oculta lo que el rol no puede usar (rol desconocido => solo lo que no exige rol).
  const grupos = todosLosGrupos
    .filter((g) => !g.roles || hasAnyRole(g.roles, role))
    .map((g) => ({ ...g, items: g.items.filter((it) => !it.roles || hasAnyRole(it.roles, role)) }))
    .filter((g) => g.items.length > 0);

  const [openGroups, setOpenGroups] = useState<Record<string, boolean>>(
    Object.fromEntries(grupos.map((g) => [g.key, false]))
  );
  const toggleGroup = (key: string) =>
    setOpenGroups((s) => ({ ...s, [key]: !s[key] }));

  const drawerContent = (
    <Box
      sx={{
        height: "100%",
        display: "flex",
        flexDirection: "column",
      }}
    >
      {/* Logo / Marca */}
      <Box
        sx={{
          width: "100%",
          display: "flex",
          flexDirection: "column",
          alignItems: "center",
          justifyContent: "center",
          pt: 2,
          pb: 2,
          px: 1,
          gap: mini ? 0 : "10px",
          flexShrink: 0,
        }}
      >
        {/* Isotipo */}
        <img
          src="/images/vcm_isotipo.png"
          alt="Isotipo VCM"
          onError={(e) =>
            ((e.target as HTMLImageElement).style.display = "none")
          }
          style={{
            width: mini ? 32 : 64,
            height: "auto",
            display: "block",
            transition: "all 0.25s ease",
          }}
        />
        {/* Texto VCM */}
        {!mini && (
          <img
            src="/images/vcm_texto.png"
            alt="VCM"
            style={{
              width: 108,
              height: "auto",
              display: "block",
              opacity: 0.85,
            }}
          />
        )}
      </Box>

      <Divider />

      {/* Menú */}
      <List
        sx={{ flex: 1, py: 0 }}
        subheader={
          !mini ? (
            <ListSubheader
              component="div"
              sx={{ bgcolor: "transparent", fontWeight: 800 }}
            >
              Navegación
            </ListSubheader>
          ) : undefined
        }
      >
        {grupos.map((g) => (
          <Box key={g.key}>
            <Group
              title={g.title}
              icon={g.icon}
              items={g.items}
              isOpen={openGroups[g.key]}
              onToggle={() => toggleGroup(g.key)}
              mini={mini}
            />
          </Box>
        ))}
      </List>

      {/* Usuario pie del drawer */}
      <Box
        sx={{
          px: 1.5,
          py: 1.5,
          display: "flex",
          alignItems: "center",
          gap: 1.5,
          bgcolor: "rgba(255,255,255,0.9)",
          borderRadius: 2,
          mx: 1.5,
          mb: 1.5,
          border: "1px solid rgba(148,163,184,0.25)",
          boxShadow: "0 1px 6px rgba(0,0,0,0.05)",
          transition: "box-shadow 0.2s ease",
        }}
      >
        <Avatar src="/images/user.png" alt={`Avatar de ${username}`} />
        {!mini && (
          <Box sx={{ flex: 1, minWidth: 0 }}>
            <Typography fontWeight={700} noWrap>
              {username}
            </Typography>
            <Typography variant="caption" color="text.secondary">
              {roleLabel(role) || "Sin rol"}
            </Typography>
          </Box>
        )}
        <IconButton
          color="primary"
          aria-label="Cerrar sesión"
          onClick={onLogout}
          sx={{ cursor: "pointer" }}
        >
          <PowerSettingsNewIcon />
        </IconButton>
      </Box>
    </Box>
  );

  return (
    <Box sx={{ display: "flex", bgcolor: "#f7f9fc", minHeight: "100vh" }}>
      {/* AppBar — solo sobre el área de contenido, no sobre el sidebar */}
      <AppBar
        position="fixed"
        elevation={0}
        sx={{
          bgcolor: VCM_BG_SOFT,
          color: "inherit",
          borderBottom: "1px solid #f1c9a5",
          boxShadow: "0 1px 12px rgba(0,0,0,0.06)",
          backdropFilter: "blur(8px)",
          WebkitBackdropFilter: "blur(8px)",
          width: {
            sm: sideOpen
              ? `calc(100% - ${drawerWidthOpen}px)`
              : `calc(100% - ${drawerWidthClosed}px)`,
          },
          ml: {
            sm: sideOpen ? `${drawerWidthOpen}px` : `${drawerWidthClosed}px`,
          },
        }}
      >
        <Toolbar
          sx={{
            gap: 2,
            bgcolor: VCM_BG_SOFT,
            minHeight: 64,
          }}
        >
          {/* Toggle desktop */}
          <IconButton
            edge="start"
            color="inherit"
            aria-label={sideOpen ? "Contraer menú lateral" : "Expandir menú lateral"}
            onClick={() => setSideOpen((v) => !v)}
            sx={{ display: { xs: "none", sm: "inline-flex" }, cursor: "pointer" }}
          >
            <MenuIcon />
          </IconButton>

          {/* Toggle mobile */}
          <IconButton
            edge="start"
            color="inherit"
            aria-label="Abrir menú de navegación"
            onClick={() => setMobileOpen((v) => !v)}
            sx={{
              display: { xs: "inline-flex", sm: "none" },
              cursor: "pointer",
            }}
          >
            <MenuIcon />
          </IconButton>

          {showFilters && (
            <>
              <FormControl size="small" sx={{ minWidth: 120 }}>
                <InputLabel>Año</InputLabel>
                <Select
                  label="Año"
                  value={year}
                  onChange={(e) => setYear(Number(e.target.value))}
                >
                  {[year - 1, year, year + 1].map((y) => (
                    <MenuItem key={y} value={y}>
                      {y}
                    </MenuItem>
                  ))}
                </Select>
              </FormControl>

              <FormControl size="small" sx={{ minWidth: 160 }}>
                <InputLabel>Mes</InputLabel>
                <Select
                  label="Mes"
                  value={month}
                  onChange={(e) => setMonth(Number(e.target.value))}
                >
                  {[
                    "Enero",
                    "Febrero",
                    "Marzo",
                    "Abril",
                    "Mayo",
                    "Junio",
                    "Julio",
                    "Agosto",
                    "Septiembre",
                    "Octubre",
                    "Noviembre",
                    "Diciembre",
                  ].map((m, i) => (
                    <MenuItem key={m} value={i + 1}>
                      {m}
                    </MenuItem>
                  ))}
                </Select>
              </FormControl>
            </>
          )}

          <Box sx={{ flex: 1 }} />

          {/* Menú de usuario (avatar superior derecha) */}
          <UserMenu />
        </Toolbar>
      </AppBar>

      {/* Drawer permanente (desktop) */}
      <Drawer
        variant="permanent"
        open={sideOpen}
        sx={{ display: { xs: "none", sm: "block" } }}
      >
        {drawerContent}
      </Drawer>

      {/* Drawer temporal (mobile) */}
      <MuiDrawer
        variant="temporary"
        open={mobileOpen}
        onClose={() => setMobileOpen(false)}
        ModalProps={{ keepMounted: true }}
        sx={{
          display: { xs: "block", sm: "none" },
          "& .MuiDrawer-paper": { width: drawerWidthOpen },
        }}
      >
        {drawerContent}
      </MuiDrawer>

      {/* Contenedor de página */}
      <Box component="main" sx={{ flexGrow: 1, p: 3 }}>
        <DrawerSpacer />
        <Container maxWidth="lg" disableGutters>
          {title && (
            <Typography variant="h4" fontWeight={800} sx={{ mb: 2 }}>
              {title}
            </Typography>
          )}
          {children}
        </Container>
      </Box>

      {/* 🔔 Notificador global de alertas, siempre abajo a la derecha */}
      <GlobalAlertNotifier />
    </Box>
  );
}
