<script>
  import { untrack } from 'svelte'
  import Icon from './Icon.svelte'
  import Chart from './Chart.svelte'
  import Status from './Status.svelte'
  import { get } from './api.js'
  import { rp, pct, delta, isoToMs, dayName, dateShort, HARI_PANJANG } from './fmt.js'
  let { version, now, q: query = {} } = $props()

  let month = $state(/^\d{4}-\d{2}$/.test(query.bulan ?? '') ? query.bulan : '')
  let data = $state(null)
  let error = $state('')
  let loadedFor = $state(null)
  async function load() {
    const m = month
    try {
      const d = await get(`laporan${m ? `?bulan=${m}` : ''}`)
      if (m === month) { data = d; error = ''; loadedFor = m }
    } catch (e) { if (loadedFor !== m) error = e.message }
  }
  $effect(() => { void version; void month; untrack(load) })
  const go = (m) => { month = m; history.replaceState(null, '', `#laporan?bulan=${m}`) }

  const s = $derived(data?.sum)
  const b = $derived(data?.base)
  const fmtD = (d) => (d === null ? 'baru' : `${Math.abs(d)}%`)
  const rows = $derived(data ? [
    { k: 'Penjualan', v: rp(s.sales), d: delta(s.sales, b.sales), sub: s.returned ? `sudah dikurangi retur ${rp(s.returned)}` : '' },
    { k: 'Laba kotor', v: rp(s.profit), d: delta(s.profit, b.profit), sub: s.sales ? `margin ${pct(s.profit, s.sales)}` : '' },
    { k: 'Transaksi', v: s.count.toLocaleString('id-ID'), d: delta(s.count, b.count), sub: s.count ? `rata-rata ${rp(s.sales / s.count)}` : '' },
    { k: 'Pendapatan servis', v: rp(s.service), d: delta(s.service, b.service), sub: `${data.collected.count} perangkat diambil` },
    { k: 'Diskon diberikan', v: rp(s.discount), sub: s.sales ? `${pct(s.discount, s.sales + s.discount)} dari penjualan` : '' },
    { k: 'Penjualan dibatalkan', v: `${data.voided.count} transaksi`, sub: data.voided.count ? rp(data.voided.total) : '' },
  ] : [])
  const points = $derived((data?.days ?? []).map((d, i, all) => {
    const ms = isoToMs(d.day), day = +d.day.slice(8)
    return { label: d.day, title: `${dayName(ms)} ${dateShort(ms)}`, tick: day % 7 === 1 || i === all.length - 1 ? String(day) : '', value: d.sales, profit: d.profit }
  }))
  const weekday = $derived.by(() => {
    const acc = HARI_PANJANG.map((n) => ({ n: n.slice(0, 3), s: 0, c: 0 }))
    for (const d of data?.days ?? []) { const w = new Date(isoToMs(d.day) + 7 * 3600e3).getUTCDay(); acc[w].s += d.sales; acc[w].c++ }
    return [...acc.slice(1), acc[0]].map((x) => ({ ...x, avg: x.c ? x.s / x.c : 0 }))
  })
  const maxW = $derived(Math.max(1, ...weekday.map((w) => w.avg)))
  const busiest = $derived(weekday.reduce((a, w) => (w.avg > a.avg ? w : a), weekday[0]))
  const catTotal = $derived((data?.categories ?? []).reduce((a, c) => a + c.total, 0))
  const maxCat = $derived(Math.max(1, ...(data?.categories ?? []).map((c) => c.total)))

  let note = $state('')
  function csvKategori() {
    const lines = ['kategori,penjualan,modal,laba_kotor,transaksi', ...data.categories.map((c) => `"${c.name.replaceAll('"', '""')}",${c.total},${c.cost},${c.total - c.cost},${c.count}`)]
    const url = URL.createObjectURL(new Blob([lines.join('\n') + '\n'], { type: 'text/csv' }))
    Object.assign(document.createElement('a'), { href: url, download: `kategori-ajt-${data.month}.csv` }).click()
    setTimeout(() => URL.revokeObjectURL(url), 1000)
    note = 'CSV kategori diunduh'; setTimeout(() => (note = ''), 3000)
  }
</script>

<div class="head">
  <div class="month">
    <button class="icon-btn" onclick={() => go(data.prev)} disabled={!data} aria-label="Bulan sebelumnya"><Icon name="left" /></button>
    <div><h2 class="t-title-l">{data?.label ?? 'Laporan'}</h2>{#if data}<p class="muted t-body-s">{data.span_label}, dibandingkan dengan {data.base_label}</p>{/if}</div>
    <button class="icon-btn" onclick={() => go(data.next)} disabled={!data?.next} aria-label="Bulan berikutnya"><Icon name="right" /></button>
  </div>
  {#if data}
    <div class="actions">
      <a class="btn outlined" href="/api/admin/laporan.csv?bulan={data.month}" download><Icon name="download" />CSV harian</a>
      <button class="btn outlined" onclick={csvKategori} disabled={!data.categories.length}><Icon name="download" />CSV kategori</button>
    </div>
  {/if}
</div>
{#if note}<p class="toast" role="status">{note}</p>{/if}

{#if !data}
  <Status {error} onretry={load} />
{:else}
<div class:stale={loadedFor !== month}>
<section class="card kpis" aria-label="Angka bulan ini">
  {#each rows as r}
    <div><span class="k">{r.k}</span><b>{r.v}</b>
      <span class="s">{#if r.d !== undefined && r.d !== 0}<span class="d" class:down={r.d < 0}><Icon name={r.d < 0 ? 'down_trend' : 'up_trend'} size={16} />{fmtD(r.d)}</span>{/if}{#if r.sub}<span class="muted">{r.sub}</span>{/if}</span></div>
  {/each}
</section>

<div class="grid">
  <section class="card card-pad" aria-labelledby="h-daily">
    <div class="card-head"><h2 id="h-daily">Penjualan harian</h2></div>
    {#if s.sales}<Chart {points} current={-1} height={200} />
    {:else}<p class="empty muted">Belum ada penjualan di bulan ini.</p>{/if}
  </section>
  <section class="card card-pad" aria-labelledby="h-week">
    <div class="card-head"><h2 id="h-week">Rata-rata per hari</h2></div>
    <ul class="week">
      {#each weekday as w}<li><span>{w.n}</span><span class="meter"><i style="width:{(w.avg / maxW) * 100}%"></i></span><b>{rp(Math.round(w.avg / 1000) * 1000)}</b></li>{/each}
    </ul>
    {#if s.sales}<p class="muted t-body-s">Paling ramai: {HARI_PANJANG.find((h) => h.startsWith(busiest.n))}.</p>{/if}
  </section>
</div>

<div class="grid two">
  <section class="card dl cats" aria-labelledby="h-cat">
    <div class="card-head pad"><h2 id="h-cat">Per kategori</h2><span class="muted t-body-s">nilai barang sebelum diskon nota dan retur</span></div>
    <div class="dl-head"><span>Kategori</span><span>Porsi</span><span class="r">Penjualan</span><span class="r">Margin</span><span class="r">Laba kotor</span></div>
    {#each data.categories as c}
      <div class="dl-row">
        <span class="m-main strong">{c.name}</span>
        <span class="share"><span class="meter"><i style="width:{(c.total / maxCat) * 100}%"></i></span><span class="muted">{pct(c.total, catTotal)}</span></span>
        <span class="r m-num strong">{rp(c.total)}</span>
        <span class="r m-sub"><span class="m-only">{'margin '}</span>{pct(c.total - c.cost, c.total)}<span class="m-only">{' · porsi '}{pct(c.total, catTotal)}</span></span>
        <span class="r m-num2">{rp(c.total - c.cost)}</span>
      </div>
    {:else}<div class="dl-empty">Belum ada penjualan di bulan ini.</div>{/each}
  </section>
  <section class="card card-pad" aria-labelledby="h-pay">
    <div class="card-head"><h2 id="h-pay">Cara bayar</h2><span class="muted t-body-s">sebelum retur</span></div>
    {#each data.payments as p}
      <div class="bar-row"><div class="row"><span>{p.name}</span><b>{rp(p.total)}</b></div><span class="meter"><i style="width:{(p.total / Math.max(1, s.sales + s.returned)) * 100}%"></i></span><small class="muted">{pct(p.total, s.sales + s.returned)} · {p.count} transaksi</small></div>
    {:else}<p class="muted">Belum ada penjualan.</p>{/each}
  </section>
</div>
</div>
{/if}

<style>
  .head { display: flex; align-items: center; justify-content: space-between; gap: var(--s3); flex-wrap: wrap; margin-bottom: var(--s4) }
  .month { display: flex; align-items: center; gap: var(--s2) }
  .actions { display: flex; gap: var(--s2); flex-wrap: wrap }
  .stale { opacity: .55; transition: opacity var(--dur) var(--ease) }
  .toast { position: fixed; left: 50%; bottom: 24px; transform: translateX(-50%); background: var(--on-surface); color: var(--surface); padding: var(--s3) var(--s4); border-radius: var(--r-xs); z-index: 50; font-size: 14px }
  .kpis { display: grid; grid-template-columns: repeat(6, minmax(0, 1fr)); margin-bottom: var(--s4) }
  .kpis > div { padding: var(--s4) var(--s5); display: flex; flex-direction: column; gap: 2px; min-width: 0 }
  .kpis > div + div { border-left: 1px solid var(--outline-variant) }
  .k { font-size: 13px; color: var(--on-surface-variant) }
  .kpis b { font-size: 18px; line-height: 26px; font-weight: 600 }
  .s { display: flex; flex-wrap: wrap; gap: 4px 8px; font-size: 12px; line-height: 16px }
  .d { display: inline-flex; align-items: center; gap: 2px; color: var(--success); font-weight: 500 } .d.down { color: var(--danger) }
  .grid { display: grid; grid-template-columns: minmax(0, 2fr) minmax(300px, 1fr); gap: var(--s4); margin-bottom: var(--s4); align-items: start }
  .grid > section { overflow-x: clip } /* label grafik di tepi kanan tidak melebarkan halaman di HP */
  .empty { padding: var(--s6) 0; text-align: center }
  .week li { display: grid; grid-template-columns: 36px minmax(0, 1fr) 100px; gap: var(--s3); align-items: center; padding: 7px 0 }
  .week b { text-align: right; font-weight: 500; font-size: 13px }
  .week + p { margin-top: var(--s2) }
  .pad { padding: var(--s4) var(--s5) 0; margin: 0 }
  .cats { --cols: minmax(0, 1.3fr) minmax(0, 1fr) 130px 72px 120px }
  .share { display: grid; grid-template-columns: minmax(0, 1fr) 48px; gap: var(--s3); align-items: center }
  .share .muted { text-align: right; font-size: 13px }
  .bar-row { padding: var(--s2) 0 }
  .row { display: flex; justify-content: space-between; margin-bottom: 6px } .row b { font-weight: 600 }
  .bar-row small { display: block; margin-top: 4px; font-size: 12px }
  .strong { font-weight: 500 }
  @media (max-width: 1199px) {
    .kpis { grid-template-columns: repeat(3, minmax(0, 1fr)) } .kpis > div:nth-child(4) { border-left: 0 } .kpis > div:nth-child(n+4) { border-top: 1px solid var(--outline-variant) }
    .grid { grid-template-columns: minmax(0, 1fr) }
  }
  @media (max-width: 599px) {
    .kpis { grid-template-columns: 1fr 1fr } .kpis > div { padding: var(--s3) var(--s4); border-left: 0 !important; border-top: 0 !important }
    .kpis > div:nth-child(even) { border-left: 1px solid var(--outline-variant) !important } .kpis > div:nth-child(n+3) { border-top: 1px solid var(--outline-variant) !important }
    .kpis b { font-size: 16px; line-height: 24px }
    .month { width: 100%; justify-content: space-between } .month > div { text-align: center }
    .actions { width: 100% } .actions .btn { flex: 1 }
    .pad { padding: var(--s3) var(--s4) var(--s2) }
    .cats .share { display: none } .cats .m-sub { text-align: left; justify-self: start }
  }
</style>
