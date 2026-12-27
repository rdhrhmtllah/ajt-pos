<script>
  import { untrack } from 'svelte'
  import Icon from './Icon.svelte'
  import Sheet from './Sheet.svelte'
  import Status from './Status.svelte'
  import { get } from './api.js'
  import { rp, pct, hhmm, dayLabel, when, msToIso, DAY, qtyUnit, lineItems } from './fmt.js'
  let { version, now, id = '', q: query = {} } = $props()

  const RANGES = [['hari', 'Hari ini', 0, 0], ['kemarin', 'Kemarin', 1, 1], ['7', '7 hari', 6, 0], ['30', '30 hari', 29, 0]]
  let range = $state(RANGES.some((r) => r[0] === query.r) ? query.r : 'hari')
  let op = $state('')
  let search = $state('')
  let showVoid = $state(true)
  let sort = $state({ key: 'time', dir: -1 })
  let data = $state(null)
  let error = $state('')
  let loadedFor = $state('')

  async function load() {
    const r = range, [, , back, until] = RANGES.find((x) => x[0] === r)
    try {
      const d = await get(`transaksi?dari=${msToIso(now - back * DAY)}&sampai=${msToIso(now - until * DAY)}`)
      if (r === range) { data = d; error = ''; loadedFor = r }
    } catch (e) { if (loadedFor !== r) error = e.message }
  }
  $effect(() => { void version; void range; untrack(load) })

  // Detail: dari daftar bila ada, kalau tidak ambil langsung (mis. dibuka dari Ringkasan).
  let selId = $state(id || null)
  let fetched = $state(null)
  const sel = $derived(data?.sales.find((s) => s.id === selId) ?? byNumber.sales.find((s) => s.id === selId) ?? (fetched?.id === selId ? fetched : null))
  let sheetError = $state('')
  $effect(() => {
    const want = selId
    if (!want || !data || data.sales.some((s) => s.id === want) || fetched?.id === want) return
    untrack(() => get(`transaksi/${encodeURIComponent(want)}`).then((d) => (fetched = d.sale), (e) => (sheetError = e.message)))
  })
  const open = (s) => { selId = s.id; sheetError = ''; history.replaceState(null, '', `#transaksi/${s.id}`) }
  const close = () => { selId = null; sheetError = ''; history.replaceState(null, '', '#transaksi') }

  // Nomor di struk pelanggan (PJ-… atau S-…) dicari di server, dari semua tanggal.
  let byNumber = $state({ q: '', sales: [], error: '' })
  $effect(() => {
    const q = search.trim()
    if (q.length < 3 || !/\d/.test(q)) { byNumber = { q: '', sales: [], error: '' }; return }
    const t = setTimeout(() => get(`cari-nomor?q=${encodeURIComponent(q)}`).then(
      (d) => { if (search.trim() === q) byNumber = { q, sales: d.sales, error: '' } },
      (e) => { if (search.trim() === q) byNumber = { q, sales: [], error: e.message } }), 250)
    return () => clearTimeout(t)
  })
  const isNumber = $derived(/^(pj|s)-/i.test(byNumber.q))

  const rows = $derived.by(() => {
    if (!data) return []
    const n = search.trim().toLowerCase()
    const list = data.sales.filter((s) => (!op || s.operator === op) && (showVoid || !s.voided_at) && (!n || s.lines.some((l) => l.name.toLowerCase().includes(n))))
    const v = { time: (s) => s.created_at, total: (s) => s.total, profit: (s) => (s.voided_at ? -1 : s.profit) }[sort.key]
    return list.toSorted((a, b) => (v(a) - v(b)) * sort.dir)
  })
  // Yang dicari memang nomor nota: ringkasan dan daftar rentang (kosong) tidak ditampilkan.
  const onlyNumber = $derived(isNumber || (byNumber.sales.length > 0 && !rows.length))
  const valid = $derived(rows.filter((s) => !s.voided_at))
  const sum = $derived(valid.reduce((a, s) => ({ total: a.total + s.total, profit: a.profit + s.profit }), { total: 0, profit: 0 }))
  const pay = $derived(Object.entries(valid.reduce((m, s) => ((m[s.payment_method || 'Tunai'] = (m[s.payment_method || 'Tunai'] || 0) + s.total), m), {})).sort((a, b) => b[1] - a[1]))
  const best = $derived.by(() => {
    const m = {}
    for (const s of valid) for (const l of s.lines) { const k = l.product_id || l.name; m[k] ??= { id: l.product_id, name: l.name, unit: l.unit, q: 0, total: 0 }; m[k].q += l.quantity; m[k].total += l.total }
    return Object.values(m).sort((a, b) => b.total - a.total).slice(0, 5)
  })
  const by = (key) => (sort = { key, dir: sort.key === key ? -sort.dir : -1 })
  const multiDay = $derived(range === '7' || range === '30')
  const time = (s) => (multiDay ? `${dayLabel(s.created_at, now)}, ` : '') + hhmm(s.created_at)
</script>

{#snippet sortBtn(key, label)}
  <button onclick={() => by(key)} aria-label="Urutkan menurut {label}">{label}{#if sort.key === key}<Icon name={sort.dir < 0 ? 'down' : 'up'} size={16} />{/if}</button>
{/snippet}

<div class="toolbar">
  <div class="seg" role="radiogroup" aria-label="Rentang">
    {#each RANGES as [k, l]}<button role="radio" aria-checked={range === k} onclick={() => (range = k)}>{#if range === k}<Icon name="check" size={18} />{/if}{l}</button>{/each}
  </div>
  <label class="field search"><Icon name="search" /><input type="search" placeholder="Cari barang atau nomor nota" bind:value={search} /></label>
  <label class="field sel"><select bind:value={op} aria-label="Petugas"><option value="">Semua petugas</option>{#each data?.operators ?? [] as o}<option>{o}</option>{/each}</select></label>
  <label class="check"><input type="checkbox" bind:checked={showVoid} />Tampilkan yang dibatalkan</label>
</div>

{#if !data}
  <Status {error} onretry={load} />
{:else}
{#if !onlyNumber}
<section class="card summary" aria-label="Ringkasan rentang" class:stale={loadedFor !== range}>
  <div><span>Penjualan</span><b>{rp(sum.total)}</b></div>
  <div><span>Transaksi</span><b>{valid.length}{#if rows.length > valid.length}<small>{' '}+ {rows.length - valid.length} batal</small>{/if}</b></div>
  <div><span>Rata-rata</span><b>{rp(valid.length ? sum.total / valid.length : 0)}</b></div>
  <div><span>Laba kotor</span><b>{rp(sum.profit)}{' '}<small class="tone-success">{pct(sum.profit, sum.total)}</small></b></div>
</section>
{/if}
{#if byNumber.sales.length || byNumber.error || isNumber}
  <section class="card dl found" style="--cols: 180px minmax(0, 1fr) 120px" aria-label="Nota menurut nomor" aria-live="polite">
    <div class="dl-head"><span>Nota dengan nomor ini</span><span></span><span class="r">Total</span></div>
    {#each byNumber.sales as s (s.id)}
      <button class="dl-row" aria-current={selId === s.id} onclick={() => open(s)}>
        <span class="muted m-sub">{when(s.created_at, now)}</span>
        <span class="m-main"><span class="strong" class:void={s.voided_at}>{s.number || 'Menunggu nomor'}{s.temp_number ? ` (${s.temp_number})` : ''}</span>{#if s.voided_at}<span class="badge danger tag">Batal</span>{/if}<small>{lineItems(s)} · {s.operator}</small></span>
        <span class="r m-num strong" class:void={s.voided_at}>{rp(s.total)}</span>
      </button>
    {:else}
      <div class="dl-empty">{#if byNumber.error}<b>Pencarian nomor gagal</b>{byNumber.error}{:else}<b>Nomor {byNumber.q} tidak ditemukan</b>Kalau struknya dari HP yang sedang offline, nota muncul setelah HP itu tersambung.{/if}</div>
    {/each}
  </section>
{/if}
{#if data.capped && !onlyNumber}<p class="muted t-body-s cap">Menampilkan 2.000 transaksi terbaru di rentang ini.</p>{/if}

{#if !onlyNumber}
<div class="layout">
  <section class="card dl" style="--cols: 112px minmax(0, 1fr) 120px 140px" aria-label="Daftar transaksi">
    <div class="dl-head"><span>{@render sortBtn('time', 'Waktu')}</span><span>Barang</span><span class="r">{@render sortBtn('total', 'Total')}</span><span class="r">{@render sortBtn('profit', 'Laba')}</span></div>
    {#each rows as s (s.id)}
      <button class="dl-row" aria-current={selId === s.id} onclick={() => open(s)}>
        <span class="muted m-sub">{time(s)}<span class="m-only">{' · '}{s.operator}</span></span>
        <span class="m-main"><span class="strong" class:void={s.voided_at}>{lineItems(s)}</span>{#if s.voided_at}<span class="badge danger tag">Batal</span>{:else if s.returns.length}<span class="badge warning tag">Retur</span>{:else if s.discount}<span class="badge tag">Diskon</span>{/if}<small>{s.number || 'Menunggu nomor'}{s.temp_number ? ` (${s.temp_number})` : ''} · {s.operator} · {s.payment_method || 'Tunai'}</small></span>
        <span class="r m-num strong" class:void={s.voided_at}>{rp(s.total)}</span>
        <span class="r m-num2"><span class="m-only">{s.voided_at ? '' : 'laba '}</span>{s.voided_at ? '—' : rp(s.profit)}{' '}<small class="hide-m">{s.voided_at ? '' : pct(s.profit, s.total)}</small></span>
      </button>
    {:else}
      <div class="dl-empty">
        {#if data.sales.length}<b>Tidak ada transaksi yang cocok</b>Ubah petugas atau kata pencarian.
        {:else}<b>Belum ada transaksi di rentang ini</b>Transaksi muncul setelah HP kasir mengirim penjualan.{/if}
      </div>
    {/each}
  </section>

  <aside>
    <section class="card card-pad">
      <div class="card-head"><h2>Cara bayar</h2></div>
      {#each pay as [k, v]}
        <div class="bar-row"><div class="row"><span>{k}</span><b>{rp(v)}</b></div><span class="meter"><i style="width:{(v / Math.max(1, sum.total)) * 100}%"></i></span><small class="muted">{pct(v, sum.total)} dari penjualan</small></div>
      {:else}<p class="muted">Belum ada penjualan.</p>{/each}
    </section>
    <section class="card card-pad">
      <div class="card-head"><h2>Paling laku</h2><span class="muted t-body-s">menurut nilai</span></div>
      <ol class="best">
        {#each best as b, i}<li><span class="rank">{i + 1}</span><a class="tx" href={b.id ? `#stok/${encodeURIComponent(b.id)}` : undefined}>{b.name}<small>{qtyUnit(b.q, b.unit)}</small></a><b>{rp(b.total)}</b></li>
        {:else}<li class="muted none">Belum ada penjualan.</li>{/each}
      </ol>
    </section>
  </aside>
</div>
{/if}
{/if}

{#if selId && (sel || sheetError)}
  <Sheet title={sel ? rp(sel.total) : 'Transaksi'} subtitle={sel ? `${sel.number || 'Menunggu nomor'} · ${when(sel.created_at, now)} · ${sel.operator} · ${sel.payment_method || 'Tunai'}` : ''} onclose={close}>
    {#if !sel}<p class="muted">{sheetError}</p>
    {:else}
      {#if sel.voided_at}<p class="void-note"><Icon name="cancel" size={20} />Dibatalkan {sel.voided_by ? `oleh ${sel.voided_by}` : ''}{sel.void_reason ? `: ${sel.void_reason}` : ''}. Tidak dihitung di penjualan.</p>{/if}
      {#if sel.temp_number}<p class="muted t-body-s">Struk pelanggan tercetak dengan nomor sementara {sel.temp_number}. Nomor resmi {sel.number}.</p>{/if}
      <dl class="facts">
        <div><dt>Subtotal</dt><dd>{rp(sel.subtotal)}</dd></div>
        <div><dt>Diskon</dt><dd>{sel.discount ? `−${rp(sel.discount)}` : '—'}</dd></div>
        <div><dt>Modal</dt><dd>{rp(sel.cost)}</dd></div>
        <div><dt>Laba kotor</dt><dd class="tone-success">{rp(sel.profit)} · {pct(sel.profit, sel.total)}</dd></div>
        {#if sel.discount_reason}<div class="wide"><dt>Alasan diskon</dt><dd>{sel.discount_reason}</dd></div>{/if}
        {#if (sel.payment_method || 'Tunai') === 'Tunai' && sel.cash}<div><dt>Uang diterima</dt><dd>{rp(sel.cash)}</dd></div><div><dt>Kembalian</dt><dd>{rp(Math.max(0, sel.change))}</dd></div>{/if}
      </dl>
      <h3 class="section-title">Barang ({sel.lines.length})</h3>
      <ul class="lines">
        {#each sel.lines as l}
          <li><a class="tx line-link" href={l.product_id ? `#stok/${encodeURIComponent(l.product_id)}` : undefined}><span class="strong">{l.name}</span><small>{qtyUnit(l.quantity, l.unit)} × {rp(l.price)} · modal {rp(l.cost)}</small></a><span class="r"><b>{rp(l.total)}</b><small class="tone-success">laba {rp(l.total - l.cost)}</small></span></li>
        {/each}
      </ul>
      {#if sel.returns.length}
        <h3 class="section-title">Retur (−{rp(sel.returns.reduce((a, r) => a + r.amount, 0))})</h3>
        <ul class="lines">
          {#each sel.returns as r}
            <li><span class="tx"><span class="strong">{r.name}</span><small>{qtyUnit(r.quantity, r.unit)} · {r.resellable ? 'kembali ke stok' : 'rusak'} · {r.reason}</small><small>{r.operator}, {when(r.at, now)}</small></span><span class="r"><b>−{rp(r.amount)}</b></span></li>
          {/each}
        </ul>
      {/if}
    {/if}
  </Sheet>
{/if}

<style>
  .found { margin-bottom: var(--s4) }
  .toolbar { display: flex; flex-wrap: wrap; align-items: center; gap: var(--s3); margin-bottom: var(--s4) }
  .search { flex: 1 1 240px; max-width: 400px } .sel { width: 180px }
  .summary { display: grid; grid-template-columns: repeat(4, minmax(0, 1fr)); margin-bottom: var(--s4); transition: opacity var(--dur) var(--ease) }
  .summary.stale, .stale { opacity: .55 }
  .summary div { padding: var(--s4) var(--s5); display: flex; flex-direction: column; gap: 2px }
  .summary div + div { border-left: 1px solid var(--outline-variant) }
  .summary span { font-size: 13px; color: var(--on-surface-variant) }
  .summary b { font-size: 20px; line-height: 28px; font-weight: 600 }
  .summary small { font-size: 13px; font-weight: 500 }
  .summary small:not(.tone-success) { color: var(--on-surface-variant) }
  .cap { margin: calc(-1 * var(--s2)) 0 var(--s3) }
  .layout { display: grid; grid-template-columns: minmax(0, 1fr) 320px; gap: var(--s4); align-items: start }
  aside { display: grid; gap: var(--s4); position: sticky; top: 88px }
  .tag { margin-left: var(--s2); vertical-align: 1px; height: 20px }
  .bar-row { padding: var(--s2) 0 }
  .row { display: flex; justify-content: space-between; margin-bottom: 6px }
  .row b { font-weight: 600 }
  .bar-row small { display: block; margin-top: 4px; font-size: 12px }
  .best li { display: grid; grid-template-columns: 24px minmax(0, 1fr) auto; gap: var(--s3); align-items: center; padding: var(--s2) 0; border-top: 1px solid var(--outline-variant) }
  .best li:first-child { border-top: 0 } .best li.none { display: block }
  .best a.tx { color: var(--on-surface); display: flex; flex-direction: column; justify-content: center; min-height: 44px; margin: -6px 0 } .best a.tx:hover { color: var(--primary) }
  .rank { width: 24px; height: 24px; border-radius: 50%; background: var(--sc); display: grid; place-items: center; font-size: 12px; font-weight: 600; color: var(--on-surface-variant) }
  .tx { display: flex; flex-direction: column; min-width: 0 } .tx small, .lines small { font-size: 12px; line-height: 16px; color: var(--on-surface-variant) }
  .best b { font-weight: 600 }
  .void { text-decoration: line-through; color: var(--on-surface-variant) }
  .void-note { display: flex; gap: var(--s2); align-items: flex-start; padding: var(--s3); border-radius: var(--r-m); background: var(--danger-c); color: var(--on-danger-c); margin-bottom: var(--s4); font-size: 14px }
  .lines li { display: flex; justify-content: space-between; gap: var(--s3); padding: var(--s3) 0; border-bottom: 1px solid var(--outline-variant) }
  .lines a { color: var(--on-surface) } .lines .line-link { min-height: 44px; justify-content: center; margin: -6px 0; flex: 1 } .lines a[href]:hover { color: var(--primary) }
  .lines .r { display: flex; flex-direction: column; text-align: right } .lines b { font-weight: 600 }
  .strong { font-weight: 500 }
  @media (max-width: 1199px) { .layout { grid-template-columns: minmax(0, 1fr) } aside { position: static; grid-template-columns: 1fr 1fr } }
  @media (max-width: 839px) { .summary { grid-template-columns: 1fr 1fr } .summary div:nth-child(3) { border-left: 0 } .summary div:nth-child(n+3) { border-top: 1px solid var(--outline-variant) } }
  @media (max-width: 599px) {
    .toolbar { gap: var(--s2) } .seg { width: 100%; display: flex } .seg button { flex: 1; justify-content: center; padding: 0 var(--s2) }
    .search { flex-basis: 100%; max-width: none } .sel { flex: 1 } .summary div { padding: var(--s3) var(--s4) } .summary b { font-size: 17px; line-height: 24px }
    aside { grid-template-columns: minmax(0, 1fr) } .hide-m { display: none } .tag { display: none }
  }
</style>
