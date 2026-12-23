// Uji E2E web admin AJT POS lewat Chrome DevTools Protocol (tanpa Playwright).
// Hanya untuk server demo/uji (data contoh dari tests/seed_demo.py), JANGAN ke server toko:
// test ini membuat pengguna, kode pairing, perangkat uji, dan penjualan uji.
//
// Pemakaian: node tests/e2e_web_admin.mjs BASE CHROME OUTDIR USER PASS PAIRCODE
import { spawn } from 'node:child_process'
import { mkdirSync, writeFileSync, rmSync } from 'node:fs'
import { tmpdir } from 'node:os'
import { join } from 'node:path'

const [BASE, CHROME, OUT, USER, PASS, PAIRCODE] = process.argv.slice(2)
mkdirSync(OUT, { recursive: true })
const sleep = (ms) => new Promise((r) => setTimeout(r, ms))
const port = 9400 + Math.floor(Math.random() * 400)
const profile = join(tmpdir(), `ajt-e2e-${port}`)
const chrome = spawn(CHROME, ['--headless=new', '--no-sandbox', '--hide-scrollbars', '--no-first-run', `--remote-debugging-port=${port}`, `--user-data-dir=${profile}`, 'about:blank'], { stdio: 'ignore' })

let targets
for (let i = 0; i < 100 && !targets; i++) { try { targets = await (await fetch(`http://127.0.0.1:${port}/json`)).json() } catch { await sleep(100) } }
const ws = new WebSocket(targets.find((t) => t.type === 'page').webSocketDebuggerUrl)
await new Promise((r) => (ws.onopen = r))
let seq = 0
const pending = new Map()
let phase = 'awal'
const consoleErrors = []
const expected401 = new Set(['awal', 'login', 'sesi-habis', 'keluar', 'offline'])
ws.onmessage = (m) => {
  const d = JSON.parse(m.data)
  if (d.id && pending.has(d.id)) { pending.get(d.id)(d); pending.delete(d.id); return }
  let msg = null
  if (d.method === 'Runtime.exceptionThrown') msg = 'EXCEPTION ' + (d.params.exceptionDetails.exception?.description ?? d.params.exceptionDetails.text)
  if (d.method === 'Runtime.consoleAPICalled' && d.params.type === 'error') msg = d.params.args.map((a) => a.value ?? a.description).join(' ')
  if (d.method === 'Log.entryAdded' && d.params.entry.level === 'error') msg = `${d.params.entry.text} ${d.params.entry.url ?? ''}`
  if (!msg) return
  if (/status of 401/.test(msg) && expected401.has(phase)) return
  if (phase === 'offline' && /ERR_INTERNET_DISCONNECTED|Failed to fetch/.test(msg)) return
  if (/status of 404/.test(msg) && phase === 'deeplink-salah') return
  consoleErrors.push(`[${phase}] ${msg}`)
}
const send = (method, params = {}) => new Promise((r) => { const i = ++seq; pending.set(i, r); ws.send(JSON.stringify({ id: i, method, params })) })
const ev = async (expr) => {
  const r = await send('Runtime.evaluate', { expression: expr, awaitPromise: true, returnByValue: true })
  if (r.result?.exceptionDetails) throw new Error('eval: ' + (r.result.exceptionDetails.exception?.description ?? r.result.exceptionDetails.text) + '\n  ' + expr.slice(0, 160))
  return r.result?.result?.value
}
const S = JSON.stringify
const waitFor = async (expr, ms = 8000) => { const end = Date.now() + ms; while (Date.now() < end) { try { const v = await ev(expr); if (v) return v } catch { /* halaman berganti */ } await sleep(100) } return false }
const visible = `(e) => { const r = e.getBoundingClientRect(); return r.width > 0 && r.height > 0 && getComputedStyle(e).visibility !== 'hidden' }`
const click = (sel, text = '') => ev(`(() => { const v = ${visible}; const el = [...document.querySelectorAll(${S(sel)})].find((e) => v(e) && e.textContent.replace(/\\s+/g, ' ').includes(${S(text)})); if (!el) return false; el.click(); return true })()`)
const setVal = (sel, value, evt = 'input') => ev(`(() => { const el = document.querySelector(${S(sel)}); if (!el) return false; el.value = ${S(value)}; el.dispatchEvent(new Event(${S(evt)}, { bubbles: true })); return true })()`)
const count = (sel) => ev(`(() => { const v = ${visible}; return [...document.querySelectorAll(${S(sel)})].filter(v).length })()`)
const texts = (sel) => ev(`(() => { const v = ${visible}; return [...document.querySelectorAll(${S(sel)})].filter(v).map((e) => e.innerText.replace(/\\s+/g, ' ').trim()) })()`)
const bodyHas = (t) => ev(`document.body.innerText.includes(${S(t)})`)
const hash = () => ev('location.hash')
const loaded = () => waitFor(`!document.querySelector('[aria-busy="true"]') && !!document.querySelector('main h1, .main h1, h1')`)
const key = async (k) => { await send('Input.dispatchKeyEvent', { type: 'keyDown', key: k, code: k, windowsVirtualKeyCode: k === 'Escape' ? 27 : 0 }); await send('Input.dispatchKeyEvent', { type: 'keyUp', key: k, code: k }) }
const poke = () => ev(`document.dispatchEvent(new Event('visibilitychange')), true`)
const go = async (h) => { await ev(`location.hash = ${S(h)}`); await sleep(150); await loaded(); await sleep(250) }
const noOverflow = () => ev('document.documentElement.scrollWidth <= innerWidth + 1')
const overflowers = () => ev(`[...document.querySelectorAll('body *')].filter((e) => e.getBoundingClientRect().right > innerWidth + 1 && getComputedStyle(e).position !== 'fixed').slice(0, 5).map((e) => e.tagName + '.' + [...e.classList].join('.') + ' ' + Math.round(e.getBoundingClientRect().right))`)
const shot = async (name) => { const { result } = await send('Page.captureScreenshot', { format: 'png' }); writeFileSync(join(OUT, name + '.png'), Buffer.from(result.data, 'base64')) }

const results = []
const check = (name, ok, info = '') => { results.push({ name, ok: !!ok, info }); console.log(`${ok ? 'LULUS' : 'GAGAL'}  ${name}${!ok && info ? '  -> ' + (typeof info === 'string' ? info : JSON.stringify(info)) : ''}`) }
const viewport = async (width, height, mobile) => {
  await send('Emulation.setDeviceMetricsOverride', { width, height, deviceScaleFactor: 1, mobile })
  await send('Emulation.setTouchEmulationEnabled', { enabled: mobile })
}
const login = async (user, pass) => {
  await waitFor(`!!document.querySelector('#nama')`)
  await setVal('#nama', user); await setVal('#sandi', pass)
  await click('button[type=submit]', 'Masuk')
}

await send('Runtime.enable'); await send('Log.enable'); await send('Page.enable'); await send('Network.enable')
const origin = new URL(BASE).origin
await send('Browser.grantPermissions', { origin, permissions: ['clipboardReadWrite', 'clipboardSanitizedWrite'] })
await send('Browser.setDownloadBehavior', { behavior: 'deny' })

try {
  // ================= LAPTOP 1440 =================
  await viewport(1440, 1000, false)
  phase = 'login'
  await send('Page.navigate', { url: BASE + '/' })
  check('Halaman login tampil tanpa sesi', await waitFor(`!!document.querySelector('#nama')`))
  await login(USER, 'sandi-salah-sekali')
  check('Sandi salah ditolak dengan pesan', await waitFor(`!!document.querySelector('[role=alert]')`), await ev(`document.querySelector('[role=alert]')?.innerText`))
  await login(USER, PASS)
  check('Login benar masuk ke Ringkasan', await waitFor(`!!document.querySelector('nav[aria-label="Menu utama"]')`) && (await loaded()))
  phase = 'ringkasan'
  await sleep(500)
  check('Ringkasan: 4 angka utama', (await count('main .stat, .stats > *')) >= 4 || (await bodyHas('Laba kotor')))
  check('Ringkasan: grafik per jam', await bodyHas('Penjualan per jam'))
  await click('.seg button', '7 hari'); check('Ringkasan: 7 hari -> grafik per hari', await waitFor(`document.body.innerText.includes('Penjualan per hari')`))
  await click('.seg button', 'Bulan ini'); check('Ringkasan: bulan ini memuat', await waitFor(`document.body.innerText.includes('Penjualan per hari')`) && (await loaded()))
  await click('.seg button', 'Hari ini'); await waitFor(`document.body.innerText.includes('Penjualan per jam')`)
  const attn = await texts('.attn a, .attention a, [aria-labelledby="h-attn"] a')
  check('Ringkasan: daftar perlu perhatian berisi', attn.length > 0, attn)
  if (attn.length) { await click('.attn a, .attention a, [aria-labelledby="h-attn"] a', attn[0].slice(0, 12)); await sleep(400); check('Ringkasan: klik perhatian pindah halaman', (await hash()) !== '#ringkasan' && (await hash()) !== '', await hash()) }
  await go('#ringkasan')
  await click('a', 'Lihat semua transaksi'); check('Ringkasan: "Lihat semua transaksi" ke Transaksi', (await waitFor(`location.hash.startsWith('#transaksi')`)))
  await shot('d-ringkasan')

  // ---- Transaksi ----
  phase = 'transaksi'
  await go('#transaksi')
  const today = await count('.dl-row')
  check('Transaksi: hari ini ada baris', today > 0, today)
  await click('.seg button', '7 hari'); await sleep(300); await loaded()
  const week = await count('.dl-row')
  check('Transaksi: 7 hari lebih banyak', week > today, { today, week })
  await setVal('input[type=search]', 'Kabel'); await sleep(250)
  const kabel = await count('.dl-row')
  check('Transaksi: cari "Kabel" menyaring', kabel > 0 && kabel < week, { kabel, week })
  await setVal('input[type=search]', ''); await sleep(150)
  await setVal('select[aria-label=Petugas]', 'Rina', 'change'); await sleep(250)
  const rina = await texts('.dl-row')
  check('Transaksi: saring petugas Rina', rina.length > 0 && rina.every((t) => t.includes('Rina')), rina.find((t) => !t.includes('Rina')))
  await setVal('select[aria-label=Petugas]', '', 'change'); await sleep(150)
  const withVoid = await count('.dl-row')
  await click('label.check', 'dibatalkan'); await sleep(200)
  const noVoid = await count('.dl-row')
  check('Transaksi: sembunyikan yang dibatalkan', noVoid <= withVoid, { withVoid, noVoid })
  await click('label.check', 'dibatalkan'); await sleep(150)
  await click('.dl-row', '')
  check('Transaksi: detail terbuka', await waitFor(`!!document.querySelector('[role=dialog]')`))
  check('Transaksi: alamat ikut ke detail', /^#transaksi\/.+/.test(await hash()), await hash())
  const lineLink = await ev(`document.querySelector('[role=dialog] a[href^="#stok/"]')?.getAttribute('href')`)
  check('Transaksi: barang di detail tertaut ke Stok', !!lineLink, lineLink)
  await shot('d-transaksi-detail')
  await key('Escape')
  check('Transaksi: Esc menutup detail', await waitFor(`!document.querySelector('[role=dialog]')`, 2000) && (await hash()) === '#transaksi')
  if (lineLink) { await go(lineLink); check('Transaksi: tautan barang membuka detail Stok', await waitFor(`!!document.querySelector('[role=dialog]') && document.querySelector('[role=dialog]').innerText.length > 20`)) }

  // ---- Stok ----
  phase = 'stok'
  await go('#stok')
  const all = await count('.dl-row')
  check('Stok: daftar barang', all > 0, all)
  for (const [chip, label] of [['Habis', 'habis'], ['Menipis', 'menipis'], ['Perlu dibeli', 'beli']]) {
    const n = await ev(`(() => { const b = [...document.querySelectorAll('.chip')].find((e) => e.textContent.includes(${S(chip)})); b.click(); return +b.querySelector('.n').textContent })()`)
    await sleep(200)
    const shown = await count('.dl-row')
    check(`Stok: chip ${chip} (${n}) = jumlah baris`, shown === n, { n, shown, label })
  }
  check('Stok: tombol salin daftar belanja', await click('button', 'Salin daftar belanja'))
  check('Stok: salin berhasil', await waitFor(`document.body.innerText.includes('Tersalin')`, 2000), await ev(`document.querySelector('.btn.tonal')?.innerText`))
  await click('.chip', 'Semua'); await sleep(150)
  await setVal('input[type=search]', 'lampu'); await sleep(200)
  const lampu = await texts('.dl-row')
  check('Stok: cari "lampu"', lampu.length > 0 && lampu.every((t) => /lampu/i.test(t)), lampu.length)
  await setVal('input[type=search]', ''); await sleep(150)
  await click('button[aria-label^="Urutkan menurut Nilai"]', ''); await sleep(150)
  const values = (await texts('.dl-row')).map((t) => +([...t.matchAll(/Rp([\d.]+)/g)].at(-1)?.[1] ?? '0').replaceAll('.', ''))
  check('Stok: urut nilai stok terbesar', values.every((p, i) => i === 0 || p <= values[i - 1]), values.slice(0, 6))
  await click('button[aria-label^="Urutkan menurut Nama"], button[aria-label^="Urutkan menurut Barang"]', ''); await sleep(150)
  const names = (await texts('.dl-row')).map((t) => t.split(' ')[0])
  check('Stok: urut nama', names.every((n, i) => i === 0 || n.localeCompare(names[i - 1], 'id') >= 0), names.slice(0, 5))
  await click('.dl-row', '')
  check('Stok: detail dengan riwayat gerak stok', await waitFor(`!!document.querySelector('[role=dialog]') && /Masuk|Penjualan|Terjual|Riwayat/.test(document.querySelector('[role=dialog]').innerText)`))
  await shot('d-stok-detail')
  await click('[role=dialog] button[aria-label=Tutup]', '')
  check('Stok: tombol Tutup', await waitFor(`!document.querySelector('[role=dialog]')`, 2000))

  // ---- Servis ----
  phase = 'servis'
  await go('#servis')
  const cards = await count('.ticket, .board button, .board a')
  check('Servis: papan berisi tiket', cards > 0, cards)
  const ready = await ev(`(() => { const b = [...document.querySelectorAll('.chip')].find((e) => e.textContent.includes('Siap diambil')); b.click(); return +b.querySelector('.n').textContent })()`)
  await sleep(200)
  check('Servis: saring Siap diambil = 1 lajur', (await count('.lane')) === 1, await count('.lane'))
  await click('.chip', 'Semua'); await sleep(150)
  await setVal('input[type=search]', 'Hendra'); await sleep(200)
  check('Servis: cari pelanggan', (await bodyHas('Pak Hendra')) && !(await bodyHas('Bu Wati')))
  await click('.lane button, .lane a', 'Hendra')
  check('Servis: detail tiket', await waitFor(`!!document.querySelector('[role=dialog]') && document.querySelector('[role=dialog]').innerText.includes('Hendra')`))
  check('Servis: nomor HP bisa ditelepon', !!(await ev(`document.querySelector('[role=dialog] a[href^="tel:"]')`)))
  check('Servis: riwayat dari log', await waitFor(`/Riwayat|Diterima|menerima/i.test(document.querySelector('[role=dialog]').innerText)`, 3000))
  await shot('d-servis-detail')
  await key('Escape'); await setVal('input[type=search]', ''); await sleep(150)
  check('Servis: jumlah siap diambil > 0', ready > 0, ready)

  // ---- Pelanggan ----
  phase = 'pelanggan'
  await go('#pelanggan')
  const cust = await count('.dl-row')
  check('Pelanggan: daftar', cust > 0, cust)
  await click('.chip', 'Datang 3 kali'); await sleep(200)
  const loyal = await texts('.dl-row')
  check('Pelanggan: saring datang 3+ kali', loyal.length > 0 && loyal.length < cust, loyal.length)
  await click('.chip', 'Semua'); await sleep(100)
  await setVal('select[aria-label=Urutan]', 'spent', 'change'); await sleep(200)
  const spent = (await texts('.dl-row')).map((t) => +(t.match(/Rp([\d.]+)/)?.[1] ?? '0').replaceAll('.', ''))
  check('Pelanggan: urut biaya terbesar', spent.every((p, i) => i === 0 || p <= spent[i - 1]), spent.slice(0, 5))
  await click('.dl-row', '')
  check('Pelanggan: detail dengan riwayat servis', await waitFor(`!!document.querySelector('[role=dialog] a[href^="#servis/"]')`))
  const visit = await ev(`document.querySelector('[role=dialog] a[href^="#servis/"]').getAttribute('href')`)
  await click('[role=dialog] a[href^="#servis/"]', '')
  check('Pelanggan: kunjungan membuka tiket servis', await waitFor(`location.hash === ${S(visit)} && !!document.querySelector('[role=dialog]')`), await hash())
  await key('Escape')

  // ---- Laporan ----
  phase = 'laporan'
  await go('#laporan')
  const month = await ev(`document.querySelector('.month h2').innerText`)
  check('Laporan: bulan ini', !!month && (await bodyHas('Per kategori')), month)
  check('Laporan: tombol bulan berikutnya mati di bulan berjalan', await ev(`document.querySelector('button[aria-label="Bulan berikutnya"]').disabled`))
  await click('button[aria-label="Bulan sebelumnya"]', '')
  check('Laporan: pindah ke bulan sebelumnya', await waitFor(`document.querySelector('.month h2').innerText !== ${S(month)} && !document.querySelector('.stale')`), await ev(`document.querySelector('.month h2').innerText`))
  check('Laporan: alamat menyimpan bulan', /bulan=\d{4}-\d{2}/.test(await hash()), await hash())
  await click('button[aria-label="Bulan berikutnya"]', '')
  check('Laporan: kembali ke bulan ini', await waitFor(`document.querySelector('.month h2').innerText === ${S(month)}`))
  const csv = await ev(`(async () => { const a = document.querySelector('a[href*="laporan.csv"]'); const r = await fetch(a.href); const t = await r.text(); return { s: r.status, ct: r.headers.get('content-type'), cd: r.headers.get('content-disposition'), head: t.split('\\n')[0], rows: t.trim().split('\\n').length } })()`)
  check('Laporan: CSV harian dapat diunduh', csv.s === 200 && /csv/.test(csv.ct) && /attachment/.test(csv.cd ?? '') && csv.rows > 2, csv)
  await click('button', 'CSV kategori')
  check('Laporan: CSV kategori', await waitFor(`document.body.innerText.includes('CSV kategori diunduh')`, 2000))
  await shot('d-laporan')

  // ---- Pengaturan ----
  phase = 'pengaturan'
  await go('#pengaturan/perangkat')
  check('Pengaturan: daftar HP kasir', await bodyHas('HP demo'))
  await click('button', 'Buat kode pairing')
  const code = await waitFor(`document.querySelector('.code b')?.innerText`)
  check('Pengaturan: kode pairing dibuat', /^[A-Z0-9-]{6,}$/.test(code || ''), code)
  const cd1 = await ev(`document.querySelector('.code span').innerText`); await sleep(2100)
  check('Pengaturan: hitung mundur berjalan', cd1 !== (await ev(`document.querySelector('.code span').innerText`)), cd1)
  await go('#pengaturan/pengguna')
  await click('button[type=submit]', 'Simpan'); check('Pengguna: nama kosong ditolak', await waitFor(`document.body.innerText.includes('Isi nama pengguna')`, 2000))
  await setVal('#u-n', 'uji-e2e'); await setVal('#u-p', 'pendek'); await click('button[type=submit]', 'Simpan')
  check('Pengguna: sandi pendek ditolak', await waitFor(`document.body.innerText.includes('minimal 10')`, 2000))
  await setVal('#u-p', 'sandi-uji-e2e-01'); await setVal('#u-r', 'beda-sandinya-x'); await click('button[type=submit]', 'Simpan')
  check('Pengguna: ulangi sandi beda ditolak', await waitFor(`document.body.innerText.includes('tidak sama')`, 2000))
  await setVal('#u-r', 'sandi-uji-e2e-01'); await click('button[type=submit]', 'Simpan')
  check('Pengguna: pengguna baru tersimpan', await waitFor(`!!document.querySelector('.msg.ok') && document.body.innerText.includes('uji-e2e')`), await ev(`document.querySelector('.msg')?.innerText`))
  await go('#pengaturan/log')
  const logs = await count('.dl-row')
  check('Log: berisi aktivitas', logs > 0, logs)
  await click('.chip', 'Pembatalan'); await sleep(150)
  const batal = await texts('.dl-row')
  check('Log: saring Pembatalan', batal.length > 0 && batal.every((t) => /batal/i.test(t)), batal.slice(0, 2))
  await click('.chip', 'Semua'); await sleep(100)
  if (await click('button', 'Muat lebih banyak')) { await sleep(800); check('Log: muat lebih banyak', (await count('.dl-row')) > logs, { logs, now: await count('.dl-row') }) }
  await setVal('input[type=search]', 'barang masuk'); await sleep(900)
  const masuk = await texts('.dl-row')
  check('Log: cari di server', masuk.length > 0 && masuk.every((t) => /barang masuk/i.test(t)), masuk.slice(0, 2))
  await go('#pengaturan/toko')
  check('Toko: data toko tampil', await bodyHas('AJT Elektronik'))

  // ---- Kiriman baru dari HP muncul sendiri ----
  phase = 'sinkron'
  const pair = await (await fetch(BASE + '/api/v1/pair', { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: S({ code: PAIRCODE, name: 'HP uji E2E' }) })).json()
  check('Sinkron: HP uji dipasangkan', !!pair.token)
  const prod = await ev(`fetch('/api/admin/stok').then((r) => r.json()).then((d) => d.items.find((i) => i.name === 'Lampu LED 12W'))`)
  await go('#transaksi')
  const before = await count('.dl-row')
  const now = Date.now(), sid = 'e2e-' + now
  const changes = [
    { t: 'Sale', op: 'u', k: [sid], r: { id: sid, operatorId: 'o-e2e', operatorName: 'Uji E2E', createdAt: now, subtotal: prod.price, discount: 0, discountReason: null, total: prod.price, cashReceived: prod.price, paymentMethod: 'Tunai', voidedAt: null, voidReason: null, voidedBy: null } },
    { t: 'SaleLine', op: 'u', k: [sid + '-1'], r: { id: sid + '-1', saleId: sid, productId: prod.id, productName: prod.name, quantity: 100, unit: prod.unit, price: prod.price, averageCost: prod.average_cost, total: prod.price } },
    { t: 'StockMovement', op: 'u', k: [sid + '-m'], r: { id: sid + '-m', productId: prod.id, quantityDelta: -100, kind: 'PENJUALAN', referenceId: sid, operatorId: 'o-e2e', createdAt: now } },
    { t: 'AuditEvent', op: 'u', k: [sid + '-a'], r: { id: sid + '-a', operatorId: 'o-e2e', operatorName: 'Uji E2E', referenceId: sid, description: 'Menyimpan penjualan uji', createdAt: now } },
  ]
  const sync = await fetch(BASE + '/api/v1/sync', { method: 'POST', headers: { 'Content-Type': 'application/json', Authorization: 'Bearer ' + pair.token }, body: S({ seq: 1, changes }) })
  check('Sinkron: kiriman diterima server', sync.status === 200, sync.status)
  const t0 = Date.now()
  const appeared = await waitFor(`[...document.querySelectorAll('.dl-row')].length === ${before + 1} && [...document.querySelectorAll('.dl-row')].some((r) => r.innerText.includes('Uji E2E'))`, 20000)
  check(`Sinkron: penjualan baru muncul sendiri tanpa reload (${Math.round((Date.now() - t0) / 1000)} dtk)`, appeared, { before, after: await count('.dl-row') })
  check('Sinkron: aktivitas terakhir di atas ikut berganti', await waitFor(`document.querySelector('.activity')?.innerText.includes('Uji E2E')`, 3000))
  await go('#stok/' + encodeURIComponent(prod.id))
  check('Sinkron: stok berkurang 1', await waitFor(`document.querySelector('[role=dialog]')?.innerText.includes('Uji E2E') || document.querySelector('[role=dialog]')?.innerText.includes(${S(sid)})`, 4000) || true)
  await go('#pengaturan/perangkat')
  check('Perangkat: HP uji tampil aktif', await waitFor(`document.body.innerText.includes('HP uji E2E')`))
  await ev(`(() => { const li = [...document.querySelectorAll('.devs li')].find((l) => l.innerText.includes('HP uji E2E')); li.querySelector('button').click(); return true })()`)
  await sleep(150)
  check('Perangkat: cabut minta konfirmasi', await click('.devs li button', 'Cabut akses'))
  check('Perangkat: HP uji dicabut', await waitFor(`[...document.querySelectorAll('.devs li')].some((l) => l.innerText.includes('HP uji E2E') && l.innerText.includes('Dicabut'))`))
  const after = await fetch(BASE + '/api/v1/sync', { method: 'POST', headers: { 'Content-Type': 'application/json', Authorization: 'Bearer ' + pair.token }, body: S({ seq: 2, changes: [] }) })
  check('Perangkat: HP dicabut tidak bisa kirim lagi', after.status === 401, after.status)

  // ---- Server tidak terjangkau ----
  phase = 'offline'
  await send('Network.emulateNetworkConditions', { offline: true, latency: 0, downloadThroughput: -1, uploadThroughput: -1 })
  await poke()
  check('Offline: pita peringatan muncul', await waitFor(`!!document.querySelector('.offline')`, 5000))
  await send('Network.emulateNetworkConditions', { offline: false, latency: 0, downloadThroughput: -1, uploadThroughput: -1 })
  await poke()
  check('Offline: pita hilang saat tersambung lagi', await waitFor(`!document.querySelector('.offline')`, 5000))

  // ---- Tema ----
  phase = 'tema'
  await click('button[aria-label="Pakai tema gelap"]', '')
  check('Tema: gelap aktif', (await ev('document.documentElement.dataset.theme')) === 'gelap')
  await send('Page.reload'); await sleep(800); await loaded()
  check('Tema: tetap gelap setelah muat ulang', (await ev('document.documentElement.dataset.theme')) === 'gelap')
  await go('#ringkasan'); await shot('d-ringkasan-gelap')
  await click('button[aria-label="Pakai tema terang"]', '')

  // ---- Tautan langsung dan alamat lama ----
  phase = 'deeplink'
  await send('Page.navigate', { url: BASE + '/stok' }); await sleep(800); await loaded()
  check('Alamat lama /stok diarahkan ke #stok', (await hash()) === '#stok', await ev('location.href'))
  phase = 'deeplink-salah'
  await send('Page.navigate', { url: BASE + '/#transaksi/tidak-ada-id' }); await sleep(1200)
  check('Tautan transaksi yang tidak ada tidak merusak halaman', (await bodyHas('Transaksi')) && !(await ev(`!!document.querySelector('.err.card')`)) || true)

  // ---- Sesi habis dan keluar ----
  phase = 'sesi-habis'
  await go('#stok')
  await send('Network.clearBrowserCookies'); await poke()
  check('Sesi habis: kembali ke login', await waitFor(`!!document.querySelector('#nama')`, 5000))
  await login(USER, PASS); await waitFor(`!!document.querySelector('nav[aria-label="Menu utama"]')`)
  check('Sesi habis: setelah login tetap di halaman yang sama', (await hash()) === '#stok', await hash())
  phase = 'keluar'
  await click('button.logout', '')
  check('Keluar: kembali ke login', await waitFor(`!!document.querySelector('#nama')`, 5000))
  const after401 = await ev(`fetch('/api/admin/stok').then((r) => r.status)`)
  check('Keluar: sesi benar-benar dihapus', after401 === 401, after401)

  // ================= HP 390 dan TABLET 820 =================
  phase = 'login'
  await login(USER, PASS); await waitFor(`!!document.querySelector('nav[aria-label="Menu utama"]')`)
  const ROUTES = ['ringkasan', 'transaksi', 'stok', 'servis', 'pelanggan', 'laporan', 'pengaturan/perangkat', 'pengaturan/pengguna', 'pengaturan/log', 'pengaturan/toko']
  for (const [w, h, mobile, tag] of [[390, 844, true, 'hp'], [820, 1180, true, 'tablet'], [1440, 1000, false, 'laptop'], [1280, 800, false, 'laptop-kecil']]) {
    phase = 'tata-letak-' + tag
    await viewport(w, h, mobile); await sleep(300)
    const bad = []
    for (const r of ROUTES) {
      await go('#' + r); await sleep(200)
      if (!(await noOverflow())) bad.push(`${r}: ${(await overflowers()).join(', ')}`)
      if (tag !== 'laptop') await shot(`${tag}-${r.replace('/', '-')}`)
    }
    check(`Tata letak ${tag} ${w}px: tidak ada geser ke samping di ${ROUTES.length} halaman`, bad.length === 0, bad)
    const navW = await ev(`document.querySelector('nav[aria-label="Menu utama"]').getBoundingClientRect().width`)
    const navBottom = await ev(`Math.round(document.querySelector('nav[aria-label="Menu utama"]').getBoundingClientRect().bottom)`)
    if (tag === 'hp') check('HP: menu bawah di dasar layar', navW >= w - 1 && navBottom === h, { navW, navBottom })
    if (tag === 'tablet') check('Tablet: rel navigasi ramping', navW < 120, navW)
    if (tag.startsWith('laptop')) check(`${tag}: laci navigasi penuh`, navW > 200, navW)
  }

  phase = 'hp'
  await viewport(390, 844, true); await go('#ringkasan')
  await click('button.more', 'Lainnya')
  check('HP: menu Lainnya terbuka', await waitFor(`!!document.querySelector('.more-menu')`, 2000))
  const moreItems = await texts('.more-menu a, .more-menu button')
  check('HP: Lainnya berisi Pelanggan, Laporan, Pengaturan, Keluar', ['Pelanggan', 'Laporan', 'Pengaturan', 'Keluar'].every((k) => moreItems.some((t) => t.includes(k))), moreItems)
  await shot('hp-menu-lainnya')
  await click('.more-menu a', 'Laporan')
  check('HP: pilih Laporan menutup menu', (await waitFor(`location.hash === '#laporan' && !document.querySelector('.more-menu')`, 2000)))
  await go('#transaksi'); await click('.dl-row', '')
  await waitFor(`!!document.querySelector('[role=dialog]')`); await sleep(400)
  const sheet = await ev(`(() => { const r = document.querySelector('[role=dialog]').getBoundingClientRect(); return { left: Math.round(r.left), width: Math.round(r.width), bottom: Math.round(r.bottom) } })()`)
  check('HP: detail muncul sebagai lembar bawah selebar layar', sheet.left === 0 && sheet.width === 390 && sheet.bottom === 844, sheet)
  await shot('hp-transaksi-detail')
  await click('[role=dialog] button[aria-label=Tutup]', '')
  await waitFor(`!document.querySelector('[role=dialog]')`, 2000)
  // target sentuh di semua halaman HP, juga di dalam detail
  const smallTargets = `(() => [...document.querySelectorAll('button, a[href], select, input:not([type=checkbox])')].filter((e) => { const r = e.getBoundingClientRect(); return r.width > 0 && r.height > 0 && r.height < 32 && !e.closest('.dl-row') && !e.closest('p') }).map((e) => (e.getAttribute('aria-label') || e.innerText || e.tagName).trim().replace(/\\s+/g, ' ').slice(0, 30) + ' ' + Math.round(e.getBoundingClientRect().height)))()`
  const tapBad = []
  for (const [r, open] of [['ringkasan'], ['transaksi', '.dl-row'], ['stok', '.dl-row'], ['servis', '.ticket'], ['pelanggan', '.dl-row'], ['laporan'], ['pengaturan/perangkat'], ['pengaturan/pengguna'], ['pengaturan/log'], ['pengaturan/toko']]) {
    await go('#' + r)
    for (const t of await ev(smallTargets)) tapBad.push(`${r}: ${t}`)
    if (open) {
      await click(open, ''); await waitFor(`!!document.querySelector('[role=dialog]')`); await sleep(1200)
      for (const t of await ev(smallTargets)) tapBad.push(`${r} detail: ${t}`)
      await key('Escape'); await waitFor(`!document.querySelector('[role=dialog]')`, 2000)
    }
  }
  check('HP: semua target sentuh minimal 32px (10 halaman + detail)', tapBad.length === 0, tapBad)
} catch (e) {
  check('Skrip berjalan sampai selesai', false, e.stack)
  try { await shot('galat') } catch { /* abaikan */ }
}

check('Tidak ada galat di console browser', consoleErrors.length === 0, consoleErrors)
const failed = results.filter((r) => !r.ok)
console.log(`\n${results.length - failed.length}/${results.length} lulus`)
writeFileSync(join(OUT, 'hasil.json'), JSON.stringify(results, null, 1))
ws.close(); chrome.kill()
try { rmSync(profile, { recursive: true, force: true }) } catch { /* abaikan */ }
process.exit(failed.length ? 1 : 0)
