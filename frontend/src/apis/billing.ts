import { authFetch, parseApiError } from "./http";

export async function listPayments(page=0, size=20) {
  const res = await authFetch(`/api/billing/payments?page=${page}&size=${size}`);
  if (!res.ok) throw new Error(await parseApiError(res));
  return res.json();
}

export async function createPaymentMultipart(payload: {
  invoiceId: number; amount: number; method?: string; refCode?: string; notes?: string; file?: File | null;
}) {
  const fd = new FormData();
  fd.append("data", new Blob([JSON.stringify({
    invoiceId: payload.invoiceId,
    amount: payload.amount,
    method: payload.method || "TRANSFERENCIA",
    refCode: payload.refCode || "",
    notes: payload.notes || ""
  })], { type: "application/json" }));
  if (payload.file) fd.append("file", payload.file);
  const res = await authFetch(`/api/billing/payments`, { method: "POST", body: fd });
  if (!res.ok) throw new Error(await parseApiError(res));
  return res.json();
}
