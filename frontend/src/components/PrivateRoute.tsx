// src/components/PrivateRoute.tsx
import { Navigate, Outlet, useLocation } from "react-router-dom";
import { readSession } from "../apis/session";

export default function PrivateRoute() {
  const token = readSession("accessToken") || readSession("token");
  const location = useLocation();

  if (!token) {
    return <Navigate to="/login" replace state={{ from: location }} />;
  }
  return <Outlet />; // 👈 importante para montar children
}
