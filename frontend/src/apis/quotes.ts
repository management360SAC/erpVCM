// src/apis/quotes.ts
import { http, getErrorMessage } from './http';

const axiosInstance = http;

// ==================== TIPOS ====================
export interface QuoteItem {
  serviceId: number;
  cost: number;
  name: string;
}

export interface QuoteTotals {
  subTotal: number;
  igv: number;
  total: number;
}

export interface QuoteMeta {
  orgId: number;
  sector: 'PRIVADO' | 'PUBLICO';
}

export type Currency = "PEN" | "USD";

export interface QuoteMetaWithDeal extends QuoteMeta {
  relatedDealId?: number | null;
}

export interface CreateQuotePayload {
  clientId: number | null;
  sendTo: string;
  emailTo?: string;
  items: QuoteItem[];
  totals: QuoteTotals;
  meta: QuoteMetaWithDeal;
  validUntil?: string | null;
  notes?: string;
  sector?: string;
  orgId?: number;
  currency?: Currency;
}

export interface QuoteResponse {
  id: number;
  number: string;
  clientId: number;
  sector: string;
  currency?: Currency;
  subTotal: number;
  igv: number;
  total: number;
  status: string;
  emailTo: string;
  fileUrl: string;
  fileSize: number;
  createdAt: string;
  validUntil?: string;
  notes?: string;
}

export interface QuoteItemResponse {
  id: number;
  serviceId: number;
  name: string;
  cost: number;
}

export interface QuoteListParams {
  q?: string;
  status?: string;
  sector?: string;
  clientId?: string;
  page?: number;
  size?: number;
}

// ==================== FUNCIONES ====================

/**
 * Listar cotizaciones con paginación y filtros
 */
export async function getQuotes(params: QuoteListParams = {}): Promise<{
  content: QuoteResponse[];
  totalElements: number;
  totalPages: number;
  number: number;
  size: number;
}> {
  const response = await axiosInstance.get('/quotes', { params });
  return response.data;
}

/**
 * Obtener detalle de una cotización
 */
export async function getQuote(id: number): Promise<QuoteResponse> {
  const response = await axiosInstance.get(`/quotes/${id}`);
  return response.data;
}

/**
 * Obtener items de una cotización
 */
export async function getQuoteItems(id: number): Promise<QuoteItemResponse[]> {
  const response = await axiosInstance.get(`/quotes/${id}/items`);
  return response.data;
}

/**
 * Actualizar fecha de vigencia de una cotización
 */
export async function updateQuoteValidUntil(id: number, validUntil: string | null): Promise<void> {
  await axiosInstance.patch(`/quotes/${id}/valid-until`, { validUntil });
}

/**
 * Crear y enviar cotización por email con PDF adjunto
 * ✅ FUNCIÓN CORREGIDA
 */
export async function sendQuoteEmail(
  payload: CreateQuotePayload,
  pdfBlob: Blob,
  filename: string
): Promise<QuoteResponse> {
  const formData = new FormData();
  
  // ✅ CRÍTICO: Convertir payload a JSON string
  formData.append('data', JSON.stringify(payload));
  
  // ✅ Agregar el archivo PDF
  formData.append('file', pdfBlob, filename);

  try {
    const response = await http.post('/quotes/email', formData);
    return response.data;
  } catch (e) {
    throw new Error(getErrorMessage(e));
  }
}

/**
 * Enviar "cotización rápida" desde el Embudo de Ventas.
 * Genera y envía el mismo PDF por correo, pero NO se guarda en el
 * historial de cotizaciones (no crea fila en `quotes`). Si el payload
 * trae meta.relatedDealId, el backend mueve esa oportunidad a "Propuesta".
 */
export async function sendQuickQuoteEmail(
  payload: CreateQuotePayload,
  pdfBlob: Blob,
  filename: string
): Promise<{ sent: boolean; sentTo: string; dealId: number | null }> {
  const formData = new FormData();
  formData.append('data', JSON.stringify(payload));
  formData.append('file', pdfBlob, filename);

  try {
    const response = await http.post('/quotes/quick/email', formData);
    return response.data;
  } catch (e) {
    throw new Error(getErrorMessage(e));
  }
}

/**
 * Crear cotización como borrador (sin enviar)
 */
export async function createQuoteDraft(
  payload: CreateQuotePayload
): Promise<QuoteResponse> {
  const response = await axiosInstance.post('/quotes', payload);
  return response.data;
}

/**
 * Actualizar estado de cotización
 */
export async function updateQuoteStatus(
  id: number,
  status: string,
  reason?: string
): Promise<QuoteResponse> {
  const response = await axiosInstance.patch(`/quotes/${id}/status`, {
    status,
    reason,
  });
  return response.data;
}

/**
 * Descargar PDF de cotización
 */
export async function downloadQuotePdf(id: number): Promise<Blob> {
  const response = await axiosInstance.get(`/quotes/${id}/file`, {
    responseType: 'blob',
  });
  return response.data;
}

/**
 * Obtener estadísticas de cotizaciones
 */
export async function getQuoteStats(): Promise<{
  totalQuotes: number;
  byStatus: Record<string, number>;
  totalAmount: number;
}> {
  const response = await axiosInstance.get('/quotes/stats');
  return response.data;
}