<script>
  import { untrack } from 'svelte'
  import { Tween } from 'svelte/motion'
  import { flip } from 'svelte/animate'
  import Icon from './Icon.svelte'
  import Chart from './Chart.svelte'
  import Status from './Status.svelte'
  import { get } from './api.js'
  import { rp, pct, delta, hhmm, dateLong, dayName, dateShort, isoToMs, daysSince, stockStatus, suggestBuy, lineItems, qtyUnit, when, STAGES } from './fmt.js'
  let { version, now } = $props()

  let period = $state('hari')
  let data = $state(null)
  let error = $state('')
  let loadedFor = ''
  async function load() {
    const p = period
    try {
      const d = await get(`ringkasan?periode=${p}`)
      if (p === period) { data = d; error = ''; loadedFor = p }
    } catch (e) { if (loadedFor !== p) error = e.message }
  }
  $effect(() => { void version; void period; untrack(load) })

  const t = $derived(data?.totals)
  const b = $derived(data?.base)
  const big = new Tween(0, { duration: 600 })
  $effect(() => { if (t) big.target = t.sales })
  const stats = $derived(t ? [
    { label: 'Penjualan', value: rp(big.current), d: delta(t.sales, b.sales) },
    { label: 'Laba kotor', value: rp(t.profit), d: delta(t.profit, b.profit), extra: t.sales ? `margin ${pct(t.profit, t.sales)}` : '' },
    { label: 'Transaksi', value: t.count.toLocaleString('id-ID'), d: delta(t.count, b.count), extra: t.count ? `rata-rata ${rp(t.sales / t.count)}` : '' },
    { label: 'Servis diambil', value: rp(t.service), d: delta(t.service, b.service) },
  ] : [])

  const points = $derived.by(() => {
    if (!data) return []
    if (data.granularity === 'jam') return data.points.map((p) => {
      const h = String(p.key).padStart(2, '0'), n = String(p.key + 1).padStart(2, '0')
      return { label: h, tick: p.key % 3 === 2 ? `${h}.00` : '', title: `${h}.00–${n}.00`, value: p.value, profit: p.profit, future: p.future }
    })
    const last = data.points.length - 1
    return data.points.map((p, i) => {
      const ms = isoToMs(p.key), day = +p.key.slice(8)
      return { label: p.key, title: i === last ? 'Hari ini' : `${dayName(ms)} ${dateShort(ms)}`, value: p.value, profit: p.profit,
        tick: data.period === 'minggu' ? (i === last ? 'Hari ini' : `${dayName(ms)} ${day}`) : (day % 5 === 1 && last - i > 2) || i === last ? String(day) : '' }
    })
  })
  const current = $derived(data?.granularity === 'jam' ? points.findLastIndex((p) => !p.future) : points.length - 1)

  const age = (tk) => daysSince(tk.stage_changed_at ?? tk.created_at, now)
  const attention = $derived.by(() => {
    if (!data) return []
    const habis = data.low_stock.filter((p) => stockStatus(p) === 'habis')
    const tipis = data.low_stock.filter((p) => stockStatus(p) === 'menipis')
    const belanja = data.low_stock.reduce((a, p) => a + (suggestBuy(p) * p.average_cost) / 100, 0)
    const tk = data.tickets.map((x) => ({ ...x, age: age(x) }))
    const by = (s, min) => tk.filter((x) => x.stage === s && x.age >= min).sort((a, b) => b.age - a.age)
    return [
      habis.length && { tone: 'danger', icon: 'error', title: `${habis.length} barang habis`, sub: habis.map((p) => p.name).join(', '), href: '#stok?f=habis' },
      ...by('READY', 7).map((x) => ({ tone: 'danger', icon: 'clock', title: `${x.device} belum dijemput ${x.age} hari`, sub: [x.customer, x.phone].filter(Boolean).join(' · '), href: `#servis/${x.id}` })),
      tipis.length && { tone: 'warning', icon: 'cart', title: `${tipis.length} barang menipis`, sub: `Perkiraan belanja ${rp(belanja)}`, href: '#stok?f=menipis' },
      ...by('WAITING', 3).map((x) => ({ tone: 'warning', icon: 'clock', title: `${x.customer} belum menjawab harga ${x.age} hari`, sub: `${x.device}${x.price ? ' · ' + rp(x.price) : ''}`, href: `#servis/${x.id}` })),
      ...by('WORKING', 5).map((x) => ({ tone: 'info', icon: 'build', title: `${x.device} dikerjakan ${x.age} hari`, sub: `${x.customer}${x.technician ? ' · teknisi ' + x.technician : ''}`, href: `#servis/${x.id}` })),
      data.voided.length && { tone: 'neutral', icon: 'cancel', title: `${data.voided.length} penjualan dibatalkan sejak kemarin`, sub: data.voided.slice(0, 3).map((v) => `${rp(v.total)} oleh ${v.by}`).join(', '), href: '#transaksi?r=kemarin' },
    ].filter(Boolean)
  })
  const lanes = $derived.by(() => {
    const tk = data?.tickets ?? []
    return STAGES.slice(0, 4).map((s) => {
      const l = tk.filter((x) => x.stage === s.key).map(age)
      return { ...s, n: l.length, fresh: l.filter((a) => a < 3).length, aging: l.filter((a) => a >= 3 && a < 7).length, old: l.filter((a) => a >= 7).length }
    })
  })
  const maxLane = $derived(Math.max(1, ...lanes.map((l) => l.n)))
  const dLabel = (d) => (d === null ? 'baru' : `${Math.abs(d)}%`)
</script>

<div class="head">
  <p class="muted">{dateLong(now)}{#if data}{' · dibandingkan '}{data.base_label}{/if}</p>
  <div class="seg" role="radiogroup" aria-label="Periode">
    {#each [['hari', 'Hari ini'], ['minggu', '7 hari'], ['bulan', 'Bulan ini']] as [k, l]}
      <button role="radio" aria-checked={period === k} onclick={() => (period = k)}>{#if period === k}<Icon name="check" size={18} />{/if}{l}</button>
    {/each}
  </div>
</div>

{#if !data}
  <Status {error} onretry={load} />
{:else}
<section class="stats" aria-label="Angka utama" class:stale={loadedFor !== period}>
  {#each stats as s}
    <div class="stat card">
      <span class="lbl">{s.label}</span>
      <b class="val">{s.value}</b>
      {#if s.d !== 0}<span class="delta" class:down={s.d < 0} class:flat={s.d === 0}><Icon name={s.d < 0 ? 'down_trend' : 'up_trend'} size={16} />{dLabel(s.d)}</span>{:else}<span class="delta flat">sama</span>{/if}
      {#if s.extra}<span class="extra muted">{s.extra}</span>{/if}
    </div>
  {/each}
</section>

<div class="grid-a">
  <section class="card card-pad chart-card" aria-labelledby="h-chart">
    <div class="card-head"><h2 id="h-chart">{data.granularity === 'jam' ? 'Penjualan per jam' : 'Penjualan per hari'}</h2>{#if data.granularity === 'jam' && t.sales}<span class="muted t-body-s">jam arsir belum berjalan</span>{/if}</div>
    {#if t.sales || points.some((p) => p.value)}
      <Chart {points} {current} />
    {:else}
      <div class="empty"><Icon name="receipt" /><b>Belum ada penjualan {period === 'hari' ? 'hari ini' : 'di periode ini'}</b><span class="muted">Grafik terisi begitu HP kasir mengirim penjualan.</span></div>
    {/if}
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
        <li class="ok"><Icon name="check" />Tidak ada yang perlu ditindak.</li>
      {/each}
    </ul>
  </section>
</div>

<div class="grid-b">
  <section class="card recent" aria-labelledby="h-recent">
    <div class="card-head pad"><h2 id="h-recent">Penjualan terbaru</h2></div>
    <ol>
      {#each data.recent as s (s.id)}
        <li animate:flip={{ duration: 300 }}>
          <a href="#transaksi/{s.id}">
            <time>{hhmm(s.created_at)}</time>
            <span class="tx"><span class="nm" class:void={s.voided_at}>{lineItems(s)}</span><small>{when(s.created_at, now).split(',')[0]} · {s.operator} · {s.payment_method || 'Tunai'}{s.voided_at ? ' · dibatalkan' : s.discount ? ` · diskon ${rp(s.discount)}` : ''}</small></span>
            <span class="amt"><b class:void={s.voided_at}>{rp(s.total)}</b><small>{s.voided_at ? '—' : `laba ${rp(s.profit)}`}</small></span>
          </a>
        </li>
      {:else}
        <li class="none muted">Belum ada penjualan yang terkirim dari HP kasir.</li>
      {/each}
    </ol>
    <a class="all" href="#transaksi">Lihat semua transaksi<Icon name="right" size={18} /></a>
  </section>

  <section class="card card-pad lanes" aria-labelledby="h-lanes">
    <div class="card-head"><h2 id="h-lanes">Servis di toko</h2><span class="muted t-body-s">{data.tickets.length} perangkat</span></div>
    {#each lanes as l}
      <a class="lane" href="#servis?t={l.key}">
        <span class="nm">{l.label}</span><b>{l.n}</b>
        <span class="track" style="width:{(l.n / maxLane) * 100}%" aria-label="{l.fresh} di bawah 3 hari, {l.aging} 3–6 hari, {l.old} 7 hari atau lebih">
          {#if l.fresh}<i class="f" style="flex:{l.fresh}"></i>{/if}{#if l.aging}<i class="a" style="flex:{l.aging}"></i>{/if}{#if l.old}<i class="o" style="flex:{l.old}"></i>{/if}
        </span>
      </a>
    {/each}
    <p class="key t-body-s muted"><i class="f"></i>di bawah 3 hari <i class="a"></i>3–6 hari <i class="o"></i>7 hari atau lebih</p>
  </section>
</div>
{/if}

<style>
  .head { display: flex; align-items: center; justify-content: space-between; gap: var(--s3); flex-wrap: wrap; margin-bottom: var(--s4) }
  .stats { display: grid; grid-template-columns: repeat(4, minmax(0, 1fr)); gap: var(--s4); margin-bottom: var(--s4); transition: opacity var(--dur) var(--ease) }
  .stats.stale { opacity: .55 }
  .stat { display: flex; flex-direction: column; gap: 2px; padding: var(--s4) var(--s5) }
  .lbl { font-size: 14px; line-height: 20px; font-weight: 500; color: var(--on-surface-variant) }
  .val { font-size: 24px; line-height: 32px; font-weight: 600; letter-spacing: -.01em; margin: 2px 0 }
  .delta { display: inline-flex; align-items: center; gap: 4px; font-size: 13px; line-height: 18px; font-weight: 500; color: var(--success) }
  .delta.down { color: var(--danger) } .delta.flat { color: var(--on-surface-variant) }
  .extra { font-size: 12px; line-height: 16px }
  .grid-a, .grid-b { display: grid; grid-template-columns: minmax(0, 2fr) minmax(300px, 1fr); gap: var(--s4); margin-bottom: var(--s4) }
  .pad { padding: var(--s4) var(--s5) 0; margin-bottom: var(--s2) }
  .empty { min-height: 220px; display: grid; place-content: center; justify-items: center; gap: 6px; text-align: center; color: var(--on-surface-variant) }
  .empty b { color: var(--on-surface); font-weight: 500 }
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
  .recent li a { display: grid; grid-template-columns: 48px minmax(0, 1fr) auto; gap: var(--s3); align-items: center; padding: 10px var(--s3); border-radius: var(--r-m); color: var(--on-surface); transition: background var(--dur) var(--ease) }
  .recent li a:hover { background: var(--sc-low) }
  .recent li + li a { border-top: 1px solid var(--outline-variant); border-radius: 0 }
  .recent li a:hover { border-radius: var(--r-m) }
  .none { padding: var(--s4) var(--s3) }
  time { font-size: 13px; color: var(--on-surface-variant) }
  .nm { font-weight: 500; overflow: hidden; text-overflow: ellipsis; white-space: nowrap }
  .void { text-decoration: line-through; color: var(--on-surface-variant) }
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
    .extra { display: none }
    .grid-a, .grid-b { gap: var(--s3); margin-bottom: var(--s3) }
    .attention { order: -1 }
    .pad { padding: var(--s3) var(--s4) 0 }
    .recent li a { grid-template-columns: 40px minmax(0, 1fr) auto; padding: 10px var(--s2) }
  }
</style>
