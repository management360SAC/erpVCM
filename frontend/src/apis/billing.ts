export async function listPayments(page=0, size=20) {
  const token = localStorage.getItem("accessToken") || localStorage.getItem("token");
  const res = await fetch(`/api/billing/payments?page=${page}&size=${size}`, {
    headers: { Authorization: `Bearer ${token}` }
  });
  if (!res.ok) throw new Error(await res.text());
  return res.json();
}

export async function createPaymentMultipart(payload: {
  invoiceId: number; amount: number; method?: string; refCode?: string; notes?: string; file?: File | null;
}) {
  const token = localStorage.getItem("accessToken") || localStorage.getItem("token");
  const fd = new FormData();
  fd.append("data", new Blob([JSON.stringify({
    invoiceId: payload.invoiceId,
    amount: payload.amount,
    method: payload.method || "TRANSFERENCIA",
    refCode: payload.refCode || "",
    notes: payload.notes || ""
  })], { type: "application/json" }));
  if (payload.file) fd.append("file", payload.file);
  const res = await fetch(`/api/billing/payments`, { method: "POST", headers: { Authorization: `Bearer ${token}` }, body: fd });
  if (!res.ok) throw new Error(await res.text());
  return res.json();
}

// Se eliminó `paymentFileUrl`: ponía el JWT en el query string
// (`?auth=<token>`), donde queda en los logs de acceso de nginx, en el
// historial del navegador y en cualquier proxy intermedio. Además no tenía
// llamadores y el backend nunca leyó ese parámetro — JwtFilter sólo acepta el
// header Authorization. Para descargar el archivo, usar `fetch` con el header,
// como hace Pagos.tsx.
