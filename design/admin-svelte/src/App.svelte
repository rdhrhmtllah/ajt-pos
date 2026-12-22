<script>
  import { onMount } from 'svelte'
  import { Tween } from 'svelte/motion'
  import { cubicOut } from 'svelte/easing'
  import { fly } from 'svelte/transition'
  import { flip } from 'svelte/animate'
  import Chart from './Chart.svelte'
  import Service from './Service.svelte'
  import Restock from './Restock.svelte'
  import Transaksi from './Transaksi.svelte'
  import Stok from './Stok.svelte'
  import Servis from './Servis.svelte'
  import Pelanggan from './Pelanggan.svelte'
  import Laporan from './Laporan.svelte'
  import Pengaturan from './Pengaturan.svelte'
  import { todaySales, pastDays, makeSale, rp, hhmm, OPEN, CLOSE, START } from './data.js'

  const reduce = typeof matchMedia === 'function' && matchMedia('(prefers-reduced-motion: reduce)').matches
  let sales = $state(todaySales)
  let clock = $state(START)
  let lastSync = $state(4) // detik sejak kiriman terakhir dari HP
  let fresh = $state(0) // id transaksi terbaru untuk disorot
  let last = $state({ who: todaySales[0].op, text: `mencatat penjualan ${rp(todaySales[0].total)}` })
  let period = $state('hari')
  let dark = $state(false)
  let running = $state(true)
  let more = $state(false)
  const routeOf = () => (location.hash.slice(1) || 'ringkasan').split('/')[0]
  let route = $state(routeOf())
  $effect(() => { const f = () => { route = routeOf(); scrollTo(0, 0) }; addEventListener('hashchange', f); return () => removeEventListener('hashchange', f) })

  $effect(() => { document.documentElement.dataset.theme = dark ? 'gelap' : 'terang' })

  const today = $derived.by(() => {
    const t = { sales: 0, profit: 0, count: sales.length, discount: 0, service: 300000 }
    for (const s of sales) { t.sales += s.total; t.profit += s.profit; t.discount += s.discount }
    return t
  })
  const sum = (days) => days.reduce((a, d) => ({ sales: a.sales + d.sales, profit: a.profit + d.profit, count: a.count + d.count,
    discount: a.discount + d.discount, service: a.service + d.service }), { ...today })
  const totals = $derived(period === 'hari' ? today : period === 'minggu' ? sum(pastDays.slice(-6)) : sum(pastDays))

  // Pembanding: Selasa lalu pada jam yang sama (hari), atau periode sebelumnya
  const compare = $derived.by(() => {
    if (period === 'hari') {
      const lastWeek = pastDays[14], frac = (clock - OPEN) / (CLOSE - OPEN)
      return { base: lastWeek.sales * frac, label: 'Selasa lalu di jam yang sama' }
    }
    if (period === 'minggu') return { base: pastDays.slice(8, 15).reduce((a, d) => a + d.sales, 0), label: '7 hari sebelumnya' }
    return { base: pastDays.reduce((a, d) => a + d.sales, 0) * 1.04, label: 'November di tanggal yang sama' }
  })
  const delta = $derived(Math.round(((totals.sales - compare.base) / compare.base) * 100))

  const big = new Tween(0, { duration: reduce ? 0 : 800, easing: cubicOut })
  $effect(() => { big.target = totals.sales })

  const points = $derived.by(() => {
    if (period === 'hari') {
      const hours = []
      for (let h = 8; h < 21; h++) {
        const inHour = sales.filter((s) => Math.floor(s.minute / 60) === h)
        hours.push({ label: String(h).padStart(2, '0'), tick: h % 3 === 2 ? `${String(h).padStart(2, '0')}.00` : '',
          title: `${String(h).padStart(2, '0')}.00–${String(h + 1).padStart(2, '0')}.00`,
          value: inHour.reduce((a, s) => a + s.total, 0), profit: inHour.reduce((a, s) => a + s.profit, 0) })
      }
      return hours
    }
    const days = (period === 'minggu' ? pastDays.slice(-6) : pastDays).map((d) => ({ label: d.label, title: d.label + ' Des',
      tick: period === 'bulan' ? (d.day % 5 === 1 ? String(d.day) : '') : d.label, value: d.sales, profit: d.profit }))
    days.push({ label: 'Sel 22', title: 'Hari ini', tick: period === 'bulan' ? '' : 'Hari ini', value: today.sales, profit: today.profit })
    return days
  })
  const current = $derived(period === 'hari' ? Math.floor(clock / 60) - 8 : points.length - 1)

  onMount(() => {
    const tick = setInterval(() => { lastSync += 1 }, 1000)
    let timer
    const next = () => {
      timer = setTimeout(() => {
        if (running && clock < CLOSE - 10) {
          clock += 3 + Math.floor(Math.random() * 7)
          const other = Math.random() < 0.25 && others.length ? others.shift() : null
          if (other) last = other
          else {
            const s = makeSale(clock)
            sales = [s, ...sales]
            fresh = s.id
            last = { who: s.op, text: `mencatat penjualan ${rp(s.total)}` }
          }
          lastSync = 0
        }
        next()
      }, 6000 + Math.random() * 5000)
    }
    next()
    return () => { clearInterval(tick); clearTimeout(timer) }
  })

  // Aktivitas selain penjualan yang ikut muncul di contoh
  const others = [
    { who: 'Dedi', text: 'menandai TV LED 32" milik Pak Hendra siap diambil' },
    { who: 'Rina', text: 'mencatat barang masuk MCB 6A 20 pcs' },
    { who: 'Dedi', text: 'menerima servis baru: Kipas angin dari Bu Lina' },
    { who: 'Rina', text: 'membatalkan penjualan Rp45.000' },
  ]
  const ago = (s) => (s < 5 ? 'baru saja' : s < 60 ? `${s} detik lalu` : `${Math.floor(s / 60)} menit lalu`)
  const lineText = (s) => s.lines[0].name + (s.lines.length > 1 ? ` dan ${s.lines.length - 1} barang lain` : ` · ${s.lines[0].q} ${s.lines[0].unit}`)
  const periods = [['hari', 'Hari ini'], ['minggu', '7 hari'], ['bulan', 'Desember']]
  const nav = [
    ['Ringkasan', 'M3 13h8V3H3zm0 8h8v-6H3zm10 0h8V11h-8zm0-18v6h8V3z'],
    ['Transaksi', 'M4 4h16v2H4zm0 5h16v2H4zm0 5h10v2H4zm0 5h10v2H4z'],
    ['Stok', 'M12 2 3 7v10l9 5 9-5V7zm0 2.3L18.6 8 12 11.7 5.4 8zM5 9.7l6 3.4v6.6l-6-3.3zm8 10V13l6-3.4v6.7z'],
    ['Servis', 'M22.7 19l-9.1-9.1c.9-2.3.4-5-1.5-6.9-2-2-5-2.4-7.4-1.3L9 6 6 9 1.6 4.7C.4 7.1.9 10.1 2.9 12.1c1.9 1.9 4.6 2.4 6.9 1.5l9.1 9.1c.4.4 1 .4 1.4 0l2.3-2.3c.5-.4.5-1.1.1-1.4z'],
    ['Pelanggan', 'M16 11a4 4 0 1 0-4-4 4 4 0 0 0 4 4zm-8 0a3 3 0 1 0-3-3 3 3 0 0 0 3 3zm0 2c-2.7 0-8 1.3-8 4v3h8v-3c0-1.1.4-2.1 1.2-3A11 11 0 0 0 8 13zm8 0c-2.7 0-8 1.3-8 4v3h16v-3c0-2.7-5.3-4-8-4z'],
    ['Laporan', 'M5 3h14v18H5zm3 4v2h8V7zm0 4v2h8v-2zm0 4v2h5v-2z'],
    ['Pengaturan', 'M19.4 13a7.5 7.5 0 0 0 0-2l2.1-1.6-2-3.5-2.5 1a7 7 0 0 0-1.7-1L15 3h-4l-.4 2.7a7 7 0 0 0-1.7 1l-2.5-1-2 3.5L6.6 11a7.5 7.5 0 0 0 0 2l-2.2 1.6 2 3.5 2.5-1a7 7 0 0 0 1.7 1L11 21h4l.4-2.7a7 7 0 0 0 1.7-1l2.5 1 2-3.5zM13 15.5a3.5 3.5 0 1 1 3.5-3.5 3.5 3.5 0 0 1-3.5 3.5z'],
  ]
</script>

<div class="shell">
  <nav class="rail" aria-label="Menu utama">
    <div class="logo" aria-hidden="true">AJT</div>
    {#each nav as [label, d], i}
      <a href="#{label.toLowerCase()}" class:on={route === label.toLowerCase()} aria-current={route === label.toLowerCase() ? 'page' : undefined}>
        <svg viewBox="0 0 24 24" aria-hidden="true"><path {d} /></svg><span>{label}</span>
      </a>
    {/each}
    <button class="more-btn" class:on={['pelanggan', 'laporan', 'pengaturan'].includes(route)} onclick={() => (more = !more)} aria-expanded={more}>
      <svg viewBox="0 0 24 24" aria-hidden="true"><path d="M6 10a2 2 0 1 0 2 2 2 2 0 0 0-2-2zm6 0a2 2 0 1 0 2 2 2 2 0 0 0-2-2zm6 0a2 2 0 1 0 2 2 2 2 0 0 0-2-2z" /></svg><span>Lainnya</span>
    </button>
  </nav>
  {#if more}
    <div class="more-scrim" onclick={() => (more = false)} role="presentation"></div>
    <div class="more-menu" transition:fly={{ y: 16, duration: 180 }}>
      {#each nav.slice(4) as [label, d]}
        <a href="#{label.toLowerCase()}" class:on={route === label.toLowerCase()} onclick={() => (more = false)}><svg viewBox="0 0 24 24" aria-hidden="true"><path {d} /></svg>{label}</a>
      {/each}
    </div>
  {/if}

  <div class="page">
    <header class="top">
      <div>
        <h1>AJT Elektronik</h1>
        <p class="date">Selasa, 22 Desember 2026 · pukul {hhmm(clock)}</p>
      </div>
      <div class="device" title="Dikirim dari HP kasir Moto G45" aria-live="polite">
        <span class="pulse" class:hot={lastSync < 3} aria-hidden="true"></span>
        <span class="act"><b>{last.who}</b> {last.text}</span><span class="when">{ago(lastSync)}</span>
      </div>
      <button class="theme" onclick={() => (dark = !dark)} aria-pressed={dark}>{dark ? 'Terang' : 'Gelap'}</button>
    </header>

    {#if route === 'ringkasan'}
    <div class="dash">
    <section class="pulse-panel" aria-labelledby="judul-penjualan">
      <div class="head">
        <h2 id="judul-penjualan">Penjualan</h2>
        <div class="seg" role="radiogroup" aria-label="Periode">
          {#each periods as [k, l]}
            <button role="radio" aria-checked={period === k} class:on={period === k} onclick={() => (period = k)}>{l}</button>
          {/each}
        </div>
      </div>
      <p class="big" aria-live="polite">{rp(big.current)}</p>
      <p class="trend" class:down={delta < 0}>
        <span class="arrow" aria-hidden="true">{delta < 0 ? '▼' : '▲'}</span> {Math.abs(delta)}% {delta < 0 ? 'lebih rendah' : 'lebih tinggi'} dari {compare.label}
      </p>
      <dl class="stats">
        <div><dt>Transaksi</dt><dd>{totals.count}</dd></div>
        <div><dt>Laba kotor</dt><dd>{rp(totals.profit)} <small>{((totals.profit / Math.max(1, totals.sales)) * 100).toLocaleString('id-ID', { maximumFractionDigits: 1 })}%</small></dd></div>
        <div><dt>Servis diambil</dt><dd>{rp(totals.service)}</dd></div>
        <div><dt>Diskon</dt><dd>{rp(totals.discount)}</dd></div>
      </dl>
      <Chart {points} {current} unitLabel={period === 'hari' ? 'per jam' : 'per hari'} />
    </section>

    <section class="feed" aria-labelledby="judul-feed">
      <div class="head"><h2 id="judul-feed">Penjualan terbaru</h2>
        <button class="ghost" onclick={() => (running = !running)}>{running ? 'Jeda contoh' : 'Lanjutkan contoh'}</button></div>
      <ol>
        {#each sales.slice(0, 7) as s (s.id)}
          <li animate:flip={{ duration: reduce ? 0 : 400 }} in:fly={{ y: reduce ? 0 : -14, duration: 350 }} class:fresh={s.id === fresh}>
            <time>{hhmm(s.minute)}</time>
            <div class="what"><span>{lineText(s)}</span><small>{s.op}{s.discount ? ` · diskon ${rp(s.discount)}` : ''}</small></div>
            <div class="amt"><b>{rp(s.total)}</b><small>laba {rp(s.profit)}</small></div>
          </li>
        {/each}
      </ol>
      <a class="more" href="#transaksi">Semua transaksi hari ini ({sales.length})</a>
    </section>

    <section class="service" aria-labelledby="judul-servis"><Service /></section>

    <section class="stock" aria-labelledby="judul-stok"><Restock /></section>

    </div>
    {:else if route === 'transaksi'}
      <div class="sub"><Transaksi {sales} /></div>
    {:else if route === 'stok'}
      <div class="sub"><Stok /></div>
    {:else if route === 'servis'}
      <div class="sub"><Servis /></div>
    {:else if route === 'pelanggan'}
      <div class="sub"><Pelanggan /></div>
    {:else if route === 'laporan'}
      <div class="sub"><Laporan {today} /></div>
    {:else if route === 'pengaturan'}
      <div class="sub"><Pengaturan /></div>
    {:else}
      <div class="sub soon"><h1>{nav.find(([l]) => l.toLowerCase() === route)?.[0] ?? 'Halaman'}</h1><p>Halaman ini dirancang di tahap berikutnya.</p><a href="#ringkasan">Kembali ke Ringkasan</a></div>
    {/if}
    <p class="note">Contoh tampilan memakai data rekaan. Transaksi baru muncul sendiri tiap beberapa detik untuk menunjukkan bagaimana kiriman dari HP terlihat langsung.</p>
  </div>
</div>
