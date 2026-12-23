<script>
  import Icon from './Icon.svelte'
  import Chart from './Chart.svelte'
  import { pastDays, categoryShare, pastSales, collected, rp } from './data.js'
  let { today } = $props()

  const days = $derived([...pastDays, { day: 22, label: 'Sel 22', sales: today.sales, profit: today.profit, count: today.count, discount: today.discount, service: today.service }])
  const m = $derived(days.reduce((a, d) => ({ sales: a.sales + d.sales, profit: a.profit + d.profit, count: a.count + d.count, discount: a.discount + d.discount, service: a.service + d.service }), { sales: 0, profit: 0, count: 0, discount: 0, service: 0 }))
  // November penuh 30 hari; bandingkan dengan 22 hari pertama November supaya adil
  const p = { sales: 99_850_000, profit: 21_960_000, count: 588, service: 3_120_000 }
  const pct = (a, b) => (b ? Math.round(((a - b) / b) * 100) : 0)
  const fmtPct = (n) => n.toLocaleString('id-ID', { maximumFractionDigits: 1 }) + '%'
  const rows = $derived([
    { k: 'Penjualan', v: rp(m.sales), d: pct(m.sales, p.sales) },
    { k: 'Laba kotor', v: rp(m.profit), d: pct(m.profit, p.profit), sub: `margin ${fmtPct((m.profit / m.sales) * 100)}` },
    { k: 'Transaksi', v: m.count.toLocaleString('id-ID'), d: pct(m.count, p.count), sub: `rata-rata ${rp(m.sales / m.count)}` },
    { k: 'Pendapatan servis', v: rp(collected.income), d: pct(collected.income, p.service), sub: `${collected.count} perangkat diambil` },
    { k: 'Diskon diberikan', v: rp(m.discount), sub: `${fmtPct((m.discount / m.sales) * 100)} dari penjualan` },
    { k: 'Penjualan dibatalkan', v: `${pastSales.filter((s) => s.voided).length} transaksi`, sub: rp(pastSales.filter((s) => s.voided).reduce((a, s) => a + s.total, 0)) },
  ])
  const points = $derived(days.map((d) => ({ label: d.label, title: d.day === 22 ? 'Hari ini' : `${d.label} Des`, tick: d.day % 7 === 1 || d.day === 22 ? String(d.day) : '', value: d.sales, profit: d.profit })))
  const weekday = $derived.by(() => {
    const names = ['Min', 'Sen', 'Sel', 'Rab', 'Kam', 'Jum', 'Sab'], acc = names.map((n) => ({ n, s: 0, c: 0 }))
    for (const d of days) { const w = (d.day + 1) % 7; acc[w].s += d.sales; acc[w].c++ }
    return [...acc.slice(1), acc[0]].map((x) => ({ ...x, avg: x.c ? x.s / x.c : 0 }))
  })
  const maxW = $derived(Math.max(...weekday.map((w) => w.avg)))
  const cats = $derived(categoryShare.map(([name, share, margin]) => ({ name, sales: m.sales * share, share, margin, profit: m.sales * share * margin })))
  const maxShare = Math.max(...categoryShare.map((c) => c[1]))

  let note = $state('')
  function csv(kind) {
    const lines = kind === 'harian'
      ? ['tanggal,penjualan,laba_kotor,transaksi,diskon', ...days.map((d) => `2026-12-${String(d.day).padStart(2, '0')},${d.sales},${Math.round(d.profit)},${d.count},${d.discount}`)]
      : ['kategori,penjualan,porsi,margin', ...cats.map((c) => `"${c.name}",${Math.round(c.sales)},${c.share},${c.margin}`)]
    const url = URL.createObjectURL(new Blob([lines.join('\n')], { type: 'text/csv' }))
    const a = Object.assign(document.createElement('a'), { href: url, download: `ajt-${kind}-desember-2026.csv` })
    a.click(); URL.revokeObjectURL(url)
    note = `Berkas ${kind} diunduh (contoh)`; setTimeout(() => (note = ''), 3000)
  }
</script>

<div class="head">
  <div><h2 class="t-title-l">Desember 2026</h2><p class="muted t-body-s">1–22 Desember, dibandingkan dengan 1–22 November</p></div>
  <div class="actions">
    <button class="btn outlined" onclick={() => csv('harian')}><Icon name="download" />CSV harian</button>
    <button class="btn outlined" onclick={() => csv('kategori')}><Icon name="download" />CSV kategori</button>
  </div>
</div>
{#if note}<p class="toast" role="status">{note}</p>{/if}

<section class="card kpis" aria-label="Angka bulan ini">
  {#each rows as r}
    <div><span class="k">{r.k}</span><b>{r.v}</b>
      <span class="s">{#if r.d !== undefined}<span class="d" class:down={r.d < 0}><Icon name={r.d < 0 ? 'down_trend' : 'up_trend'} size={16} />{Math.abs(r.d)}%</span>{/if}{#if r.sub}<span class="muted">{r.sub}</span>{/if}</span></div>
  {/each}
</section>

<div class="grid">
  <section class="card card-pad wide" aria-labelledby="h-daily">
    <div class="card-head"><h2 id="h-daily">Penjualan harian</h2></div>
    <Chart {points} current={points.length - 1} height={200} />
  </section>

  <section class="card card-pad" aria-labelledby="h-week">
    <div class="card-head"><h2 id="h-week">Rata-rata per hari</h2></div>
    <ul class="week">
      {#each weekday as w}<li><span>{w.n}</span><span class="meter"><i style="width:{(w.avg / maxW) * 100}%"></i></span><b>{rp(Math.round(w.avg / 1000) * 1000)}</b></li>{/each}
    </ul>
    <p class="muted t-body-s">Sabtu paling ramai; Minggu toko buka setengah hari.</p>
  </section>
</div>

<section class="card dl cats" style="--cols: minmax(0, 1.4fr) minmax(0, 1.2fr) 130px 90px 130px" aria-labelledby="h-cat">
  <div class="card-head pad"><h2 id="h-cat">Per kategori</h2></div>
  <div class="dl-head"><span>Kategori</span><span>Porsi penjualan</span><span class="r">Penjualan</span><span class="r">Margin</span><span class="r">Laba kotor</span></div>
  {#each cats as c}
    <div class="dl-row">
      <span class="m-main strong">{c.name}</span>
      <span class="share"><span class="meter"><i style="width:{(c.share / maxShare) * 100}%"></i></span><span class="muted">{Math.round(c.share * 100)}%</span></span>
      <span class="r m-num strong">{rp(c.sales)}</span>
      <span class="r m-sub">{Math.round(c.margin * 100)}%<span class="m-only">{' margin · '}{Math.round(c.share * 100)}% porsi</span></span>
      <span class="r m-num2">{rp(c.profit)}</span>
    </div>
  {/each}
</section>

<style>
  .head { display: flex; align-items: flex-end; justify-content: space-between; gap: var(--s3); flex-wrap: wrap; margin-bottom: var(--s4) }
  .actions { display: flex; gap: var(--s2); flex-wrap: wrap }
  .toast { position: fixed; left: 50%; bottom: 24px; transform: translateX(-50%); background: var(--on-surface); color: var(--surface); padding: var(--s3) var(--s4); border-radius: var(--r-xs); z-index: 50; font-size: 14px }
  .kpis { display: grid; grid-template-columns: repeat(6, minmax(0, 1fr)); margin-bottom: var(--s4) }
  .kpis > div { padding: var(--s4) var(--s5); display: flex; flex-direction: column; gap: 2px; min-width: 0 }
  .kpis > div + div { border-left: 1px solid var(--outline-variant) }
  .k { font-size: 13px; color: var(--on-surface-variant) }
  .kpis b { font-size: 18px; line-height: 26px; font-weight: 600 }
  .s { display: flex; flex-wrap: wrap; gap: 4px 8px; font-size: 12px; line-height: 16px }
  .d { display: inline-flex; align-items: center; gap: 2px; color: var(--success); font-weight: 500 } .d.down { color: var(--danger) }
  .grid { display: grid; grid-template-columns: minmax(0, 2fr) minmax(300px, 1fr); gap: var(--s4); margin-bottom: var(--s4) }
  .week li { display: grid; grid-template-columns: 36px minmax(0, 1fr) 100px; gap: var(--s3); align-items: center; padding: 7px 0 }
  .week b { text-align: right; font-weight: 500; font-size: 13px }
  .week + p { margin-top: var(--s2) }
  .pad { padding: var(--s4) var(--s5) 0; margin: 0 }
  .share { display: grid; grid-template-columns: minmax(0, 1fr) 36px; gap: var(--s3); align-items: center }
  .share .muted { text-align: right; font-size: 13px }
  .strong { font-weight: 500 }
  @media (max-width: 1199px) {
    .kpis { grid-template-columns: repeat(3, minmax(0, 1fr)) } .kpis > div:nth-child(4) { border-left: 0 } .kpis > div:nth-child(n+4) { border-top: 1px solid var(--outline-variant) }
    .grid { grid-template-columns: minmax(0, 1fr) }
  }
  @media (max-width: 599px) {
    .kpis { grid-template-columns: 1fr 1fr } .kpis > div { padding: var(--s3) var(--s4); border-left: 0 !important; border-top: 0 !important }
    .kpis > div:nth-child(even) { border-left: 1px solid var(--outline-variant) !important } .kpis > div:nth-child(n+3) { border-top: 1px solid var(--outline-variant) !important }
    .kpis b { font-size: 16px; line-height: 24px }
    .actions { width: 100% } .actions .btn { flex: 1 }
    .pad { padding: var(--s3) var(--s4) var(--s2) }
  }
</style>
