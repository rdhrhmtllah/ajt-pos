// Pemanggil API web admin. Sesi lewat cookie HttpOnly; POST membawa token CSRF dari /api/admin/sesi.
let csrf = ''
let onUnauthorized = () => {}
export const setCsrf = (t) => (csrf = t)
export const whenLoggedOut = (fn) => (onUnauthorized = fn)

export class ApiError extends Error {
  constructor(status, message, needCode = false) { super(message); this.status = status; this.needCode = needCode }
}

async function req(method, path, body) {
  let res
  try {
    res = await fetch('/api/admin/' + path, {
      method, credentials: 'same-origin',
      headers: { Accept: 'application/json', ...(body !== undefined ? { 'Content-Type': 'application/json' } : {}), ...(method !== 'GET' ? { 'x-csrf': csrf } : {}) },
      body: body !== undefined ? JSON.stringify(body) : undefined,
    })
  } catch {
    throw new ApiError(0, 'Tidak bisa terhubung ke server. Periksa koneksi internet atau Tailscale.')
  }
  let data = null
  try { data = await res.json() } catch { /* bukan JSON */ }
  if (res.status === 401 && path !== 'masuk') onUnauthorized()
  if (!res.ok) throw new ApiError(res.status, data?.error || `Server menjawab ${res.status}.`, !!data?.perlu_kode)
  return data
}

export const get = (path) => req('GET', path)
export const post = (path, body = {}) => req('POST', path, body)
