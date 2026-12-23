<script>
  import { Tween } from 'svelte/motion'
  import { fly } from 'svelte/transition'
  import { flip } from 'svelte/animate'
  import Icon from './Icon.svelte'
  import Chart from './Chart.svelte'
  import { pastDays, tickets, catalog, pastSales, STAGES, rp, hhmm, OPEN, CLOSE } from './data.js'
  let { sales, today, clock, fresh, running, ontoggle } = $props()

  let period = $state('hari')
  const sum = (days, base) => days.reduce((a, d) => ({ sales: a.sales + d.sales, profit: a.profit + d.profit, count: a.count + d.count, service: a.service + d.service }), { ...base })
  const totals = $derived(period === 'hari' ? today : period === 'minggu' ? sum(pastDays.slice(-6), today) : sum(pastDays, today))
  // Pembanding yang adil: hari ini vs Selasa lalu di jam yang sama; 7 hari vs 7 hari sebelumnya; bulan vs November (data contoh)
  const base = $derived.by(() => {
    if (period === 'hari') { const f = (clock - OPEN) / (CLOSE - OPEN), d = pastDays[14]; return { sales: d.sales * f, profit: d.profit * f, count: d.count * f, service: 225000, label: 'Selasa lalu pada jam yang sama' } }
    if (period === 'minggu') return { ...sum(pastDays.slice(8, 15), { sales: 0, profit: 0, count: 0, service: 0 }), label: '7 hari sebelumnya' }
    const s = sum(pastDays, today); return { sales: s.sales * .94, profit: s.profit * .97, count: s.count * .96, service: s.service * 1.1, label: '1–22 November' }
  })
  const delta = (a, b) => (b ? Math.round(((a - b) / b) * 100) : 0)
  const margin = $derived(totals.sales ? (totals.profit / totals.sales) * 100 : 0)
  const big = new Tween(0, { duration: 600 })
  $effect(() => { big.target = totals.sales })

  const stats = $derived([
    { label: 'Penjualan', value: rp(big.current), d: delta(totals.sales, base.sales) },
    { label: 'Laba kotor', value: rp(totals.profit), d: delta(totals.profit, base.profit), extra: `margin ${margin.toLocaleString('id-ID', { maximumFractionDigits: 1 })}%` },
    { label: 'Transaksi', value: totals.count.toLocaleString('id-ID'), d: delta(totals.count, base.count), extra: `rata-rata ${rp(totals.sales / Math.max(1, totals.count))}` },
    { label: 'Servis diambil', value: rp(totals.service), d: delta(totals.service, base.service) },
  ])

  const points = $derived.by(() => {
    if (period === 'hari') return Array.from({ length: 13 }, (_, k) => {
      const h = k + 8, inH = sales.filter((s) => Math.floor(s.minute / 60) === h), p = (n) => String(n).padStart(2, '0')
      return { future: h > Math.floor(clock / 60), label: p(h), tick: h % 3 === 2 ? `${p(h)}.00` : '', title: `${p(h)}.00–${p(h + 1)}.00`, value: inH.reduce((a, s) => a + s.total, 0), profit: inH.reduce((a, s) => a + s.profit, 0) }
    })
    const d = (period === 'minggu' ? pastDays.slice(-6) : pastDays).map((x) => ({ label: x.label, title: `${x.label} Des`, tick: period === 'bulan' ? (x.day % 5 === 1 && x.day < 20 ? String(x.day) : '') : x.label, value: x.sales, profit: x.profit }))
    return [...d, { label: 'Sel 22', title: 'Hari ini', tick: period === 'bulan' ? '22' : 'Hari ini', value: today.sales, profit: today.profit }]
  })
  const current = $derived(period === 'hari' ? Math.floor(clock / 60) - 8 : points.length - 1)

  // Antrean perhatian: diambil dari data yang ada, diurutkan menurut tingkat
  const habis = catalog.filter((p) => p.avail - p.reserved <= 0)
  const tipis = catalog.filter((p) => p.avail - p.reserved > 0 && p.avail - p.reserved <= p.min)
  const belanja = [...habis, ...tipis].reduce((a, p) => a + Math.max(p.min * 2 - (p.avail - p.reserved), 0) * p.cost, 0)
  const ready = tickets.filter((t) => t.stage === 'READY' && t.age >= 7)
  const waiting = tickets.filter((t) => t.stage === 'WAITING' && t.age >= 3)
  const slow = tickets.filter((t) => t.stage === 'WORKING' && t.age >= 5)
  const voided = pastSales.filter((s) => s.voided && s.day <= 1)
  const attention = [
    habis.length && { tone: 'danger', icon: 'error', title: `${habis.length} barang habis`, sub: habis.map((p) => p.name).join(', '), href: '#stok?f=habis' },
    ...ready.map((t) => ({ tone: 'danger', icon: 'clock', title: `${t.device} belum dijemput ${t.age} hari`, sub: `${t.customer} · ${t.phone}`, href: `#servis/${t.id}` })),
    tipis.length && { tone: 'warning', icon: 'cart', title: `${tipis.length} barang menipis`, sub: `Perkiraan belanja ${rp(belanja)}`, href: '#stok?f=menipis' },
    ...waiting.map((t) => ({ tone: 'warning', icon: 'clock', title: `${t.customer} belum menjawab harga ${t.age} hari`, sub: `${t.device} · ${rp(t.price)}`, href: `#servis/${t.id}` })),
    ...slow.map((t) => ({ tone: 'info', icon: 'build', title: `${t.device} dikerjakan ${t.age} hari`, sub: `${t.customer} · teknisi ${t.tech}`, href: `#servis/${t.id}` })),
    voided.length && { tone: 'neutral', icon: 'cancel', title: `${voided.length} penjualan dibatalkan kemarin`, sub: voided.map((s) => `${rp(s.total)} oleh ${s.voided.by}`).join(', '), href: '#transaksi?r=kemarin' },
  ].filter(Boolean)

  const lanes = STAGES.map((s) => {
    const l = tickets.filter((t) => t.stage === s.key)
    return { ...s, n: l.length, fresh: l.filter((t) => t.age < 3).length, aging: l.filter((t) => t.age >= 3 && t.age < 7).length, old: l.filter((t) => t.age >= 7).length }
  })
  const maxLane = Math.max(...lanes.map((l) => l.n))
  const itemsText = (s) => s.lines[0].name + (s.lines.length > 1 ? ` +${s.lines.length - 1} barang` : ` · ${s.lines[0].q} ${s.lines[0].unit}`)
</script>

<div class="head">
  <p class="muted">Selasa, 22 Desember 2026 · dibandingkan {base.label}</p>
  <div class="seg" role="radiogroup" aria-label="Periode">
    {#each [['hari', 'Hari ini'], ['minggu', '7 hari'], ['bulan', 'Bulan ini']] as [k, l]}
      <button role="radio" aria-checked={period === k} onclick={() => (period = k)}>{#if period === k}<Icon name="check" size={18} />{/if}{l}</button>
    {/each}
  </div>
</div>

<section class="stats" aria-label="Angka utama">
  {#each stats as s}
    <div class="stat card">
      <span class="lbl">{s.label}</span>
      <b class="val">{s.value}</b>
      <span class="delta" class:down={s.d < 0}><Icon name={s.d < 0 ? 'down_trend' : 'up_trend'} size={16} />{Math.abs(s.d)}%</span>
      {#if s.extra}<span class="extra muted">{s.extra}</span>{/if}
    </div>
  {/each}
</section>

<div class="grid-a">
  <section class="card card-pad chart-card" aria-labelledby="h-chart">
    <div class="card-head"><h2 id="h-chart">{period === 'hari' ? 'Penjualan per jam' : 'Penjualan per hari'}</h2>{#if period === 'hari'}<span class="muted t-body-s">jam arsir belum berjalan</span>{/if}</div>
    <Chart {points} {current} />
  </section>

  <section class="card attention" aria-labelledby="h-att">
    <div class="card-head pad"><h2 id="h-att">Perlu perhatian</h2><span class="badge {attention.length ? 'danger' : 'success'}">{attention.length}</span></div>
    <ul>
      {#each attention as a}
        <li><a href={a.href}>
          <span class="ic {a.tone}"><Icon name={a.icon} size={20} /></span>
          <span class="tx"><b>{a.title}</b><small>{a.sub}</small></span>
          <Icon name="right" size={20} />
        </a></li>
      {:else}
        <li class="ok"><Icon name="check" /> Tidak ada yang perlu ditindak.</li>
      {/each}
    </ul>
  </section>
</div>

<div class="grid-b">
  <section class="card recent" aria-labelledby="h-recent">
    <div class="card-head pad"><h2 id="h-recent">Penjualan terbaru</h2>
      <button class="btn text" onclick={ontoggle}>{running ? 'Jeda contoh' : 'Lanjutkan contoh'}</button></div>
    <ol>
      {#each sales.slice(0, 6) as s (s.id)}
        <li animate:flip={{ duration: 300 }} in:fly={{ y: -12, duration: 300 }} class:fresh={s.id === fresh}>
          <a href="#transaksi/{s.id}">
            <time>{hhmm(s.minute)}</time>
            <span class="tx"><span class="nm">{itemsText(s)}</span><small>{s.op} · {s.pay}{s.discount ? ` · diskon ${rp(s.discount)}` : ''}</small></span>
            <span class="amt"><b>{rp(s.total)}</b><small>laba {rp(s.profit)}</small></span>
          </a>
        </li>
      {/each}
    </ol>
    <a class="all" href="#transaksi">Lihat semua transaksi hari ini ({sales.length})<Icon name="right" size={18} /></a>
  </section>

  <section class="card card-pad lanes" aria-labelledby="h-lanes">
    <div class="card-head"><h2 id="h-lanes">Servis di toko</h2><span class="muted t-body-s">{tickets.length} perangkat</span></div>
    {#each lanes as l}
      <a class="lane" href="#servis?t={l.key}">
        <span class="nm">{l.label}</span><b>{l.n}</b>
        <span class="track" style="width:{(l.n / maxLane) * 100}%" aria-label="{l.fresh} baru, {l.aging} 3–6 hari, {l.old} 7 hari atau lebih">
          {#if l.fresh}<i class="f" style="flex:{l.fresh}"></i>{/if}{#if l.aging}<i class="a" style="flex:{l.aging}"></i>{/if}{#if l.old}<i class="o" style="flex:{l.old}"></i>{/if}
        </span>
      </a>
    {/each}
    <p class="key t-body-s muted"><i class="f"></i>di bawah 3 hari <i class="a"></i>3–6 hari <i class="o"></i>7 hari atau lebih</p>
  </section>
</div>

<style>
  .head { display: flex; align-items: center; justify-content: space-between; gap: var(--s3); flex-wrap: wrap; margin-bottom: var(--s4) }
  .stats { display: grid; grid-template-columns: repeat(4, minmax(0, 1fr)); gap: var(--s4); margin-bottom: var(--s4) }
  .stat { display: flex; flex-direction: column; gap: 2px; padding: var(--s4) var(--s5) }
  .lbl { font-size: 14px; line-height: 20px; font-weight: 500; color: var(--on-surface-variant) }
  .val { font-size: 24px; line-height: 32px; font-weight: 600; letter-spacing: -.01em; margin: 2px 0 }
  .delta { display: inline-flex; align-items: center; gap: 4px; font-size: 13px; line-height: 18px; font-weight: 500; color: var(--success) }
  .delta.down { color: var(--danger) } .delta .muted { font-weight: 400 }
  .extra { font-size: 12px; line-height: 16px }
  .grid-a { display: grid; grid-template-columns: minmax(0, 2fr) minmax(300px, 1fr); gap: var(--s4); margin-bottom: var(--s4) }
  .grid-b { display: grid; grid-template-columns: minmax(0, 2fr) minmax(300px, 1fr); gap: var(--s4) }
  .pad { padding: var(--s4) var(--s5) 0; margin-bottom: var(--s2) }
  .attention ul { padding: 0 var(--s2) var(--s2) }
  .attention a { display: flex; align-items: center; gap: var(--s3); padding: 10px var(--s3); border-radius: var(--r-m); color: var(--on-surface); transition: background var(--dur) var(--ease) }
  .attention a:hover { background: var(--sc-low) }
  .attention a > :global(svg:last-child) { color: var(--on-surface-variant); flex: none }
  .ic { width: 36px; height: 36px; border-radius: var(--r-s); display: grid; place-items: center; flex: none; background: var(--neutral-c); color: var(--on-neutral-c) }
  .ic.danger { background: var(--danger-c); color: var(--on-danger-c) } .ic.warning { background: var(--warning-c); color: var(--on-warning-c) } .ic.info { background: var(--info-c); color: var(--on-info-c) }
  .tx { display: flex; flex-direction: column; min-width: 0; flex: 1 }
  .tx b { font-weight: 500; font-size: 14px; line-height: 20px }
  .tx small, .amt small { font-size: 12px; line-height: 16px; color: var(--on-surface-variant); overflow: hidden; text-overflow: ellipsis; white-space: nowrap }
  .ok { display: flex; align-items: center; gap: var(--s2); padding: var(--s4); color: var(--success) }
  .recent ol { padding: 0 var(--s2) }
  .recent li a { display: grid; grid-template-columns: 48px minmax(0, 1fr) auto; gap: var(--s3); align-items: center; padding: 10px var(--s3); border-radius: var(--r-m); color: var(--on-surface); transition: background 1.2s var(--ease) }
  .recent li a:hover { background: var(--sc-low); transition-duration: var(--dur) }
  .recent li.fresh a { background: var(--primary-container); transition-duration: .15s }
  .recent li + li a { border-top: 1px solid var(--outline-variant); border-radius: 0 }
  .recent li.fresh a, .recent li a:hover { border-radius: var(--r-m) }
  time { font-size: 13px; color: var(--on-surface-variant) }
  .nm { font-weight: 500; overflow: hidden; text-overflow: ellipsis; white-space: nowrap }
  .amt { display: flex; flex-direction: column; text-align: right }
  .amt b { font-weight: 600 }
  .all { display: flex; align-items: center; gap: 4px; padding: var(--s3) var(--s5) var(--s4); font-weight: 500; border-top: 1px solid var(--outline-variant) }
  .lane { display: grid; grid-template-columns: minmax(0, 1fr) auto; grid-template-areas: "nm n" "tr tr"; gap: 6px var(--s3); padding: 10px 0; color: var(--on-surface); border-bottom: 1px solid var(--outline-variant) }
  .lane:last-of-type { border-bottom: 0 }
  .lane:hover .nm { color: var(--primary) }
  .lane .nm { grid-area: nm; font-weight: 500 } .lane b { grid-area: n; font-weight: 600 }
  .track { grid-area: tr; display: flex; gap: 2px; height: 8px; min-width: 8px }
  .track i, .key i { display: block; border-radius: 2px; background: var(--secondary) }
  .track i.a, .key i.a { background: var(--warning) } .track i.o, .key i.o { background: var(--danger) }
  .key { display: flex; align-items: center; flex-wrap: wrap; gap: 6px; margin-top: var(--s3) }
  .key i { width: 10px; height: 10px; margin-left: 6px } .key i:first-child { margin-left: 0 }
  @media (max-width: 1199px) {
    .stats { grid-template-columns: repeat(2, minmax(0, 1fr)) }
    .grid-a, .grid-b { grid-template-columns: minmax(0, 1fr) }
  }
  @media (max-width: 599px) {
    .head p { display: none } .head { margin-bottom: var(--s3) }
    .stats { gap: var(--s2); margin-bottom: var(--s3) }
    .stat { padding: var(--s3) var(--s4) } .val { font-size: 20px; line-height: 28px }
    .delta .muted, .extra { display: none }
    .grid-a, .grid-b { gap: var(--s3); margin-bottom: var(--s3) }
    .attention { order: -1 }
    .pad { padding: var(--s3) var(--s4) 0 }
    .recent li a { grid-template-columns: 40px minmax(0, 1fr) auto; padding: 10px var(--s2) }
  }
</style>
