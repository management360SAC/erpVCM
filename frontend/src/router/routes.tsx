// src/router/routes.tsx
import { lazy } from "react";
import { createBrowserRouter } from "react-router-dom";
import { Root, Redirect, RedirectWithParams } from "./helpers";
import PrivateRoute from "../components/PrivateRoute";
import RequireRole from "../components/RequireRole";
import RouteError, { NotFoundView } from "../components/RouteError";
import { ROLES_ADMIN, ROLES_ADMIN_MANAGER } from "../utils/auth";

// Login se queda en el bundle principal (primera pantalla); el resto se carga por ruta.
import LoginPage from "../pages/Login";

const Dashboard = lazy(() => import("../pages/Dashboard"));
const ConfigPage = lazy(() => import("../pages/config/ConfigPage"));
const Cronogramas = lazy(() => import("../pages/operaciones/Cronogramas"));
const UsersList = lazy(() => import("../pages/security/UsersList"));
const UserEdit = lazy(() => import("../pages/security/UserEdit"));
const UserNew = lazy(() => import("../pages/security/UserNew"));
const RolesList = lazy(() => import("../pages/security/RolesList"));
const RoleEdit = lazy(() => import("../pages/security/RolesEdit"));
const RolePermissionsEdit = lazy(() => import("../pages/security/RolePermissionsEdit"));
const ClientsList = lazy(() => import("../pages/gestion/ClientsList"));
const ClientForm = lazy(() => import("../pages/gestion/ClientForm"));
const ServicesList = lazy(() => import("../pages/gestion/ServicesList"));
const ServiceForm = lazy(() => import("../pages/gestion/ServiceForm"));
const ServiceTrackingList = lazy(() => import("../pages/operaciones/ServiceTrackingList"));
const NpsDashboard = lazy(() => import("../pages/operaciones/NpsDashboard"));
const NpsFormPage = lazy(() => import("../public/NpsFormPage"));
const NpsSurveyPage = lazy(() => import("../pages/operaciones/NpsSurveyPage"));
const LeadSourcesDashboard = lazy(() => import("../pages/marketing/LeadSourcesDashboard"));
const Pagos = lazy(() => import("../pages/gestion/Pagos"));
const NuevaCotizacion = lazy(() => import("../pages/cotizaciones/NuevaCotizacion"));
const HistorialCotizaciones = lazy(() => import("../pages/cotizaciones/HistorialCotizaciones"));
const EditarCotizacion = lazy(() => import("../pages/cotizaciones/EditarCotizacion"));
const AlertasRecordatoriosPage = lazy(() => import("../pages/pipeline/AlertasRecordatoriosPage"));
const ServiciosContratados = lazy(() => import("../pages/gestion/ServiciosContratados"));
const Proyectos = lazy(() => import("../pages/gestion/Proyectos"));
const EmbudoVentas = lazy(() => import("../pages/pipeline/EmbudoVentas"));
const Leads = lazy(() => import("../pages/pipeline/Leads"));
const Rentabilidad = lazy(() => import("../pages/reportes/Rentabilidad"));
const KPIsTableros = lazy(() => import("../pages/reportes/KPIsTableros"));
const Proyecciones = lazy(() => import("../pages/reportes/Proyecciones"));
const ReportesDashboardPage = lazy(() => import("../pages/reportes/ReportesDashboardPage"));
const ReportePagosPage = lazy(() => import("../pages/reportes/ReportePagosPage"));
const ReporteClientesPage = lazy(() => import("../pages/reportes/ReporteClientesPage"));
const ReportePipelinePage = lazy(() => import("../pages/reportes/ReportePipelinePage"));
const ReporteAuditoriaPage = lazy(() => import("../pages/reportes/ReporteAuditoriaPage"));
const CampanasEmail = lazy(() => import("../pages/marketing/CampanasEmail"));
const IntegracionAds = lazy(() => import("../pages/marketing/IntegracionAds"));
const LandingsForm = lazy(() => import("../pages/marketing/LandingsForm"));
const NuevaCampanaEmail = lazy(() => import("../pages/marketing/NuevaCampanaEmail"));
const AsistenteIA = lazy(() => import("../pages/ai/AsistenteIA"));
const ImportarInteresados = lazy(() => import("../pages/gestion/ImportarInteresados"));

export const router = createBrowserRouter([
  {
    errorElement: <RouteError />,
    element: <Root />,
    children: [
      // ================================
      //  RUTAS PÚBLICAS
      // ================================
      { path: "/login", element: <LoginPage /> },

      // Formulario NPS accesible desde el correo
      { path: "/nps", element: <NpsFormPage /> },
      { path: "/nps/:token", element: <NpsFormPage /> },

      // ================================
      //  RUTAS PRIVADAS (requieren login)
      // ================================
      {
        element: <PrivateRoute />,
        children: [
          { path: "/", element: <Redirect to="/dashboard" /> },
          { path: "/dashboard", element: <Dashboard /> },

          // Seguridad y configuración (backend: hasRole ADMIN)
          {
            element: <RequireRole roles={ROLES_ADMIN} />,
            children: [
              { path: "/seguridad/usuarios", element: <UsersList /> },
              { path: "/seguridad/usuarios/nuevo", element: <UserNew /> },
              { path: "/seguridad/usuarios/:id", element: <UserEdit /> },
              { path: "/seguridad/roles", element: <RolesList /> },
              { path: "/seguridad/roles/nuevo", element: <RoleEdit /> },
              { path: "/seguridad/roles/:id", element: <RoleEdit /> },
              { path: "/seguridad/roles/:id/permisos", element: <RolePermissionsEdit /> },
              { path: "/configuracion", element: <ConfigPage /> },
              { path: "/reportes/auditoria", element: <ReporteAuditoriaPage /> },
            ],
          },

          // Gestión > Clientes
          { path: "/clientes", element: <ClientsList /> },
          { path: "/clientes/nuevo", element: <ClientForm /> },
          { path: "/clientes/:id", element: <ClientForm /> },
          {
            element: <RequireRole roles={ROLES_ADMIN_MANAGER} />, // backend: /api/import/** ADMIN, MANAGER
            children: [{ path: "/clientes/importar", element: <ImportarInteresados /> }],
          },

          // Gestión > Servicios (ruta oficial)
          { path: "/servicios", element: <ServicesList /> },
          { path: "/servicios/nuevo", element: <ServiceForm /> },
          { path: "/servicios/:id", element: <ServiceForm /> },
          { path: "/servicios/contratados", element: <ServiciosContratados /> },
          { path: "/servicios/pagos", element: <Pagos /> },
          { path: "/servicios/pagos/:id", element: <Pagos /> },
          { path: "/servicios/pagos/cliente/:clientId", element: <Pagos /> },
          { path: "/servicios/pagos/servicio/:serviceId", element: <Pagos /> },
          { path: "/servicios/pagos/cliente/:clientId/servicio/:serviceId", element: <Pagos /> },
          { path: "/servicios/pagos/servicio/:serviceId/cliente/:clientId", element: <Pagos /> },
          { path: "/servicios/contratados/cliente/:clientId", element: <ServiciosContratados /> },
          { path: "/servicios/contratados/servicio/:serviceId", element: <ServiciosContratados /> },
          { path: "/servicios/contratados/cliente/:clientId/servicio/:serviceId", element: <ServiciosContratados /> },
          { path: "/servicios/proyectos", element: <Proyectos /> },

          // Alias /catalogo/servicios (las páginas de servicios aún navegan a estas rutas)
          { path: "/catalogo/servicios", element: <Redirect to="/servicios" /> },
          { path: "/catalogo/servicios/nuevo", element: <Redirect to="/servicios/nuevo" /> },
          { path: "/catalogo/servicios/:id", element: <RedirectWithParams to="/servicios/:id" /> },

          // OPS
          { path: "/operaciones/seguimiento", element: <ServiceTrackingList /> },
          { path: "/operaciones/nps", element: <NpsDashboard /> },
          { path: "/operaciones/nps/formulario/:token", element: <NpsFormPage /> },
          { path: "/operaciones/cronogramas", element: <Cronogramas /> },
          { path: "/operaciones/npsSurvey", element: <NpsSurveyPage /> },

          { path: "/marketing/fuentes", element: <LeadSourcesDashboard /> },

          // COTIZACIONES
          { path: "/cotizaciones", element: <HistorialCotizaciones /> },
          { path: "/cotizaciones/nueva", element: <NuevaCotizacion /> },
          { path: "/cotizaciones/:id/editar", element: <EditarCotizacion /> },

          // Pipeline > Alertas y Recordatorios (canónica) + alias
          { path: "/pipeline/alertas-recordatorios", element: <AlertasRecordatoriosPage /> },
          { path: "/pipeline/alertas-recordatorios/*", element: <Redirect to="/pipeline/alertas-recordatorios" /> },
          { path: "/pipeline/alertas", element: <Redirect to="/pipeline/alertas-recordatorios" /> },
          { path: "/pipeline/alertas/recordatorios", element: <Redirect to="/pipeline/alertas-recordatorios" /> },
          { path: "/pipeline/recordatorios", element: <Redirect to="/pipeline/alertas-recordatorios" /> },
          { path: "/pipeline/recordatorios/alertas", element: <Redirect to="/pipeline/alertas-recordatorios" /> },
          { path: "/pipeline/embudoVentas", element: <EmbudoVentas /> },
          { path: "/pipeline/leads", element: <Leads /> },

          // REPORTES & ANALÍTICA
          { path: "/reportes/dashboard", element: <ReportesDashboardPage /> },
          { path: "/reportes/pagos", element: <ReportePagosPage /> },
          { path: "/reportes/clientes", element: <ReporteClientesPage /> },
          { path: "/reportes/pipeline", element: <ReportePipelinePage /> },

          { path: "/reportes/kpis", element: <KPIsTableros /> },
          { path: "/reportes/kpis/*", element: <Redirect to="/reportes/kpis" /> },
          { path: "/reportes/analitica/kpis", element: <Redirect to="/reportes/kpis" /> },

          { path: "/reportes/proyecciones", element: <Proyecciones /> },
          { path: "/reportes/proyecciones/*", element: <Redirect to="/reportes/proyecciones" /> },
          { path: "/reportes/analitica/proyecciones", element: <Redirect to="/reportes/proyecciones" /> },

          { path: "/reportes/rentabilidad", element: <Rentabilidad /> },
          { path: "/reportes/rentabilidad/*", element: <Redirect to="/reportes/rentabilidad" /> },
          { path: "/rentabilidad", element: <Redirect to="/reportes/rentabilidad" /> },
          { path: "/rentabilidad/*", element: <Redirect to="/reportes/rentabilidad" /> },
          { path: "/reportes/analitica/rentabilidad", element: <Redirect to="/reportes/rentabilidad" /> },

          // MARKETING & ESCALABILIDAD (canónicas: /email, /ads, /landing)
          { path: "/marketing/email", element: <CampanasEmail /> },
          { path: "/marketing/email/nueva", element: <NuevaCampanaEmail /> },
          { path: "/marketing/email/*", element: <Redirect to="/marketing/email" /> },
          { path: "/marketing/campanas/*", element: <Redirect to="/marketing/email" /> },

          {
            element: <RequireRole roles={ROLES_ADMIN_MANAGER} />, // backend: /api/integrations/** ADMIN, MANAGER
            children: [{ path: "/marketing/ads", element: <IntegracionAds /> }],
          },
          { path: "/marketing/ads/*", element: <Redirect to="/marketing/ads" /> },
          { path: "/marketing/integraciones/*", element: <Redirect to="/marketing/ads" /> },

          { path: "/marketing/landing", element: <LandingsForm /> },
          { path: "/marketing/landing/*", element: <Redirect to="/marketing/landing" /> },
          { path: "/marketing/landings/*", element: <Redirect to="/marketing/landing" /> },

          // ASISTENTE IA
          { path: "/asistente-ia", element: <AsistenteIA /> },
        ],
      },

      { path: "*", element: <NotFoundView /> },
    ],
  },
]);
