<script>
  import Chart from './Chart.svelte'
  import { pastDays, categoryShare, prevMonth, rp } from './data.js'
  let { today } = $props()

  // Desember: 21 hari tercatat + hari ini (berjalan). November: dibuat dari pola yang sama.
  const novDays = Array.from({ length: 30 }, (_, i) => {
    const wd = (i + 7) % 7 // 1 Nov 2026 = Minggu
    const base = wd === 0 ? 2.4e6 : wd === 6 ? 4.6e6 : 3.25e6
    const sales = Math.round(base * (0.85 + ((i * 37) % 30) / 100) / 500) * 500
    return { day: i + 1, label: `${i + 1}`, sales, profit: Math.round(sales * 0.225), count: Math.round(sales / 107000), discount: Math.round(sales * 0.004 / 500) * 500, service: (i % 3) * 75000 }
  })
  let month = $state('des')
  const days = $derived(month === 'des'
    ? [...pastDays, { day: 22, label: 'Sel 22', sales: today.sales, profit: today.profit, count: today.count, discount: today.discount, service: today.service, running: true }]
    : novDays)
  const sum = $derived(days.reduce((a, d) => ({ sales: a.sales + d.sales, profit: a.profit + d.profit, count: a.count + d.count, service: a.service + d.service, discount: a.discount + d.discount }),
    { sales: 0, profit: 0, count: 0, service: 0, discount: 0 }))
  // Pembanding: November pada jumlah hari yang sama
  const base = $derived(month === 'des'
    ? novDays.slice(0, days.length).reduce((a, d) => ({ sales: a.sales + d.sales, profit: a.profit + d.profit, count: a.count + d.count, service: a.service + d.service }), { sales: 0, profit: 0, count: 0, service: 0 })
    : { sales: 91.2e6, profit: 20.3e6, count: 860, service: 3.6e6 })
  const delta = (a, b) => Math.round(((a - b) / b) * 100)
  const projection = $derived(month === 'des' ? Math.round(sum.sales / (days.length - 0.5) * 31 / 100000) * 100000 : null)
  const points = $derived(days.map((d) => ({ label: String(d.day), title: `${d.day} ${month === 'des' ? 'Des' : 'Nov'}`, tick: d.day % 5 === 1 && d.day < days.length - 2 ? String(d.day) : '', value: d.sales, profit: d.profit })))
  const cats = $derived(categoryShare.map(([name, share, margin]) => ({ name, sales: sum.sales * share, profit: sum.sales * share * margin, margin })))
  const staff = $derived([['Rina', 0.57], ['Dedi', 0.43]].map(([n, s]) => ({ n, sales: sum.sales * s, count: Math.round(sum.count * s) })))
  const pct = (n) => (n * 100).toLocaleString('id-ID', { maximumFractionDigits: 1 }) + '%'
  const title = $derived(month === 'des' ? 'Desember 2026' : 'November 2026')

  function csv() {
    const head = 'tanggal,transaksi,penjualan,diskon,modal,laba_kotor,pendapatan_servis'
    const y = month === 'des' ? '2026-12' : '2026-11'
    const lines = days.map((d) => [`${y}-${String(d.day).padStart(2, '0')}`, d.count, d.sales, d.discount, d.sales - d.profit, d.profit, d.service].join(','))
    const a = document.createElement('a')
    a.href = URL.createObjectURL(new Blob([head + '\n' + lines.join('\n') + '\n'], { type: 'text/csv' }))
    a.download = `laporan-ajt-${y}.csv`
    a.click()
  }
</script>

<div class="u-head">
  <div class="mh">
    <button class="nav" disabled={month === 'nov'} onclick={() => (month = 'nov')} aria-label="Bulan sebelumnya">‹</button>
    <h1>{title}</h1>
    <button class="nav" disabled={month === 'des'} onclick={() => (month = 'des')} aria-label="Bulan berikutnya">›</button>
  </div>
  <button class="u-btn" onclick={csv}>Unduh CSV</button>
</div>

<div class="kpi">
  {#each [['Penjualan', sum.sales, base.sales, true], ['Laba kotor', sum.profit, base.profit, true], ['Servis diambil', sum.service, base.service, true], ['Transaksi', sum.count, base.count, false]] as [l, v, b, money]}
    {@const d = delta(v, b)}
    <div class="u-panel">
      <span class="l">{l}</span>
      <b class="v">{money ? rp(v) : v.toLocaleString('id-ID')}</b>
      <span class="d" class:down={d < 0}>{d < 0 ? '▼' : '▲'} {Math.abs(d)}% <span class="muted">dari {month === 'des' ? `1–${days.length} Nov` : 'Oktober'}</span></span>
      {#if l === 'Laba kotor'}<span class="muted s">margin {pct(sum.profit / sum.sales)}</span>{/if}
      {#if l === 'Penjualan' && projection}<span class="muted s">perkiraan akhir bulan {rp(projection)}</span>{/if}
    </div>
  {/each}
</div>

<div class="u-panel chart"><h2>Penjualan per hari</h2><Chart {points} current={days.length - 1} unitLabel="per hari" /></div>

<div class="two">
  <div class="u-panel">
    <h2>Per kategori</h2>
    <table class="u-table">
      <thead><tr><th>Kategori</th><th class="n">Penjualan</th><th class="n hide-sm">Laba</th><th class="n">Margin</th></tr></thead>
      <tbody>{#each cats as c}<tr>
        <td>{c.name}<span class="bar"><i style="width:{(c.sales / cats[0].sales) * 100}%"></i></span></td>
        <td class="n">{rp(c.sales)}</td><td class="n hide-sm">{rp(c.profit)}</td><td class="n" class:hi={c.margin >= 0.3}>{pct(c.margin)}</td></tr>{/each}</tbody>
    </table>
  </div>
  <div class="u-panel">
    <h2>Per petugas</h2>
    {#each staff as s}
      <div class="st"><div class="row"><b>{s.n}</b><span>{rp(s.sales)}</span></div>
        <span class="bar"><i style="width:{(s.sales / sum.sales) * 100}%"></i></span><small class="muted">{s.count} transaksi · {pct(s.sales / sum.sales)} dari penjualan</small></div>
    {/each}
    <p class="muted s">Diskon diberikan bulan ini {rp(sum.discount)}.</p>
  </div>
</div>

<div class="u-panel flush days">
  <table class="u-table">
    <thead><tr><th>Tanggal</th><th class="n">Trx</th><th class="n">Penjualan</th><th class="n hide-sm">Diskon</th><th class="n hide-sm">Modal</th><th class="n">Laba</th><th class="n hide-sm">Servis</th></tr></thead>
    <tbody>
      {#each days.toReversed() as d}
        <tr><td>{d.label}{#if d.running} <span class="u-chip info">berjalan</span>{/if}</td><td class="n">{d.count}</td><td class="n">{rp(d.sales)}</td><td class="n hide-sm">{rp(d.discount)}</td>
          <td class="n hide-sm">{rp(d.sales - d.profit)}</td><td class="n">{rp(d.profit)}</td><td class="n hide-sm">{d.service ? rp(d.service) : '—'}</td></tr>
      {/each}
    </tbody>
    <tfoot><tr><td>Jumlah</td><td class="n">{sum.count}</td><td class="n">{rp(sum.sales)}</td><td class="n hide-sm">{rp(sum.discount)}</td><td class="n hide-sm">{rp(sum.sales - sum.profit)}</td><td class="n">{rp(sum.profit)}</td><td class="n hide-sm">{rp(sum.service)}</td></tr></tfoot>
  </table>
</div>
<p class="muted s foot">Penjualan yang dibatalkan tidak dihitung. Laba kotor = penjualan − modal rata-rata barang terjual, sama dengan laporan di aplikasi.</p>

<style>
  .mh { display: flex; align-items: center; gap: 8px }
  .nav { width: 36px; height: 36px; border-radius: 50%; border: 1px solid var(--olv); background: var(--surf); font-size: 20px; cursor: pointer; color: var(--text) }
  .nav:disabled { opacity: .35; cursor: default }
  .kpi { display: grid; grid-template-columns: repeat(4, minmax(0, 1fr)); gap: 12px; margin-bottom: 12px }
  .kpi .u-panel { display: flex; flex-direction: column; gap: 2px }
  .l { font-size: 13px; color: var(--muted) }
  .v { font-size: 24px; font-weight: 760; letter-spacing: -.02em }
  .d { font-size: 12.5px; color: var(--ok); font-weight: 600 } .d.down { color: var(--bad) }
  .s { font-size: 12.5px }
  .chart { margin-bottom: 12px }
  .two { display: grid; grid-template-columns: minmax(0, 1.4fr) minmax(0, 1fr); gap: 12px; margin-bottom: 12px }
  .two .u-table td, .two .u-table th { padding-left: 0 }
  .bar { display: block; height: 5px; border-radius: 3px; background: var(--sec); margin-top: 5px; overflow: hidden }
  .bar i { display: block; height: 100%; background: var(--pri); border-radius: 3px }
  .hi { color: var(--ok); font-weight: 650 }
  .st { margin: 12px 0 }
  .st .row { display: flex; justify-content: space-between; font-size: 14px }
  .days tfoot td { font-weight: 700; border-top: 1px solid var(--olv) }
  .foot { margin-top: 8px }
  @media (max-width: 1000px) { .kpi { grid-template-columns: repeat(2, minmax(0, 1fr)) } .two { grid-template-columns: minmax(0, 1fr) } }
  @media (max-width: 700px) { .kpi { gap: 8px } .kpi .u-panel { padding: 14px } .v { font-size: clamp(17px, 5.2vw, 22px) } .d .muted { display: block } }
</style>
