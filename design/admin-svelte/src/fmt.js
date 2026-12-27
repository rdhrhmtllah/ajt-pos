// Format angka dan waktu, sama dengan aplikasi kasir: Rp12.500, jumlah disimpan ×100, jam WIB.
export const DAY = 86_400_000
const WIB = 7 * 3_600_000
const BULAN = ['Jan', 'Feb', 'Mar', 'Apr', 'Mei', 'Jun', 'Jul', 'Agu', 'Sep', 'Okt', 'Nov', 'Des']
const HARI = ['Min', 'Sen', 'Sel', 'Rab', 'Kam', 'Jum', 'Sab']
export const HARI_PANJANG = ['Minggu', 'Senin', 'Selasa', 'Rabu', 'Kamis', 'Jumat', 'Sabtu']
export const BULAN_PANJANG = ['Januari', 'Februari', 'Maret', 'April', 'Mei', 'Juni', 'Juli', 'Agustus', 'September', 'Oktober', 'November', 'Desember']

const num = (n, d = 0) => n.toLocaleString('id-ID', { minimumFractionDigits: d, maximumFractionDigits: d })
export const rp = (n) => (n < 0 ? '−' : '') + 'Rp' + num(Math.abs(Math.round(n ?? 0)))
export const rpShort = (n) => (n >= 1e9 ? 'Rp' + num(n / 1e9, 1) + ' M' : n >= 1e6 ? 'Rp' + (n / 1e6).toLocaleString('id-ID', { maximumFractionDigits: 1 }) + ' jt' : n >= 1e3 ? 'Rp' + Math.round(n / 1e3) + ' rb' : rp(n))
export const pct = (a, b) => (b ? num((a / b) * 100, 1) + '%' : '—')
export const delta = (a, b) => (b ? Math.round(((a - b) / b) * 100) : a ? null : 0)
/** Jumlah barang disimpan ×100 (1,5 m = 150). */
export const qty = (u) => { const v = (u ?? 0) / 100; return Number.isInteger(v) ? num(v) : v.toLocaleString('id-ID', { maximumFractionDigits: 2 }) }
export const unit = (c) => (c === 'PCS' ? 'pcs' : c === 'METER' ? 'm' : (c || '').toLowerCase())
export const qtyUnit = (u, c) => `${qty(u)} ${unit(c)}`

const parts = (ms) => { const d = new Date(ms + WIB); return { y: d.getUTCFullYear(), m: d.getUTCMonth(), d: d.getUTCDate(), wd: d.getUTCDay(), h: d.getUTCHours(), mi: d.getUTCMinutes() } }
export const wibDay = (ms) => Math.floor((ms + WIB) / DAY)
export const hhmm = (ms) => { const p = parts(ms); return `${String(p.h).padStart(2, '0')}.${String(p.mi).padStart(2, '0')}` }
export const dateShort = (ms) => { const p = parts(ms); return `${p.d} ${BULAN[p.m]}` }
export const dateFull = (ms) => { const p = parts(ms); return `${p.d} ${BULAN[p.m]} ${p.y}` }
export const dateLong = (ms) => { const p = parts(ms); return `${HARI_PANJANG[p.wd]}, ${p.d} ${BULAN_PANJANG[p.m]} ${p.y}` }
export const dayName = (ms) => HARI[parts(ms).wd]
/** "Hari ini", "Kemarin", atau "Sen 21 Des" relatif terhadap now. */
export const dayLabel = (ms, now) => { const d = wibDay(now) - wibDay(ms); return d === 0 ? 'Hari ini' : d === 1 ? 'Kemarin' : `${dayName(ms)} ${dateShort(ms)}` }
export const when = (ms, now) => `${dayLabel(ms, now)}, ${hhmm(ms)}`
export const isoToMs = (iso) => Date.UTC(+iso.slice(0, 4), +iso.slice(5, 7) - 1, +iso.slice(8, 10)) - WIB
export const msToIso = (ms) => { const p = parts(ms); return `${p.y}-${String(p.m + 1).padStart(2, '0')}-${String(p.d).padStart(2, '0')}` }
export const ago = (ms, now) => {
  const s = Math.max(0, Math.floor((now - ms) / 1000))
  return s < 60 ? 'baru saja' : s < 3600 ? `${Math.floor(s / 60)} menit lalu` : s < 86400 ? `${Math.floor(s / 3600)} jam lalu` : `${Math.floor(s / 86400)} hari lalu`
}
export const daysSince = (ms, now) => Math.max(0, Math.floor((now - ms) / DAY))

export const STAGES = [
  { key: 'RECEIVED', label: 'Diterima', tone: 'received' },
  { key: 'WORKING', label: 'Dikerjakan', tone: 'info' },
  { key: 'WAITING', label: 'Menunggu persetujuan', tone: 'warning' },
  { key: 'READY', label: 'Siap diambil', tone: 'success' },
  { key: 'COLLECTED', label: 'Sudah diambil', tone: '' },
]
export const stage = (k) => STAGES.find((s) => s.key === k) ?? { key: k, label: k, tone: '' }
export const KIND = { MASUK: 'Barang masuk', PENJUALAN: 'Penjualan', SERVIS: 'Dipakai servis', KOREKSI: 'Koreksi', OPNAME: 'Stok opname', RETUR: 'Retur pelanggan', 'BATAL JUAL': 'Nota dibatalkan' }

/** Status stok seperti di aplikasi: habis bila tersedia ≤ 0, menipis bila ≤ minimum. */
export function stockStatus(p) {
  if (p.available <= 0) return 'habis'
  if (p.minimum > 0 && p.available <= p.minimum) return 'menipis'
  return 'aman'
}
/** Saran beli sampai dua kali stok minimum, dibulatkan ke satuan utuh. */
export const suggestBuy = (p) => (stockStatus(p) === 'aman' ? 0 : Math.max(100, Math.ceil((p.minimum * 2 - Math.max(0, p.available)) / 100) * 100))
export const lineItems = (s) => (s.lines?.length ? s.lines[0].name + (s.lines.length > 1 ? ` +${s.lines.length - 1} barang` : ` · ${qtyUnit(s.lines[0].quantity, s.lines[0].unit)}`) : 'Tanpa barang')
