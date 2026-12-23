// Data contoh (bukan data toko). Angka rupiah utuh, jumlah barang utuh.
function mulberry32(a) { return () => { a |= 0; a = a + 0x6D2B79F5 | 0; let t = Math.imul(a ^ a >>> 15, 1 | a); t = t + Math.imul(t ^ t >>> 7, 61 | t) ^ t; return ((t ^ t >>> 14) >>> 0) / 4294967296 } }
const rnd = mulberry32(20261222)
const pick = (a) => a[Math.floor(rnd() * a.length)]

export const products = [
  { name: 'Kabel NYM 2x1,5', unit: 'm', price: 9500, cost: 7000, qty: [5, 10, 15, 25, 50] },
  { name: 'Lampu LED 12W', unit: 'pcs', price: 38000, cost: 30000, qty: [1, 2, 4] },
  { name: 'Stop kontak 4 lubang', unit: 'pcs', price: 45000, cost: 33000, qty: [1, 2] },
  { name: 'Remote TV universal', unit: 'pcs', price: 35000, cost: 21000, qty: [1] },
  { name: 'MCB 6A', unit: 'pcs', price: 52000, cost: 41000, qty: [1, 2] },
  { name: 'Fitting lampu E27', unit: 'pcs', price: 8000, cost: 5000, qty: [2, 4, 6] },
  { name: 'Kipas angin dinding 16"', unit: 'pcs', price: 285000, cost: 230000, qty: [1] },
  { name: 'Rice cooker 1,8 L', unit: 'pcs', price: 325000, cost: 262000, qty: [1] },
  { name: 'Isolasi listrik', unit: 'pcs', price: 6000, cost: 3500, qty: [1, 2, 3] },
  { name: 'Baterai AA (4)', unit: 'pcs', price: 22000, cost: 16000, qty: [1, 2] },
]
const operators = ['Rina', 'Dedi']
let seq = 0

const payments = ['Tunai', 'Tunai', 'Tunai', 'QRIS', 'Transfer']
export function makeSale(minute, day = 0) {
  const n = rnd() < 0.55 ? 1 : rnd() < 0.7 ? 2 : 3
  const lines = []
  for (let i = 0; i < n; i++) {
    const p = pick(products)
    if (lines.some((l) => l.name === p.name)) continue
    const q = pick(p.qty)
    lines.push({ name: p.name, unit: p.unit, q, total: q * p.price, cost: q * p.cost })
  }
  const sub = lines.reduce((s, l) => s + l.total, 0)
  const discount = sub > 200000 && rnd() < 0.35 ? Math.round(sub * 0.02 / 1000) * 1000 : 0
  const total = sub - discount
  const cost = lines.reduce((s, l) => s + l.cost, 0)
  return { id: ++seq, day, minute, op: pick(operators), pay: pick(payments), lines, subtotal: sub, total, discount, cost, profit: total - cost, voided: null }
}

export const OPEN = 8 * 60, CLOSE = 21 * 60
export const START = 14 * 60 + 20 // jam contoh saat halaman dibuka

export const todaySales = []
for (let m = OPEN + 6; m < START; m += 12 + Math.floor(rnd() * 20)) todaySales.push(makeSale(m))
todaySales.reverse()

const dayNames = ['Min', 'Sen', 'Sel', 'Rab', 'Kam', 'Jum', 'Sab']
// 22 Desember 2026 = Selasa
export const pastDays = []
for (let d = 1; d <= 21; d++) {
  const wd = (d + 1) % 7 // 1 Des 2026 = Selasa (2)
  const base = wd === 0 ? 2.6e6 : wd === 6 ? 6.8e6 : 4.6e6
  const sales = Math.round((base * (0.7 + rnd() * 0.6)) / 500) * 500
  const profit = Math.round(sales * (0.19 + rnd() * 0.07))
  const count = Math.round(sales / 172000)
  const service = rnd() < 0.6 ? Math.round((rnd() * 4 + 1)) * 75000 : 0
  pastDays.push({ day: d, label: `${dayNames[(wd + 7) % 7]} ${d}`, sales, profit, count, discount: Math.round(sales * 0.004 / 500) * 500, service })
}

export const STAGES = [
  { key: 'RECEIVED', label: 'Diterima' },
  { key: 'WORKING', label: 'Dikerjakan' },
  { key: 'WAITING', label: 'Menunggu persetujuan' },
  { key: 'READY', label: 'Siap diambil' },
]
// age = hari di tahap ini
export const tickets = [
  { id: 1, stage: 'RECEIVED', age: 0, customer: 'Bu Lina', device: 'Kipas angin berdiri', phone: '0812-7311-xxxx' },
  { id: 2, stage: 'RECEIVED', age: 1, customer: 'Yogi', device: 'Setrika listrik', phone: '0821-7720-xxxx' },
  { id: 3, stage: 'RECEIVED', age: 1, customer: 'Pak Rudi', device: 'Amplifier mobil', phone: '0813-6650-xxxx' },
  { id: 4, stage: 'RECEIVED', age: 2, customer: 'Bu Wati', device: 'Blender 2 tabung', phone: '0852-6801-xxxx' },
  { id: 5, stage: 'WORKING', age: 1, customer: 'Arif', device: 'Rice cooker 1,8 L', phone: '0812-7004-xxxx' },
  { id: 6, stage: 'WORKING', age: 2, customer: 'Bu Nur', device: 'Dispenser air', phone: '0813-7799-xxxx' },
  { id: 7, stage: 'WORKING', age: 2, customer: 'Fajar', device: 'Speaker bluetooth', phone: '0822-8112-xxxx' },
  { id: 8, stage: 'WORKING', age: 3, customer: 'Pak Joni', device: 'TV tabung 21"', phone: '0812-7155-xxxx' },
  { id: 9, stage: 'WORKING', age: 4, customer: 'Rahma', device: 'Kulkas 1 pintu', phone: '0821-7366-xxxx' },
  { id: 10, stage: 'WORKING', age: 5, customer: 'Bu Sari', device: 'Mesin cuci 2 tabung', phone: '0813-6020-xxxx' },
  { id: 11, stage: 'WAITING', age: 1, customer: 'Deni', device: 'Pompa air 125 W', phone: '0812-7840-xxxx', price: 185000 },
  { id: 12, stage: 'WAITING', age: 3, customer: 'Andi', device: 'Speaker aktif 12"', phone: '0821-7398-xxxx', price: 220000 },
  { id: 13, stage: 'READY', age: 1, customer: 'Bu Eka', device: 'Magic com', phone: '0852-6733-xxxx', price: 95000 },
  { id: 14, stage: 'READY', age: 4, customer: 'Toni', device: 'Radio tape', phone: '0812-7590-xxxx', price: 120000 },
  { id: 15, stage: 'READY', age: 9, customer: 'Pak Hendra', device: 'TV LED 32" Polytron', phone: '0812-7201-xxxx', price: 175000 },
]
export const lowStock = [
  { name: 'Fitting lampu E27', avail: 0, min: 20, unit: 'pcs', cost: 5000, pack: 10, supplier: 'CV Sinar Terang' },
  { name: 'MCB 6A', avail: 2, min: 10, unit: 'pcs', cost: 41000, pack: 1, supplier: 'CV Sinar Terang' },
  { name: 'Lampu LED 12W', avail: 6, min: 24, unit: 'pcs', cost: 30000, pack: 6, supplier: 'Toko Abadi Palembang' },
  { name: 'Kabel NYM 2x1,5', avail: 38, min: 100, unit: 'm', cost: 7000, pack: 50, supplier: 'Toko Abadi Palembang' },
]

export const rp = (n) => 'Rp' + Math.round(n).toLocaleString('id-ID')
export const rpShort = (n) => n >= 1e6 ? 'Rp' + (n / 1e6).toLocaleString('id-ID', { maximumFractionDigits: 1 }) + ' jt' : n >= 1e3 ? 'Rp' + Math.round(n / 1e3) + ' rb' : rp(n)
export const hhmm = (m) => `${String(Math.floor(m / 60)).padStart(2, '0')}.${String(m % 60).padStart(2, '0')}`

export const dayLabel = (d) => d === 0 ? 'Hari ini' : d === 1 ? 'Kemarin' : `${dayNames[(2 - d + 70) % 7]} ${22 - d} Des`

// Transaksi 6 hari sebelumnya (untuk halaman Transaksi)
export const pastSales = []
for (let d = 1; d <= 6; d++) {
  const day = []
  for (let m = OPEN + 5 + Math.floor(rnd() * 15); m < CLOSE - 15; m += 14 + Math.floor(rnd() * 26)) day.push(makeSale(m, d))
  pastSales.push(...day.reverse())
}
for (const i of [4, 37, 71]) if (pastSales[i]) pastSales[i].voided = { by: 'Rina', reason: i === 37 ? 'Pelanggan batal beli' : 'Salah input jumlah' }

// Katalog untuk halaman Stok. reserved = ditahan untuk servis yang belum diambil.
const cat = (name, category, unit, price, cost, avail, min, reserved = 0) => ({ name, category, unit, price, cost, avail, min, reserved })
export const catalog = [
  cat('Kabel NYM 2x1,5', 'Kabel', 'm', 9500, 7000, 38, 100),
  cat('Kabel NYM 2x2,5', 'Kabel', 'm', 14500, 11200, 160, 100),
  cat('Kabel NYA 1,5', 'Kabel', 'm', 4500, 3300, 420, 200),
  cat('Kabel coaxial RG6', 'Kabel', 'm', 6000, 4100, 85, 50),
  cat('Lampu LED 12W', 'Lampu', 'pcs', 38000, 30000, 6, 24),
  cat('Lampu LED 18W', 'Lampu', 'pcs', 52000, 41000, 31, 12),
  cat('Lampu TL 18W', 'Lampu', 'pcs', 27000, 19500, 14, 10),
  cat('Fitting lampu E27', 'Lampu', 'pcs', 8000, 5000, 0, 20),
  cat('Stop kontak 4 lubang', 'Saklar & stop kontak', 'pcs', 45000, 33000, 18, 6),
  cat('Saklar tunggal', 'Saklar & stop kontak', 'pcs', 15000, 9800, 42, 12),
  cat('Steker arde', 'Saklar & stop kontak', 'pcs', 12000, 7500, 25, 10),
  cat('MCB 6A', 'Panel listrik', 'pcs', 52000, 41000, 2, 10),
  cat('MCB 10A', 'Panel listrik', 'pcs', 54000, 42500, 11, 6),
  cat('Remote TV universal', 'Aksesoris', 'pcs', 35000, 21000, 9, 5),
  cat('Isolasi listrik', 'Aksesoris', 'pcs', 6000, 3500, 64, 20),
  cat('Baterai AA (4)', 'Aksesoris', 'pcs', 22000, 16000, 23, 12),
  cat('Kipas angin dinding 16"', 'Elektronik rumah', 'pcs', 285000, 230000, 4, 2),
  cat('Rice cooker 1,8 L', 'Elektronik rumah', 'pcs', 325000, 262000, 3, 2),
  cat('Setrika listrik', 'Elektronik rumah', 'pcs', 145000, 112000, 5, 2),
  cat('Kapasitor kipas 1,5 µF', 'Suku cadang servis', 'pcs', 12000, 6500, 7, 10, 2),
  cat('Thermostat rice cooker', 'Suku cadang servis', 'pcs', 25000, 14000, 4, 4, 1),
  cat('Flyback TV', 'Suku cadang servis', 'pcs', 95000, 68000, 3, 2, 2),
]
export function movements(p) {
  const r = mulberry32(p.name.length * 977 + p.avail)
  const out = []
  let bal = p.avail
  for (let i = 0; i < 7; i++) {
    // Disusun mundur dari stok sekarang; saldo tidak pernah di bawah nol
    const kind = i === 3 && bal > 0 ? 'MASUK' : r() < 0.15 && p.reserved ? 'SERVIS' : r() < 0.08 ? 'KOREKSI' : 'PENJUALAN'
    const q = kind === 'MASUK' ? Math.min(Math.max(p.min, 10), bal) : kind === 'KOREKSI' ? -1 : -(1 + Math.floor(r() * (p.unit === 'm' ? 15 : 3)))
    const day = Math.floor(i * 0.9)
    out.push({ day, time: hhmm(day === 0 ? START - 25 - i * 70 : OPEN + 60 + ((i * 211) % 600)), kind, q, bal, op: r() < 0.5 ? 'Rina' : 'Dedi' })
    bal -= q
  }
  return out
}

// Rincian tiket servis (contoh)
const complaints = ['Tidak berputar, bau hangus', 'Tidak panas', 'Dengung keras, suara hilang', 'Pisau macet', 'Nasi tidak matang', 'Air tidak keluar panas',
  'Bluetooth putus-putus', 'Gambar hilang, suara ada', 'Tidak dingin', 'Pengering tidak berputar', 'Pompa tidak menyedot', 'Suara pecah di volume tinggi',
  'Tidak menghangatkan', 'Kaset tidak berputar', 'Mati total, lampu siaga berkedip']
const partsFor = { 5: ['Thermostat rice cooker', 1, 14000], 8: ['Flyback TV', 1, 68000], 9: ['Kapasitor kipas 1,5 µF', 2, 6500], 15: ['Flyback TV', 1, 68000] }
export const technicians = ['Bayu', 'Hasan']
const order = ['RECEIVED', 'WORKING', 'WAITING', 'READY']
for (const t of tickets) {
  t.complaint = complaints[t.id - 1]
  t.tech = t.stage === 'RECEIVED' ? '' : technicians[t.id % 2]
  t.estimate = t.price ? Math.round(t.price * 0.9 / 5000) * 5000 : t.stage === 'RECEIVED' ? null : 50000 + (t.id % 4) * 25000
  t.parts = partsFor[t.id] ? [{ name: partsFor[t.id][0], q: partsFor[t.id][1], cost: partsFor[t.id][2] }] : []
  const steps = order.slice(0, order.indexOf(t.stage) + 1)
  t.history = steps.map((k, i) => ({ k, day: t.age + (steps.length - 1 - i) * (1 + (t.id % 2)) }))
  t.inDays = t.history[0].day
}
export const collected = { count: 23, income: 3_415_000, month: 'Desember' }

// Pelanggan servis (penjualan kasir tidak mencatat pembeli)
const c = (name, phone, address, visits) => ({ name, phone, address, visits })
export const customers = [
  c('Pak Hendra', '0812-7201-xxxx', 'Jl. Yos Sudarso 41', [{ d: '13 Des 2026', device: 'TV LED 32" Polytron', price: 175000, st: 'READY' }, { d: '2 Agu 2026', device: 'Dispenser', price: 85000, st: 'COLLECTED' }, { d: '19 Mar 2026', device: 'Kipas angin', price: 45000, st: 'COLLECTED' }]),
  c('Bu Sari', '0813-6020-xxxx', 'Kel. Pasar Satelit', [{ d: '17 Des 2026', device: 'Mesin cuci 2 tabung', price: null, st: 'WORKING' }, { d: '9 Okt 2026', device: 'Rice cooker', price: 60000, st: 'COLLECTED' }]),
  c('Andi', '0821-7398-xxxx', 'Perumnas Taba', [{ d: '19 Des 2026', device: 'Speaker aktif 12"', price: 220000, st: 'WAITING' }]),
  c('Bu Lina', '0812-7311-xxxx', 'Jl. Garuda 8', [{ d: '22 Des 2026', device: 'Kipas angin berdiri', price: null, st: 'RECEIVED' }, { d: '28 Nov 2026', device: 'Setrika', price: 40000, st: 'COLLECTED' }, { d: '14 Jun 2026', device: 'Blender', price: 55000, st: 'COLLECTED' }, { d: '2 Feb 2026', device: 'Magic com', price: 70000, st: 'COLLECTED' }]),
  c('Toni', '0812-7590-xxxx', 'Kel. Air Kuti', [{ d: '18 Des 2026', device: 'Radio tape', price: 120000, st: 'READY' }]),
  c('Bu Eka', '0852-6733-xxxx', 'Jl. Kenanga 12', [{ d: '21 Des 2026', device: 'Magic com', price: 95000, st: 'READY' }, { d: '5 Sep 2026', device: 'Kipas angin', price: 35000, st: 'COLLECTED' }]),
  c('Pak Rudi', '0813-6650-xxxx', 'Simpang Periuk', [{ d: '21 Des 2026', device: 'Amplifier mobil', price: null, st: 'RECEIVED' }, { d: '30 Jul 2026', device: 'Tape mobil', price: 150000, st: 'COLLECTED' }]),
  c('Rahma', '0821-7366-xxxx', 'Kel. Majapahit', [{ d: '18 Des 2026', device: 'Kulkas 1 pintu', price: null, st: 'WORKING' }]),
  c('Pak Joni', '0812-7155-xxxx', 'Jl. Bukit Sulap', [{ d: '19 Des 2026', device: 'TV tabung 21"', price: null, st: 'WORKING' }, { d: '11 Mei 2026', device: 'TV tabung 21"', price: 90000, st: 'COLLECTED' }]),
  c('Deni', '0812-7840-xxxx', 'Perum Citra', [{ d: '21 Des 2026', device: 'Pompa air 125 W', price: 185000, st: 'WAITING' }]),
  c('Bu Wati', '0852-6801-xxxx', 'Jl. Pelita 3', [{ d: '20 Des 2026', device: 'Blender 2 tabung', price: null, st: 'RECEIVED' }, { d: '3 Nov 2026', device: 'Mixer', price: 65000, st: 'COLLECTED' }, { d: '22 Agu 2026', device: 'Setrika', price: 40000, st: 'COLLECTED' }]),
  c('Pak Darmawan', '0813-6711-xxxx', 'Kel. Tanjung Indah', [{ d: '1 Des 2026', device: 'Kipas angin dinding', price: 50000, st: 'COLLECTED' }, { d: '12 Sep 2026', device: 'TV LED 24"', price: 260000, st: 'COLLECTED' }, { d: '4 Apr 2026', device: 'Speaker', price: 75000, st: 'COLLECTED' }, { d: '20 Jan 2026', device: 'Pompa air', price: 120000, st: 'COLLECTED' }, { d: '9 Nov 2025', device: 'Dispenser', price: 80000, st: 'COLLECTED' }]),
  c('Fajar', '0822-8112-xxxx', 'Jl. Sudirman 102', [{ d: '20 Des 2026', device: 'Speaker bluetooth', price: null, st: 'WORKING' }]),
  c('Yogi', '0821-7720-xxxx', 'Kel. Pelita Jaya', [{ d: '', device: '', price: null, st: '' }]),
  c('Bu Nur', '0813-7799-xxxx', 'Jl. Merdeka 27', [{ d: '', device: '', price: null, st: '' }, { d: '7 Jul 2026', device: 'Kipas angin', price: 45000, st: 'COLLECTED' }]),
  c('Arif', '0812-7004-xxxx', 'Kel. Ulak Lebar', [{ d: '21 Des 2026', device: 'Rice cooker 1,8 L', price: null, st: 'WORKING' }, { d: '16 Okt 2026', device: 'Setrika', price: 35000, st: 'COLLECTED' }]),
]

// Laporan per kategori (porsi penjualan, margin)
export const categoryShare = [['Elektronik rumah', 0.26, 0.19], ['Kabel', 0.24, 0.26], ['Lampu', 0.18, 0.24], ['Saklar & stop kontak', 0.12, 0.29], ['Panel listrik', 0.09, 0.21], ['Aksesoris', 0.08, 0.36], ['Suku cadang servis', 0.03, 0.44]]
export const prevMonth = { label: 'November', sales: 98_400_000, profit: 22_100_000, count: 921, service: 4_050_000 }

// Pengaturan
export const devices = [
  { name: 'Moto G45', note: 'HP kasir toko', paired: '20 Des 2026, 09.12', last: 'baru saja', active: true },
  { name: 'Samsung A15', note: 'HP kasir lama', paired: '2 Sep 2026, 10.40', last: '19 Des 2026, 20.55', active: false, revoked: '20 Des 2026, 09.15' },
]
export const users = [
  { name: 'pemilik', last: 'hari ini, 13.02', created: '22 Des 2026' },
  { name: 'admin', last: 'hari ini, 14.11', created: '22 Des 2026', dev: true },
]
export const auditLog = [
  ['14.11', 'Rina', 'Mencatat penjualan Rp48.000', 'jual'], ['13.58', 'Dedi', 'Memakai suku cadang Flyback TV untuk TV tabung 21" (Pak Joni)', 'servis'],
  ['13.40', 'Rina', 'Mencatat barang masuk: MCB 10A 10 pcs dari CV Sinar Terang', 'stok'], ['13.22', 'Dedi', 'Mengubah harga Lampu LED 18W: Rp50.000 → Rp52.000', 'stok'],
  ['12.47', 'Rina', 'Memberi diskon Rp6.000 (pelanggan tetap)', 'jual'], ['12.05', 'Dedi', 'Menerima servis: Kipas angin berdiri dari Bu Lina', 'servis'],
  ['11.30', 'Rina', 'Mencetak ulang struk penjualan Rp152.000', 'jual'], ['10.15', 'Dedi', 'Koreksi stok Isolasi listrik: −1 (rusak)', 'stok'],
  ['09.02', 'Rina', 'Masuk sebagai petugas', 'akun'], ['08.55', 'Dedi', 'Masuk sebagai petugas', 'akun'],
]

// Kunjungan yang sedang berjalan diambil dari tiket, supaya tanggal dan tahap sama di semua halaman
for (const cu of customers) {
  const t = tickets.find((x) => x.customer === cu.name)
  if (t) Object.assign(cu.visits[0], { d: `${22 - t.inDays} Des 2026`, device: t.device, price: t.price || null, st: t.stage })
}
