// src/main.tsx
import React from "react";
import ReactDOM from "react-dom/client";
import { RouterProvider } from "react-router-dom";
import { router } from "./router/routes"; // 👈 único router
import "./index.css";

ReactDOM.createRoot(document.getElementById("root")!).render(
  <React.StrictMode>
    <RouterProvider router={router} />
  </React.StrictMode>
);
// Errores globales: solo se registran en desarrollo (en producción pueden traer datos sensibles).
if (import.meta.env.DEV) {
  window.addEventListener("error", (e) => {
    console.error("window error:", e.error || e.message);
  });
  window.addEventListener("unhandledrejection", (e) => {
    console.error("unhandledrejection:", e.reason || e);
  });
}
