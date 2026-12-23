<script>
  import Icon from './Icon.svelte'
  import Sheet from './Sheet.svelte'
  import { pastSales, dayLabel, rp, hhmm } from './data.js'
  let { sales, id = '', q: query = {} } = $props()

  let range = $state(query.r === 'kemarin' ? 'kemarin' : query.r === '7' ? '7' : 'hari')
  let op = $state('')
  let search = $state('')
  let showVoid = $state(true)
  let sort = $state({ key: 'time', dir: -1 })
  const all = $derived([...sales, ...pastSales])
  let selId = $state(Number(id) || null)
  const sel = $derived(all.find((s) => s.id === selId))

  const rows = $derived.by(() => {
    const n = search.trim().toLowerCase()
    const list = all.filter((s) => (range === 'hari' ? s.day === 0 : range === 'kemarin' ? s.day === 1 : true)
      && (!op || s.op === op) && (showVoid || !s.voided) && (!n || s.lines.some((l) => l.name.toLowerCase().includes(n))))
    const v = { time: (s) => -s.day * 10000 + s.minute, total: (s) => s.total, profit: (s) => s.profit }[sort.key]
    return list.toSorted((a, b) => (v(a) - v(b)) * sort.dir)
  })
  const valid = $derived(rows.filter((s) => !s.voided))
  const sum = $derived(valid.reduce((a, s) => ({ total: a.total + s.total, profit: a.profit + s.profit, discount: a.discount + s.discount }), { total: 0, profit: 0, discount: 0 }))
  const pay = $derived(Object.entries(valid.reduce((m, s) => ((m[s.pay] = (m[s.pay] || 0) + s.total), m), {})).sort((a, b) => b[1] - a[1]))
  const best = $derived.by(() => {
    const m = {}
    for (const s of valid) for (const l of s.lines) { m[l.name] ??= { name: l.name, unit: l.unit, q: 0, total: 0 }; m[l.name].q += l.q; m[l.name].total += l.total }
    return Object.values(m).sort((a, b) => b.total - a.total).slice(0, 5)
  })
  const pct = (a, b) => (b ? ((a / b) * 100).toLocaleString('id-ID', { minimumFractionDigits: 1, maximumFractionDigits: 1 }) : '0') + '%'
  const by = (key) => (sort = { key, dir: sort.key === key ? -sort.dir : -1 })
  const items = (s) => s.lines[0].name + (s.lines.length > 1 ? ` +${s.lines.length - 1}` : '')
  const when = (s) => (range === '7' ? `${dayLabel(s.day)}, ` : '') + hhmm(s.minute)
</script>

{#snippet sortBtn(key, label)}
  <button onclick={() => by(key)} aria-label="Urutkan menurut {label}">{label}{#if sort.key === key}<Icon name={sort.dir < 0 ? 'down' : 'up'} size={16} />{/if}</button>
{/snippet}

<div class="toolbar">
  <div class="seg" role="radiogroup" aria-label="Rentang">
    {#each [['hari', 'Hari ini'], ['kemarin', 'Kemarin'], ['7', '7 hari']] as [k, l]}<button role="radio" aria-checked={range === k} onclick={() => (range = k)}>{#if range === k}<Icon name="check" size={18} />{/if}{l}</button>{/each}
  </div>
  <label class="field search"><Icon name="search" /><input type="search" placeholder="Cari barang yang terjual" bind:value={search} /></label>
  <label class="field sel"><select bind:value={op} aria-label="Petugas"><option value="">Semua petugas</option><option>Rina</option><option>Dedi</option></select></label>
  <label class="check"><input type="checkbox" bind:checked={showVoid} /> Tampilkan yang dibatalkan</label>
</div>

<section class="card summary" aria-label="Ringkasan rentang">
  <div><span>Penjualan</span><b>{rp(sum.total)}</b></div>
  <div><span>Transaksi</span><b>{valid.length}{#if rows.length > valid.length}<small> + {rows.length - valid.length} batal</small>{/if}</b></div>
  <div><span>Rata-rata</span><b>{rp(valid.length ? sum.total / valid.length : 0)}</b></div>
  <div><span>Laba kotor</span><b>{rp(sum.profit)} <small class="tone-success">{pct(sum.profit, sum.total)}</small></b></div>
</section>

<div class="layout">
  <section class="card dl" style="--cols: 112px minmax(0, 1fr) 120px 140px" aria-label="Daftar transaksi">
    <div class="dl-head"><span>{@render sortBtn('time', 'Waktu')}</span><span>Barang</span><span class="r">{@render sortBtn('total', 'Total')}</span><span class="r">{@render sortBtn('profit', 'Laba')}</span></div>
    {#each rows as s (s.id)}
      <button class="dl-row" aria-current={selId === s.id} onclick={() => (selId = s.id)}>
        <span class="muted m-sub">{when(s)}<span class="m-only">{' · '}{s.op}</span></span>
        <span class="m-main"><span class="strong" class:void={s.voided}>{items(s)}</span>{#if s.voided}<span class="badge danger tag">Batal</span>{:else if s.discount}<span class="badge tag">Diskon</span>{/if}<small>{s.op} · {s.pay}</small></span>
        <span class="r m-num strong" class:void={s.voided}>{rp(s.total)}</span>
        <span class="r m-num2"><span class="m-only">{s.voided ? '' : 'laba '}</span>{s.voided ? '—' : rp(s.profit)} <small class="hide-m">{s.voided ? '' : pct(s.profit, s.total)}</small></span>
      </button>
    {:else}
      <div class="dl-empty"><b>Tidak ada transaksi yang cocok</b>Ubah rentang waktu, petugas, atau kata pencarian.</div>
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
      <ol class="best">{#each best as b, i}<li><span class="rank">{i + 1}</span><span class="tx">{b.name}<small>{b.q} {b.unit}</small></span><b>{rp(b.total)}</b></li>{/each}</ol>
    </section>
  </aside>
</div>

{#if sel}
  <Sheet title={rp(sel.total)} subtitle="{dayLabel(sel.day)}, {hhmm(sel.minute)} · {sel.op} · {sel.pay}" onclose={() => (selId = null)}>
    {#if sel.voided}<p class="void-note"><Icon name="cancel" size={20} />Dibatalkan oleh {sel.voided.by}: {sel.voided.reason}. Tidak dihitung di penjualan.</p>{/if}
    <dl class="facts">
      <div><dt>Subtotal</dt><dd>{rp(sel.subtotal)}</dd></div>
      <div><dt>Diskon</dt><dd>{sel.discount ? `−${rp(sel.discount)}` : '—'}</dd></div>
      <div><dt>Modal</dt><dd>{rp(sel.cost)}</dd></div>
      <div><dt>Laba kotor</dt><dd class="tone-success">{rp(sel.profit)} · {pct(sel.profit, sel.total)}</dd></div>
    </dl>
    <h3 class="section-title">Barang ({sel.lines.length})</h3>
    <ul class="lines">
      {#each sel.lines as l}
        <li><span class="tx"><a class="strong" href="#stok/{encodeURIComponent(l.name)}">{l.name}</a><small>{l.q} {l.unit} × {rp(l.total / l.q)} · modal {rp(l.cost)}</small></span><span class="r"><b>{rp(l.total)}</b><small class="tone-success">laba {rp(l.total - l.cost)}</small></span></li>
      {/each}
    </ul>
  </Sheet>
{/if}

<style>
  .toolbar { display: flex; flex-wrap: wrap; align-items: center; gap: var(--s3); margin-bottom: var(--s4) }
  .search { flex: 1 1 260px; max-width: 420px } .sel { width: 180px }
  .summary { display: grid; grid-template-columns: repeat(4, minmax(0, 1fr)); margin-bottom: var(--s4) }
  .summary div { padding: var(--s4) var(--s5); display: flex; flex-direction: column; gap: 2px }
  .summary div + div { border-left: 1px solid var(--outline-variant) }
  .summary span { font-size: 13px; color: var(--on-surface-variant) }
  .summary b { font-size: 20px; line-height: 28px; font-weight: 600 }
  .summary small { font-size: 13px; font-weight: 500 }
  .summary small:not(.tone-success) { color: var(--on-surface-variant) }
  .layout { display: grid; grid-template-columns: minmax(0, 1fr) 320px; gap: var(--s4); align-items: start }
  aside { display: grid; gap: var(--s4); position: sticky; top: 88px }
  .tag { margin-left: var(--s2); vertical-align: 1px; height: 20px }
  .bar-row { padding: var(--s2) 0 }
  .row { display: flex; justify-content: space-between; margin-bottom: 6px }
  .row b { font-weight: 600 }
  .bar-row small { display: block; margin-top: 4px; font-size: 12px }
  .best li { display: grid; grid-template-columns: 24px minmax(0, 1fr) auto; gap: var(--s3); align-items: center; padding: var(--s2) 0; border-top: 1px solid var(--outline-variant) }
  .best li:first-child { border-top: 0 }
  .rank { width: 24px; height: 24px; border-radius: 50%; background: var(--sc); display: grid; place-items: center; font-size: 12px; font-weight: 600; color: var(--on-surface-variant) }
  .tx { display: flex; flex-direction: column; min-width: 0 } .tx small, .lines small { font-size: 12px; line-height: 16px; color: var(--on-surface-variant) }
  .best b { font-weight: 600 }
  .void-note { display: flex; gap: var(--s2); align-items: flex-start; padding: var(--s3); border-radius: var(--r-m); background: var(--danger-c); color: var(--on-danger-c); margin-bottom: var(--s4); font-size: 14px }
  .lines li { display: flex; justify-content: space-between; gap: var(--s3); padding: var(--s3) 0; border-bottom: 1px solid var(--outline-variant) }
  .lines .r { display: flex; flex-direction: column; text-align: right } .lines b { font-weight: 600 }
  .strong { font-weight: 500 }
  @media (max-width: 1199px) { .layout { grid-template-columns: minmax(0, 1fr) } aside { position: static; grid-template-columns: 1fr 1fr } }
  @media (max-width: 839px) { .summary { grid-template-columns: 1fr 1fr } .summary div:nth-child(3) { border-left: 0 } .summary div:nth-child(n+3) { border-top: 1px solid var(--outline-variant) } }
  @media (max-width: 599px) {
    .toolbar { gap: var(--s2) } .seg { width: 100%; display: flex } .seg button { flex: 1; justify-content: center }
    .search { flex-basis: 100%; max-width: none } .sel { flex: 1 } .summary div { padding: var(--s3) var(--s4) } .summary b { font-size: 17px; line-height: 24px }
    aside { grid-template-columns: minmax(0, 1fr) } .hide-m { display: none } .tag { display: none }
  }
</style>
